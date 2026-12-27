package com.ampere.app.core.battery

import kotlin.math.abs

/**
 * How a device's raw current reading maps onto signed milliamps.
 *
 * @param signFlipped   true when the kernel reports negative while charging.
 * @param milliAmpUnits true when the kernel reports mA even though the framework
 *                      documents BATTERY_PROPERTY_CURRENT_NOW as microamps.
 * @param confident     true once enough samples agreed to trust the above.
 */
data class CalibrationState(
    val signFlipped: Boolean = false,
    val milliAmpUnits: Boolean = false,
    val confident: Boolean = false,
) {
    fun apply(raw: Long): Float {
        val scaled = if (milliAmpUnits) raw.toFloat() else raw / 1000f
        return if (signFlipped) -scaled else scaled
    }
}

/** User escape hatch for the rare device the learner cannot figure out. */
enum class CalibrationMode { AUTO, MICRO_AMPS, MICRO_AMPS_INVERTED, MILLI_AMPS, MILLI_AMPS_INVERTED }

/**
 * Learns a device's current-reporting convention.
 *
 * Android documents BATTERY_PROPERTY_CURRENT_NOW as microamps, positive when charging.
 * In practice a meaningful minority of OEM kernels invert the sign, report milliamps, or
 * both — which is why amperage readouts so often show a negative number while a phone is
 * plainly charging. Rather than hard-coding a device blocklist, this watches readings whose
 * true direction is already known from the charging status and settles on a convention.
 *
 * Thread-safe: the dashboard, the monitor service and Boost all feed the shared
 * instance, so [observe]/[restore]/[reset] are synchronized.
 */
class CurrentCalibrator(initial: CalibrationState = CalibrationState()) {

    var state: CalibrationState = initial
        private set

    private var positiveWhileCharging = 0
    private var negativeWhileCharging = 0
    private var smallMagnitudeHits = 0
    private var largeMagnitudeHits = 0

    /** Set by the user in Settings; anything but [CalibrationMode.AUTO] disables learning. */
    var mode: CalibrationMode = CalibrationMode.AUTO
        @Synchronized set(value) {
            field = value
            state = when (value) {
                // Re-learn from scratch: a unit locked under a manual override (or a
                // stale restored value) must not be treated as already decided.
                CalibrationMode.AUTO -> state.also { resetCounters() }
                CalibrationMode.MICRO_AMPS -> CalibrationState(false, false, true)
                CalibrationMode.MICRO_AMPS_INVERTED -> CalibrationState(true, false, true)
                CalibrationMode.MILLI_AMPS -> CalibrationState(false, true, true)
                CalibrationMode.MILLI_AMPS_INVERTED -> CalibrationState(true, true, true)
            }
        }

    private var unitDecided = false
    private var signDecided = false
    private var restored = false

    /**
     * Seeds this calibrator from the persisted state (see AmperePrefs.saveCalibration).
     *
     * The restored values are only a starting point: they are *not* locked in, so the
     * learner below can still overturn a stale/wrong persisted unit (e.g. one saved by
     * an older build's weaker heuristic) within the first seconds of a session.
     */
    @Synchronized
    fun restore(saved: CalibrationState) {
        if (restored || mode != CalibrationMode.AUTO) return
        restored = true
        state = saved
        resetCounters()
    }

    private fun resetCounters() {
        positiveWhileCharging = 0
        negativeWhileCharging = 0
        smallMagnitudeHits = 0
        largeMagnitudeHits = 0
        unitDecided = false
        signDecided = false
    }

    /**
     * Feeds one raw reading whose true direction is known.
     *
     * The unit is decided by magnitude, then *locked*. Re-voting forever is wrong: a
     * device reporting milliamps crosses 1 A whenever it charges fast (Samsung's
     * SM-A256E reports ~700–1250 mA), and a cumulative majority flipped the unit
     * mid-session back to microamps, showing "+1 mA" while charging. A raw magnitude
     * no phone battery can reach in milliamps (>= [UA_DEFINITIVE]) settles it instantly
     * as microamps; otherwise a run of small magnitudes settles it as milliamps.
     *
     * @param charging whether the framework says the battery is charging right now.
     * @return true when the calibration changed and should be persisted.
     */
    @Synchronized
    fun observe(raw: Long, charging: Boolean): Boolean {
        if (mode != CalibrationMode.AUTO) return false
        if (raw == 0L) return false

        val before = state
        val magnitude = abs(raw)

        if (!unitDecided) {
            when {
                magnitude >= UA_DEFINITIVE -> {
                    largeMagnitudeHits++
                    state = state.copy(milliAmpUnits = false)
                    unitDecided = true
                }
                magnitude >= UA_FLOOR -> largeMagnitudeHits++
                else -> smallMagnitudeHits++
            }
            if (!unitDecided && smallMagnitudeHits >= SAMPLES_NEEDED && largeMagnitudeHits == 0) {
                state = state.copy(milliAmpUnits = true)
                unitDecided = true
            }
            if (!unitDecided && largeMagnitudeHits >= SAMPLES_NEEDED) {
                state = state.copy(milliAmpUnits = false)
                unitDecided = true
            }
        }

        if (!signDecided && charging && magnitude > NOISE_FLOOR) {
            if (raw > 0) positiveWhileCharging++ else negativeWhileCharging++

            val total = positiveWhileCharging + negativeWhileCharging
            if (total >= SAMPLES_NEEDED) {
                val flipped = negativeWhileCharging > positiveWhileCharging
                state = state.copy(signFlipped = flipped, confident = true)
                signDecided = true
            }
        }

        return state != before
    }

    /** Converts a raw kernel reading to signed milliamps: positive charging. */
    fun toMilliAmps(raw: Long): Float = state.apply(raw)

    /** Discards learned values, e.g. after the user changes the mode back to AUTO. */
    @Synchronized
    fun reset() {
        state = CalibrationState()
        restored = false
        resetCounters()
    }

    private companion object {
        /**
         * Below this, a reading counts toward milliamps. The old floor of 1,000 was
         * inside the normal milliamps range (700–1250 mA on Samsung), so fast charging
         * was misread as microamps. 10,000 µA = 10 mA: a real microamp device under any
         * load screen-on reads far above it.
         */
        const val UA_FLOOR = 10_000L
        /** >= 100 mA expressed in µA; unreachable in milliamps, so it proves microamps. */
        const val UA_DEFINITIVE = 100_000L
        /** Ignore near-zero readings; their sign is noise. */
        const val NOISE_FLOOR = 500L
        const val SAMPLES_NEEDED = 8
    }
}
