package com.ampere.app.core.privileged

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/**
 * Borrows shell-UID authority from Shizuku.
 *
 * Shizuku runs a small service that the user starts once, either from a PC over ADB or —
 * on Android 11 and newer — entirely on the phone through Wireless debugging. Apps that
 * the user authorises can then ask it to run code as UID 2000, the same identity
 * `adb shell` has. Crucially this is not root: nothing in the system partition changes,
 * the bootloader stays locked, and Play Integrity is unaffected, so banking apps keep
 * working. The trade-off is that Shizuku has to be restarted after every reboot.
 */
class ShizukuBackend(private val context: Context) : PrivilegedBackend {

    override val tier = PrivilegeTier.SHIZUKU
    override val supportsPersistentFreeze = true

    @Volatile
    private var service: IUserService? = null

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, ShizukuUserService::class.java.name),
    )
        .daemon(false)
        .processNameSuffix("ampere")
        .debuggable(false)
        .version(SERVICE_VERSION)

    /** True when the Shizuku service is running, regardless of whether we may use it. */
    fun isServiceRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    /** Drops the cached user service (binder died / Shizuku restarted); next use rebinds. */
    fun invalidateService() {
        service = null
    }

    /**
     * Waits briefly for the Shizuku binder to appear. Right after a fresh install the
     * provider broadcast that delivers the binder can lag a beat, so a single ping
     * reads as "not running" even though Shizuku is up.
     */
    suspend fun awaitServiceRunning(timeoutMs: Long = BINDER_WAIT_MS): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            if (isServiceRunning()) return true
            if (System.currentTimeMillis() >= deadline) return false
            kotlinx.coroutines.delay(BINDER_POLL_MS)
        }
    }

    fun hasPermission(): Boolean = runCatching {
        if (!Shizuku.pingBinder()) return false
        if (Shizuku.isPreV11()) return false
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** True when the user has denied us and ticked "don't ask again". */
    fun isPermanentlyDenied(): Boolean = runCatching {
        Shizuku.pingBinder() &&
            !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED &&
            !Shizuku.shouldShowRequestPermissionRationale()
    }.getOrDefault(false)

    override suspend fun isAvailable(): Boolean = isServiceRunning() && hasPermission()

    /**
     * Grants Ampere its own one-time USB permissions through Shizuku, with no PC.
     *
     * The user service runs as shell (UID 2000) — the same identity `adb shell` has —
     * so `pm grant` works exactly as it does over USB for these `development`-flag
     * permissions (all declared in the manifest, which `pm grant` requires). The
     * grant is verified with [android.content.Context.checkSelfPermission] afterwards
     * rather than trusting the exit code alone. Grants persist across reboots; only
     * Shizuku itself needs restarting, and only if the user wants more shell actions.
     *
     * @return permission -> actually granted (verified), for every permission in
     *         [SELF_GRANT_PERMISSIONS].
     */
    suspend fun grantSelfPermissions(): SelfGrantResult {
        fun denied(stage: SelfGrantStage, detail: String = "") =
            SelfGrantResult(stage, SELF_GRANT_PERMISSIONS.associateWith { false }, detail)

        Log.i(TAG, "grantSelfPermissions: running=${isServiceRunning()} permitted=${hasPermission()}")
        if (!isServiceRunning() && awaitServiceRunning()) {
            Log.i(TAG, "grantSelfPermissions: binder appeared after wait; permitted=${hasPermission()}")
        }
        if (!isServiceRunning()) {
            Log.w(TAG, "grantSelfPermissions: Shizuku server not running (pingBinder=false)")
            return denied(SelfGrantStage.NOT_RUNNING, "pingBinder=false")
        }
        if (!hasPermission()) {
            val granted = requestPermission()
            Log.i(TAG, "grantSelfPermissions: requestPermission -> $granted; now permitted=${hasPermission()}")
            if (!granted || !hasPermission()) {
                return denied(SelfGrantStage.NOT_AUTHORIZED, "permitted=${hasPermission()}")
            }
        }
        if (!connect()) {
            Log.w(TAG, "grantSelfPermissions: bindUserService failed after retries")
            return denied(SelfGrantStage.CONNECT_FAILED, "bindUserService timeout/failed")
        }

        val perPermission = SELF_GRANT_PERMISSIONS.associateWith { permission ->
            val out = execForOutput("pm grant ${context.packageName} $permission")
            val grantedNow = context.isAmperePermissionGranted(permission)
            Log.i(
                TAG,
                "pm grant ${permission.substringAfterLast('.')} -> granted=$grantedNow output=${out?.take(200)}",
            )
            grantedNow
        }
        val stage = when {
            perPermission.values.all { it } -> SelfGrantStage.OK
            perPermission.values.any { it } -> SelfGrantStage.PARTIAL
            else -> SelfGrantStage.GRANT_FAILED
        }
        return SelfGrantResult(stage, perPermission)
    }

    /**
     * Asks Shizuku for permission. The prompt is shown by the Shizuku app itself, so this
     * can be called without an Activity; the answer arrives on the listener.
     */
    suspend fun requestPermission(): Boolean {
        if (!isServiceRunning()) return false
        if (hasPermission()) return true

        val deferred = CompletableDeferred<Boolean>()
        val listener = Shizuku.OnRequestPermissionResultListener { code, result ->
            if (code == PERMISSION_REQUEST_CODE) {
                deferred.complete(result == PackageManager.PERMISSION_GRANTED)
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        return try {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
            withTimeoutOrNull(PERMISSION_TIMEOUT_MS) { deferred.await() } ?: false
        } catch (e: Exception) {
            false
        } finally {
            Shizuku.removeRequestPermissionResultListener(listener)
        }
    }

    override suspend fun connect(): Boolean {
        service?.let { if (it.asBinder().isBinderAlive) return true }
        if (!isAvailable()) {
            Log.w(TAG, "connect: Shizuku unavailable (running=${isServiceRunning()}, permitted=${hasPermission()})")
            return false
        }

        // Spawning the shell-UID user service is a cold start on a busy/slow device
        // and a single 12s wait was not always enough; retry a few times, unbinding
        // timed-out attempts so Shizuku does not hold a half-bound connection.
        repeat(BIND_ATTEMPTS) { attempt ->
            val deferred = CompletableDeferred<IUserService?>()
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    val bound = if (binder != null && binder.pingBinder()) {
                        IUserService.Stub.asInterface(binder)
                    } else {
                        null
                    }
                    service = bound
                    deferred.complete(bound)
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    service = null
                }
            }

            val bound = try {
                Shizuku.bindUserService(userServiceArgs, connection)
                withTimeoutOrNull(BIND_TIMEOUT_MS) { deferred.await() }
            } catch (e: Exception) {
                Log.w(TAG, "connect attempt ${attempt + 1}: bind threw", e)
                null
            }
            if (bound != null) {
                Log.i(TAG, "connect: user service bound on attempt ${attempt + 1}")
                return true
            }
            Log.w(TAG, "connect attempt ${attempt + 1}/${BIND_ATTEMPTS}: timeout or null binder")
            runCatching { Shizuku.unbindUserService(userServiceArgs, connection, true) }
            service = null
        }
        Log.e(TAG, "connect: FAILED after $BIND_ATTEMPTS attempts")
        return false
    }

    override suspend fun forceStop(packageName: String): PrivilegeResult =
        runShell("am force-stop --user 0 $packageName", packageName)

    override suspend fun setSuspended(packageName: String, suspended: Boolean): PrivilegeResult {
        val verb = if (suspended) "suspend" else "unsuspend"
        val result = runShell("pm $verb --user 0 $packageName", packageName)
        if (result is PrivilegeResult.Success && suspended) {
            runShell("am force-stop --user 0 $packageName", packageName)
        }
        return result
    }

    override suspend fun setEnabled(packageName: String, enabled: Boolean): PrivilegeResult {
        val verb = if (enabled) "enable" else "disable-user"
        return runShell("pm $verb --user 0 $packageName", packageName)
    }

    override suspend fun setStandbyBucket(packageName: String, bucket: String): PrivilegeResult =
        runShell("am set-standby-bucket $packageName $bucket", packageName)

    override suspend fun putGlobalSetting(key: String, value: String): PrivilegeResult {
        if (!SAFE_TOKEN.matches(key) || !SAFE_TOKEN.matches(value)) {
            return PrivilegeResult.Failed("Rejected unsafe setting")
        }
        return exec("settings put global $key $value")
    }

    /**
     * Runs a read-only diagnostic command and returns its output.
     *
     * Exposed separately from the mutating operations because the callers are different
     * in kind: this one is for reading the system's own battery accounting out of
     * `dumpsys`, which no ordinary app may do but shell may.
     */
    suspend fun readCommand(command: String): String? = execForOutput(command)

    /** Reads a package's current state, used to show whether a freeze actually held. */
    suspend fun isSuspended(packageName: String): Boolean? {
        if (!isValidPackage(packageName)) return null
        val out = execForOutput("pm dump $packageName | grep -m1 suspended=") ?: return null
        return when {
            out.contains("suspended=true") -> true
            out.contains("suspended=false") -> false
            else -> null
        }
    }

    private suspend fun runShell(command: String, packageName: String): PrivilegeResult {
        if (!isValidPackage(packageName)) {
            return PrivilegeResult.Failed("Invalid package name")
        }
        return exec(command)
    }

    private suspend fun exec(command: String): PrivilegeResult = withContext(Dispatchers.IO) {
        if (!connect()) {
            return@withContext PrivilegeResult.Unsupported("Shizuku is not connected")
        }
        val svc = service ?: return@withContext PrivilegeResult.Unsupported("No Shizuku service")

        runCatching {
            val code = svc.executeForExitCode(arrayOf("sh", "-c", command))
            if (code == 0) {
                PrivilegeResult.Success
            } else {
                PrivilegeResult.Failed("Command exited with $code")
            }
        }.getOrElse { PrivilegeResult.Failed(it.message ?: "Shizuku call failed") }
    }

    private suspend fun execForOutput(command: String): String? = withContext(Dispatchers.IO) {
        if (!connect()) return@withContext null
        val svc = service ?: return@withContext null
        runCatching { svc.execute(arrayOf("sh", "-c", command)) }.getOrNull()
    }

    companion object {
        /** One-time grants Ampere can give itself via shell — see [grantSelfPermissions]. */
        val SELF_GRANT_PERMISSIONS = listOf(
            "android.permission.DUMP",
            "android.permission.PACKAGE_USAGE_STATS",
            "android.permission.WRITE_SECURE_SETTINGS",
        )

        const val SERVICE_VERSION = 2
        const val PERMISSION_REQUEST_CODE = 5001
        const val PERMISSION_TIMEOUT_MS = 60_000L
        const val BIND_TIMEOUT_MS = 12_000L
        const val BIND_ATTEMPTS = 3
        const val BINDER_WAIT_MS = 5_000L
        const val BINDER_POLL_MS = 250L
        const val TAG = "AmpereShizuku"

        /**
         * Package names and setting keys are interpolated into a shell command, so they
         * are whitelisted rather than escaped. Nothing outside these characters is legal
         * in an Android package name anyway.
         */
        val SAFE_TOKEN = Regex("[A-Za-z0-9._:@/-]{1,255}")

        fun isValidPackage(name: String): Boolean =
            name.isNotBlank() && SAFE_TOKEN.matches(name) && name.contains('.')
    }
}

/** Where a self-grant attempt stopped, so the UI can say exactly what to do next. */
enum class SelfGrantStage {
    /** Every permission verified granted. */
    OK,
    /** Shizuku server is not running at all (pingBinder=false). */
    NOT_RUNNING,
    /** Server running, but Ampere is not authorized in Shizuku (or dialog denied). */
    NOT_AUTHORIZED,
    /** Authorized, but binding the shell-UID user service kept failing/timing out. */
    CONNECT_FAILED,
    /** Connected and ran `pm grant`, but at least one permission did not stick. */
    PARTIAL,
    /** Connected, but `pm grant` stuck for none of the permissions. */
    GRANT_FAILED,
}

/** Result of [ShizukuBackend.grantSelfPermissions]. Details are logged under `AmpereShizuku`. */
data class SelfGrantResult(
    val stage: SelfGrantStage,
    val perPermission: Map<String, Boolean>,
    val detail: String = "",
) {
    val allGranted: Boolean get() = perPermission.values.all { it }
}
