package jp.nuits.echomuse.service

import android.content.Context

/**
 * Standby dashboard data pushed by Muse via `display.set_dashboard`.
 *
 * Every field is optional in an update so independent feeders (host/EPG
 * every 15 min, power/schedule hourly) can merge partial updates without
 * clobbering each other's panels. Last values persist across restarts.
 */
data class DashboardState(
    val effieText: String = "",
    val effieAlert: Boolean = false,
    val miseryText: String = "",
    val miseryAlert: Boolean = false,
    /** Multi-line body of the power panel (title is drawn by the UI). */
    val powerText: String = "",
    /** Up to [MAX_SCHEDULE_LINES] lines. */
    val scheduleText: String = "",
    /** Up to [MAX_EPG_LINES] lines. */
    val epgText: String = "",
    /** Free-form freshness label, e.g. "12:05 更新". */
    val updatedAt: String = "",
) {
    fun merged(update: DashboardUpdate): DashboardState = copy(
        effieText = update.effieText ?: effieText,
        effieAlert = update.effieAlert ?: effieAlert,
        miseryText = update.miseryText ?: miseryText,
        miseryAlert = update.miseryAlert ?: miseryAlert,
        powerText = update.powerText ?: powerText,
        scheduleText = update.scheduleText ?: scheduleText,
        epgText = update.epgText ?: epgText,
        updatedAt = update.updatedAt ?: updatedAt,
    ).sanitized()

    fun sanitized(): DashboardState = copy(
        effieText = cleanLine(effieText, MAX_HOST_CHARS),
        miseryText = cleanLine(miseryText, MAX_HOST_CHARS),
        powerText = cleanLines(powerText, MAX_POWER_LINES, MAX_LINE_CHARS),
        scheduleText = cleanLines(scheduleText, MAX_SCHEDULE_LINES, MAX_LINE_CHARS),
        epgText = cleanLines(epgText, MAX_EPG_LINES, MAX_LINE_CHARS),
        updatedAt = cleanLine(updatedAt, MAX_UPDATED_AT_CHARS),
    )

    companion object {
        const val MAX_HOST_CHARS = 120
        const val MAX_LINE_CHARS = 120
        const val MAX_UPDATED_AT_CHARS = 40
        const val MAX_POWER_LINES = 3
        const val MAX_SCHEDULE_LINES = 3
        const val MAX_EPG_LINES = 2

        private fun cleanLine(raw: String, maxChars: Int): String =
            sanitizeDisplayText(raw).replace('\n', ' ').replace('\t', ' ')
                .trim().take(maxChars)

        private fun cleanLines(raw: String, maxLines: Int, maxChars: Int): String =
            sanitizeDisplayText(raw).lines()
                .map { it.replace('\t', ' ').trim().take(maxChars) }
                .filter { it.isNotEmpty() }
                .take(maxLines)
                .joinToString("\n")
    }
}

/** Partial dashboard update; null fields keep their previous values. */
data class DashboardUpdate(
    val effieText: String? = null,
    val effieAlert: Boolean? = null,
    val miseryText: String? = null,
    val miseryAlert: Boolean? = null,
    val powerText: String? = null,
    val scheduleText: String? = null,
    val epgText: String? = null,
    val updatedAt: String? = null,
) {
    val isEmpty: Boolean
        get() = effieText == null && effieAlert == null && miseryText == null &&
            miseryAlert == null && powerText == null && scheduleText == null &&
            epgText == null && updatedAt == null
}

/** Persists [DashboardState] so panels survive app/device restarts. */
internal class DashboardStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): DashboardState = DashboardState(
        effieText = prefs.getString(KEY_EFFIE_TEXT, "") ?: "",
        effieAlert = prefs.getBoolean(KEY_EFFIE_ALERT, false),
        miseryText = prefs.getString(KEY_MISERY_TEXT, "") ?: "",
        miseryAlert = prefs.getBoolean(KEY_MISERY_ALERT, false),
        powerText = prefs.getString(KEY_POWER_TEXT, "") ?: "",
        scheduleText = prefs.getString(KEY_SCHEDULE_TEXT, "") ?: "",
        epgText = prefs.getString(KEY_EPG_TEXT, "") ?: "",
        updatedAt = prefs.getString(KEY_UPDATED_AT, "") ?: "",
    ).sanitized()

    fun save(state: DashboardState) {
        val clean = state.sanitized()
        prefs.edit()
            .putString(KEY_EFFIE_TEXT, clean.effieText)
            .putBoolean(KEY_EFFIE_ALERT, clean.effieAlert)
            .putString(KEY_MISERY_TEXT, clean.miseryText)
            .putBoolean(KEY_MISERY_ALERT, clean.miseryAlert)
            .putString(KEY_POWER_TEXT, clean.powerText)
            .putString(KEY_SCHEDULE_TEXT, clean.scheduleText)
            .putString(KEY_EPG_TEXT, clean.epgText)
            .putString(KEY_UPDATED_AT, clean.updatedAt)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "dashboard"
        const val KEY_EFFIE_TEXT = "effie_text"
        const val KEY_EFFIE_ALERT = "effie_alert"
        const val KEY_MISERY_TEXT = "misery_text"
        const val KEY_MISERY_ALERT = "misery_alert"
        const val KEY_POWER_TEXT = "power_text"
        const val KEY_SCHEDULE_TEXT = "schedule_text"
        const val KEY_EPG_TEXT = "epg_text"
        const val KEY_UPDATED_AT = "updated_at"
    }
}
