package com.ampere.app.core.privileged

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings

/**
 * Whether one of Ampere's one-time grants is currently effective.
 *
 * [Context.checkSelfPermission] alone is not reliable for these in-between cases:
 * `PACKAGE_USAGE_STATS` is enforced through the GET_USAGE_STATS AppOp, and on some
 * OEM/Android-version combinations `pm grant` sets the AppOp while a plain
 * permission check still reports denied (and vice versa). Trust the grant if
 * either signal says it is effective — the real consumer (the battery service, the
 * usage-stats service, the settings provider) checks the same underlying state.
 */
fun Context.isAmperePermissionGranted(permission: String): Boolean {
    if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) return true
    return runCatching {
        when (permission) {
            Manifest.permission.PACKAGE_USAGE_STATS -> {
                val ops = getSystemService(AppOpsManager::class.java) ?: return false
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ops.unsafeCheckOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName,
                    )
                } else {
                    ops.checkOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName,
                    )
                }
                mode == AppOpsManager.MODE_ALLOWED
            }
            Manifest.permission.WRITE_SECURE_SETTINGS -> Settings.System.canWrite(this)
            else -> false
        }
    }.getOrDefault(false)
}
