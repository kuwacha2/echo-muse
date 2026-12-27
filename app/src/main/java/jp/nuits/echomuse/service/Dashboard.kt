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
    /** Token usage vs weekly limit, 0-100; null until first fed. */
    val usagePercent: Int? = null,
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
        usagePercent = update.usagePercent?.let { UsageRingLogic.clampPercent(it) }
            ?: usagePercent,
    ).sanitized()

    fun sanitized(): DashboardState = copy(
        effieText = cleanLine(effieText, MAX_HOST_CHARS),
        miseryText = cleanLine(miseryText, MAX_HOST_CHARS),
        powerText = cleanLines(powerText, MAX_POWER_LINES, MAX_LINE_CHARS),
        scheduleText = cleanLines(scheduleText, MAX_SCHEDULE_LINES, MAX_LINE_CHARS),
        epgText = cleanLines(epgText, MAX_EPG_LINES, MAX_LINE_CHARS),
        updatedAt = cleanLine(updatedAt, MAX_UPDATED_AT_CHARS),
        usagePercent = usagePercent?.coerceIn(0, 100),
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
    val usagePercent: Double? = null,
) {
    val isEmpty: Boolean
        get() = effieText == null && effieAlert == null && miseryText == null &&
            miseryAlert == null && powerText == null && scheduleText == null &&
            epgText == null && updatedAt == null && usagePercent == null
}

/** One dashboard row split into a fixed-width head column and body text. */
data class DashboardColumnLine(val head: String, val body: String)

/**
 * Splits feeder lines into head/body columns so status, schedule items and
 * program titles start at the same x regardless of head length. Feeder
 * formats are unchanged; lines that do not match fall back to body-only.
 */
internal object DashboardColumns {
    private val DATE = Regex("""\d{1,2}/\d{1,2}""")
    private val TIME = Regex("""\d{1,2}:\d{2}""")

    /** "effie 正常" / "misery ⚠ failed 1件" -> name column + status. */
    fun host(line: String): DashboardColumnLine {
        val parts = line.trim().split(Regex("""\s+"""), limit = 2)
        return if (parts.size == 2) DashboardColumnLine(parts[0], parts[1])
        else DashboardColumnLine(parts.firstOrNull() ?: "", "")
    }

    /** "1/13 3DGS再撮影の日程相談" -> date column + item. */
    fun schedule(line: String): DashboardColumnLine {
        val parts = line.trim().split(Regex("""\s+"""), limit = 2)
        return if (parts.size == 2 && DATE.matches(parts[0])) {
            DashboardColumnLine(parts[0], parts[1])
        } else {
            DashboardColumnLine("", line.trim())
        }
    }

    /** "12/27 22:30 M-1グランプリ2026" -> datetime column + title. */
    fun epg(line: String): DashboardColumnLine {
        val parts = line.trim().split(Regex("""\s+"""), limit = 3)
        return if (parts.size == 3 && DATE.matches(parts[0]) && TIME.matches(parts[1])) {
            DashboardColumnLine("${parts[0]} ${parts[1]}", parts[2])
        } else {
            DashboardColumnLine("", line.trim())
        }
    }
}

enum class UsageLevel { NORMAL, WARNING, CRITICAL }

/** Token-usage ring around the standby avatar (weekly limit percent). */
internal object UsageRingLogic {
    const val WARNING_ABOVE = 80
    const val CRITICAL_AT = 95

    fun clampPercent(value: Double): Int =
        if (value.isNaN()) 0 else kotlin.math.floor(value + 0.5).toInt().coerceIn(0, 100)

    fun level(percent: Int): UsageLevel = when {
        percent >= CRITICAL_AT -> UsageLevel.CRITICAL
        percent > WARNING_ABOVE -> UsageLevel.WARNING
        else -> UsageLevel.NORMAL
    }

    /** Percent label under the avatar; empty until usage is first fed. */
    fun label(percent: Int?): String = percent?.let { "${it.coerceIn(0, 100)}%" } ?: ""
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
        usagePercent = prefs.getInt(KEY_USAGE_PERCENT, NO_USAGE).takeIf { it >= 0 },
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
            .putInt(KEY_USAGE_PERCENT, clean.usagePercent ?: NO_USAGE)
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
        const val KEY_USAGE_PERCENT = "usage_percent"
        const val NO_USAGE = -1
    }
}
