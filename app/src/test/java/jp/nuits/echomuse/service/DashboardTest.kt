package jp.nuits.echomuse.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardTest {
    @Test fun partialUpdatesMergeWithoutClobbering() {
        val first = DashboardState().merged(
            DashboardUpdate(
                effieText = "effie 正常",
                miseryText = "misery 正常",
                powerText = "直近1時間 10.2Wh",
                scheduleText = "1/4 テープ再確認",
                epgText = "22:00 番組A",
                updatedAt = "12:05 更新",
            ),
        )
        // 15-minute feeder: host + EPG only.
        val second = first.merged(
            DashboardUpdate(
                effieText = "effie 異常: failed 1件",
                effieAlert = true,
                epgText = "23:00 番組B",
            ),
        )
        assertEquals("effie 異常: failed 1件", second.effieText)
        assertTrue(second.effieAlert)
        assertEquals("misery 正常", second.miseryText)
        assertFalse(second.miseryAlert)
        assertEquals("直近1時間 10.2Wh", second.powerText)
        assertEquals("1/4 テープ再確認", second.scheduleText)
        assertEquals("23:00 番組B", second.epgText)
        assertEquals("12:05 更新", second.updatedAt)
    }

    @Test fun emptyStringClearsField() {
        val cleared = DashboardState(powerText = "10Wh", updatedAt = "12:05 更新")
            .merged(DashboardUpdate(powerText = ""))
        assertEquals("", cleared.powerText)
        assertEquals("12:05 更新", cleared.updatedAt)
    }

    @Test fun sanitizesLinesAndControlCharacters() {
        val state = DashboardState().merged(
            DashboardUpdate(
                effieText = "effie\n正常\u0007",
                scheduleText = "a\n\nb\nc\nd\ne",
                epgText = "x\ny\nz",
                powerText = "1\n2\n3\n4",
            ),
        )
        assertEquals("effie 正常", state.effieText)
        assertEquals("a\nb\nc", state.scheduleText)
        assertEquals("x\ny", state.epgText)
        assertEquals("1\n2\n3", state.powerText)
    }

    @Test fun emptyUpdateIsDetected() {
        assertTrue(DashboardUpdate().isEmpty)
        assertFalse(DashboardUpdate(updatedAt = "12:05 更新").isEmpty)
        assertFalse(DashboardUpdate(effieAlert = false).isEmpty)
    }
}
