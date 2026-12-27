package jp.nuits.echomuse.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        assertFalse(DashboardUpdate(usagePercent = 36.0).isEmpty)
    }

    @Test fun usagePercentMergesClampsAndPersistsInState() {
        val fed = DashboardState().merged(DashboardUpdate(usagePercent = 36.4))
        assertEquals(36, fed.usagePercent)
        // Partial updates without usage keep the previous value.
        val kept = fed.merged(DashboardUpdate(effieText = "effie 正常"))
        assertEquals(36, kept.usagePercent)
        assertEquals(100, DashboardState().merged(DashboardUpdate(usagePercent = 140.0)).usagePercent)
        assertEquals(0, DashboardState().merged(DashboardUpdate(usagePercent = -5.0)).usagePercent)
        assertNull(DashboardState().usagePercent)
    }

    @Test fun hostColumnSplitAlignsStatus() {
        assertEquals(
            DashboardColumnLine("effie", "正常"),
            DashboardColumns.host("effie 正常"),
        )
        assertEquals(
            DashboardColumnLine("misery", "⚠ failed 1件・セキュリティ更新2件"),
            DashboardColumns.host("misery ⚠ failed 1件・セキュリティ更新2件"),
        )
        assertEquals(DashboardColumnLine("effie", "—"), DashboardColumns.host("effie —"))
    }

    @Test fun scheduleColumnSplitAlignsItems() {
        assertEquals(
            DashboardColumnLine("1/4", "LTOテープ価格・在庫再確認"),
            DashboardColumns.schedule("1/4 LTOテープ価格・在庫再確認"),
        )
        assertEquals(
            DashboardColumnLine("12/28", "予定"),
            DashboardColumns.schedule("12/28 予定"),
        )
        // Non-date lines fall back to body-only.
        assertEquals(DashboardColumnLine("", "—"), DashboardColumns.schedule("—"))
        assertEquals(DashboardColumnLine("", "メモだけ"), DashboardColumns.schedule("メモだけ"))
    }

    @Test fun epgColumnSplitAlignsTitles() {
        assertEquals(
            DashboardColumnLine("12/27 22:30", "M-1グランプリ2026 アナザーストーリー"),
            DashboardColumns.epg("12/27 22:30 M-1グランプリ2026 アナザーストーリー"),
        )
        assertEquals(
            DashboardColumnLine("", "予約なし"),
            DashboardColumns.epg("予約なし"),
        )
    }

    @Test fun usageRingThresholdsAndLabel() {
        assertEquals(UsageLevel.NORMAL, UsageRingLogic.level(36))
        assertEquals(UsageLevel.NORMAL, UsageRingLogic.level(80))
        assertEquals(UsageLevel.WARNING, UsageRingLogic.level(81))
        assertEquals(UsageLevel.WARNING, UsageRingLogic.level(94))
        assertEquals(UsageLevel.CRITICAL, UsageRingLogic.level(95))
        assertEquals(UsageLevel.CRITICAL, UsageRingLogic.level(100))
        assertEquals("36%", UsageRingLogic.label(36))
        assertEquals("", UsageRingLogic.label(null))
        assertEquals(36, UsageRingLogic.clampPercent(36.4))
        assertEquals(37, UsageRingLogic.clampPercent(36.5))
        assertEquals(0, UsageRingLogic.clampPercent(Double.NaN))
    }
}
