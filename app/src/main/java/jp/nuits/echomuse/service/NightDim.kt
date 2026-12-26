package jp.nuits.echomuse.service

import android.content.Context
import kotlin.math.max

/**
 * Night auto-dim: the standby/call screen follows the room light sensor.
 *
 * Modes cycle from the standby brightness button:
 * AUTO (moon+A) -> NIGHT (moon, always dim) -> DAY (sun, always bright).
 */
enum class NightDimMode {
    AUTO,
    NIGHT,
    DAY,
    ;

    fun next(): NightDimMode = when (this) {
        AUTO -> NIGHT
        NIGHT -> DAY
        DAY -> AUTO
    }

    companion object {
        fun fromName(name: String?): NightDimMode =
            values().firstOrNull { it.name.equals(name, ignoreCase = true) } ?: AUTO
    }
}

data class NightDimSettings(
    val mode: NightDimMode = NightDimMode.AUTO,
    /** Room at or below this illuminance (lux) counts as dark. */
    val thresholdLux: Float = DEFAULT_THRESHOLD_LUX,
    /** Window brightness while dimmed, as a percent. Lower is darker. */
    val nightBrightnessPercent: Int = DEFAULT_NIGHT_BRIGHTNESS_PERCENT,
) {
    fun sanitized(): NightDimSettings = copy(
        thresholdLux = thresholdLux.coerceIn(MIN_THRESHOLD_LUX, MAX_THRESHOLD_LUX),
        nightBrightnessPercent = nightBrightnessPercent.coerceIn(0, MAX_NIGHT_BRIGHTNESS_PERCENT),
    )

    companion object {
        const val DEFAULT_THRESHOLD_LUX = 10f
        const val MIN_THRESHOLD_LUX = 1f
        const val MAX_THRESHOLD_LUX = 1000f
        const val DEFAULT_NIGHT_BRIGHTNESS_PERCENT = 2
        const val MAX_NIGHT_BRIGHTNESS_PERCENT = 50

        /**
         * Threshold that treats the current room light as dark, with headroom
         * so small fluctuations do not immediately restore full brightness.
         */
        fun calibratedThresholdLux(currentLux: Float): Float =
            (currentLux * 1.5f + 2f).coerceIn(MIN_THRESHOLD_LUX, MAX_THRESHOLD_LUX)
    }
}

/**
 * Pure decision logic for AUTO mode. Feed it sensor readings with
 * [onLux] and call [onTick] periodically: light sensors only report on
 * change, so a room that stays dark produces no further events and the
 * dim delay has to be evaluated against the last reading.
 */
internal class AutoDimController(
    private var thresholdLux: Float,
    private val dimDelayMs: Long = DIM_DELAY_MS,
    private val restoreDelayMs: Long = RESTORE_DELAY_MS,
) {
    var dimmed: Boolean = false
        private set

    private var lastLux: Float? = null
    private var candidateSinceMs: Long? = null

    /** Illuminance at or above which a dimmed screen restores (hysteresis). */
    private val restoreLux: Float
        get() = max(thresholdLux * 2f, thresholdLux + 5f)

    fun updateThreshold(lux: Float) {
        thresholdLux = lux
        candidateSinceMs = null
    }

    fun reset(dimmed: Boolean = false) {
        this.dimmed = dimmed
        candidateSinceMs = null
    }

    /** Returns the dimmed state after applying this reading. */
    fun onLux(lux: Float, nowMs: Long): Boolean {
        lastLux = lux
        return evaluate(nowMs)
    }

    /** Returns the dimmed state, re-evaluating the last reading. */
    fun onTick(nowMs: Long): Boolean = evaluate(nowMs)

    private fun evaluate(nowMs: Long): Boolean {
        val lux = lastLux ?: return dimmed
        val wantsDim = when {
            lux <= thresholdLux -> true
            lux >= restoreLux -> false
            else -> dimmed // hysteresis band: keep the current state
        }
        if (wantsDim == dimmed) {
            candidateSinceMs = null
            return dimmed
        }
        val since = candidateSinceMs
        if (since == null) {
            candidateSinceMs = nowMs
            return dimmed
        }
        val delay = if (wantsDim) dimDelayMs else restoreDelayMs
        if (nowMs - since >= delay) {
            dimmed = wantsDim
            candidateSinceMs = null
        }
        return dimmed
    }

    companion object {
        /** Dark for this long before dimming, so a passing shadow is ignored. */
        const val DIM_DELAY_MS = 4_000L

        /** Bright for this long before restoring. */
        const val RESTORE_DELAY_MS = 1_000L
    }
}

/** Persists [NightDimSettings] so the chosen mode survives restarts. */
internal class NightDimStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): NightDimSettings = NightDimSettings(
        mode = NightDimMode.fromName(prefs.getString(KEY_MODE, null)),
        thresholdLux = prefs.getFloat(KEY_THRESHOLD_LUX, NightDimSettings.DEFAULT_THRESHOLD_LUX),
        nightBrightnessPercent = prefs.getInt(
            KEY_NIGHT_BRIGHTNESS_PERCENT,
            NightDimSettings.DEFAULT_NIGHT_BRIGHTNESS_PERCENT,
        ),
    ).sanitized()

    fun save(settings: NightDimSettings) {
        val clean = settings.sanitized()
        prefs.edit()
            .putString(KEY_MODE, clean.mode.name)
            .putFloat(KEY_THRESHOLD_LUX, clean.thresholdLux)
            .putInt(KEY_NIGHT_BRIGHTNESS_PERCENT, clean.nightBrightnessPercent)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "night_dim"
        const val KEY_MODE = "mode"
        const val KEY_THRESHOLD_LUX = "threshold_lux"
        const val KEY_NIGHT_BRIGHTNESS_PERCENT = "night_brightness_percent"
    }
}
