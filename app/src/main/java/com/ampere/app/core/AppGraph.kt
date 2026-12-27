package com.ampere.app.core

import android.content.Context
import com.ampere.app.core.battery.BatteryTelemetry
import com.ampere.app.core.battery.SysfsProbe
import com.ampere.app.core.alerts.AlertManager
import com.ampere.app.core.boost.BoostEngine
import com.ampere.app.core.data.AppUsageRepository
import com.ampere.app.core.data.BatteryLogRepository
import com.ampere.app.core.data.HistoryRepository
import com.ampere.app.core.data.InstalledAppsRepository
import com.ampere.app.core.data.ScreenTimeRepository
import com.ampere.app.core.data.AmperePrefs
import com.ampere.app.core.privileged.LocalDumpsys
import com.ampere.app.core.privileged.PrivilegeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Hand-rolled dependency graph.
 *
 * A single-module app with this few collaborators does not earn the build cost and the
 * version coupling of a DI framework. Everything is lazy, so nothing touches the
 * filesystem until it is first used.
 */
class AppGraph(context: Context) {

    val appContext: Context = context.applicationContext

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val prefs: AmperePrefs by lazy { AmperePrefs(appContext) }

    val sysfs: SysfsProbe by lazy { SysfsProbe() }

    val telemetry: BatteryTelemetry by lazy {
        BatteryTelemetry(appContext, sysfs).also { engine ->
            engine.onCalibrationChanged = { state ->
                scope.launch { prefs.saveCalibration(state) }
            }
            scope.launch {
                prefs.settings
                    .map { it.calibrationMode }
                    .distinctUntilChanged()
                    .collect { mode ->
                        engine.frameworkCalibrator.mode = mode
                        engine.sysfsCalibrator.mode = mode
                    }
            }
            // Seed from the persisted calibration. Previously saveCalibration() wrote
            // it and Settings displayed it, but nothing ever loaded it back, so every
            // cold start relearned the unit/sign from zero.
            scope.launch {
                prefs.settings
                    .map { it.calibration }
                    .distinctUntilChanged()
                    .collect { saved ->
                        engine.frameworkCalibrator.restore(saved)
                    }
            }

            engine.levelEstimator.onCapacityLearned = { mah ->
                scope.launch { prefs.setLearnedCapacity(mah) }
            }
            scope.launch {
                prefs.settings
                    .map { it.batteryCapacityMah to it.learnedCapacityMah }
                    .distinctUntilChanged()
                    .collect { (userMah, learnedMah) ->
                        when {
                            userMah > 0 -> engine.levelEstimator.setUserCapacity(userMah.toFloat())
                            // A persisted *learned* figure must stay learnable (EMA can
                            // still correct it); routing it through setUserCapacity
                            // froze it forever, insulating a bad persist from later ticks.
                            learnedMah > 0f -> engine.levelEstimator.restoreLearnedCapacity(learnedMah)
                        }
                    }
            }
        }
    }

    val privilege: PrivilegeManager by lazy { PrivilegeManager(appContext) }

    val installedApps: InstalledAppsRepository by lazy { InstalledAppsRepository(appContext) }

    val history: HistoryRepository by lazy { HistoryRepository(appContext) }

    /** Runs dumpsys in-process once `DUMP` has been granted over USB; no Shizuku needed. */
    val dumpsys: LocalDumpsys by lazy { LocalDumpsys(appContext) }

    val appUsage: AppUsageRepository by lazy { AppUsageRepository(appContext, privilege, dumpsys) }

    val batteryLog: BatteryLogRepository by lazy { BatteryLogRepository(appContext, dumpsys) }

    val screenTime: ScreenTimeRepository by lazy { ScreenTimeRepository(appContext) }

    val boost: BoostEngine by lazy { BoostEngine(telemetry, privilege, prefs) }

    val alerts: AlertManager by lazy { AlertManager(appContext, prefs) }
}
