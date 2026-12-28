package jp.nuits.echomuse.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlePowerLogicTest {
    private fun candidate(mac: String, rssi: Int, seenAt: Long, watts: Double = 10.0) =
        PlugCandidate(mac, rssi, watts, isOn = true, overload = false, seenAtElapsedMs = seenAt)

    @Test fun selectsStrongestFreshPlug() {
        val now = 100_000L
        val weak = candidate("AA", rssi = -80, seenAt = now - 1_000)
        val strong = candidate("BB", rssi = -39, seenAt = now - 5_000)
        assertEquals("BB", BlePowerLogic.selectPlug(listOf(weak, strong), now)?.mac)
    }

    @Test fun ignoresStaleCandidates() {
        val now = 100_000L
        val staleStrong = candidate("AA", rssi = -30, seenAt = now - 31_000)
        val freshWeak = candidate("BB", rssi = -80, seenAt = now - 1_000)
        assertEquals("BB", BlePowerLogic.selectPlug(listOf(staleStrong, freshWeak), now)?.mac)
        assertNull(BlePowerLogic.selectPlug(listOf(staleStrong), now))
        assertNull(BlePowerLogic.selectPlug(emptyList(), now))
    }

    @Test fun medianSmoothsSpikes() {
        assertEquals(10.2, BlePowerLogic.median(listOf(10.0, 10.2, 99.0, 10.1, 10.3))!!, 0.001)
        assertEquals(10.15, BlePowerLogic.median(listOf(10.1, 10.2))!!, 0.001)
        assertNull(BlePowerLogic.median(emptyList()))
    }

    @Test fun stalenessAndAge() {
        assertTrue(BlePowerLogic.isStale(0L, 100_000L))
        assertFalse(BlePowerLogic.isStale(50_000L, 100_000L))
        assertTrue(BlePowerLogic.isStale(39_000L, 100_000L))
        assertEquals(12L, BlePowerLogic.ageSeconds(88_000L, 100_000L))
        assertNull(BlePowerLogic.ageSeconds(0L, 100_000L))
    }

    @Test fun panelLinesFreshThenFeeder() {
        val now = 100_000L
        val reading = BlePowerReading(10.24, -39, true, false, now - 2_000)
        assertEquals(
            listOf("10.2 W", "9.46 Wh（平均9.5W）"),
            BlePowerLogic.panelLines(reading, "9.46 Wh（平均9.5W）", now),
        )
    }

    @Test fun panelLinesStaleKeepsLastValueAndCapsAtThree() {
        val now = 200_000L
        val reading = BlePowerReading(10.2, -39, true, false, now - 61_000, stale = true)
        // Stale keeps the last received value (UI renders it grey).
        assertEquals(
            listOf("10.2 W", "a", "b"),
            BlePowerLogic.panelLines(reading, "a\nb\nc", now),
        )
        assertEquals(listOf("— W"), BlePowerLogic.panelLines(null, "", now))
    }

    @Test fun freshnessAndCurrentLabel() {
        val now = 200_000L
        val fresh = BlePowerReading(9.8, -35, true, false, now - 2_000)
        val staleFlagged = fresh.copy(updatedAtElapsedMs = now - 2_000, stale = true)
        val old = fresh.copy(updatedAtElapsedMs = now - 61_000)
        assertTrue(BlePowerLogic.isFresh(fresh, now))
        assertFalse(BlePowerLogic.isFresh(staleFlagged, now))
        assertFalse(BlePowerLogic.isFresh(old, now))
        assertFalse(BlePowerLogic.isFresh(null, now))
        assertEquals("9.8 W", BlePowerLogic.currentWattsLabel(old))
        assertEquals("— W", BlePowerLogic.currentWattsLabel(null))
    }

    @Test fun restartScanAfterLongSilence() {
        val start = 1_000_000L
        val silence = BlePowerLogic.RESTART_SILENCE_MS
        // Fresh reception: keep scanning.
        assertFalse(BlePowerLogic.shouldRestartScan(true, start, start, start + 60_000))
        // Silence beyond the threshold: restart.
        assertTrue(
            BlePowerLogic.shouldRestartScan(true, start, start, start + silence + 1),
        )
        // Never heard anything: reference is the scan start.
        assertFalse(BlePowerLogic.shouldRestartScan(true, 0L, start, start + 60_000))
        assertTrue(
            BlePowerLogic.shouldRestartScan(true, 0L, start, start + silence + 1),
        )
        // Not scanning: the normal start path handles it, no restart.
        assertFalse(
            BlePowerLogic.shouldRestartScan(false, start, start, start + silence + 1),
        )
        // A restart just happened (scanStarted newer than last reception):
        // give the new scan its full silence window.
        assertFalse(
            BlePowerLogic.shouldRestartScan(
                true, start, start + silence + 1, start + silence + 60_000,
            ),
        )
    }
}
