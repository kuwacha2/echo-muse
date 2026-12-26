package jp.nuits.echomuse.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NightDimTest {
    @Test fun modeCyclesAutoNightDay() {
        assertEquals(NightDimMode.NIGHT, NightDimMode.AUTO.next())
        assertEquals(NightDimMode.DAY, NightDimMode.NIGHT.next())
        assertEquals(NightDimMode.AUTO, NightDimMode.DAY.next())
        assertEquals(NightDimMode.AUTO, NightDimMode.fromName(null))
        assertEquals(NightDimMode.NIGHT, NightDimMode.fromName("night"))
    }

    @Test fun dimsOnlyAfterSustainedDark() {
        val c = AutoDimController(thresholdLux = 10f)
        assertFalse(c.onLux(100f, 0L))
        assertFalse(c.onLux(5f, 1_000L))
        assertFalse(c.onTick(4_999L))
        assertTrue(c.onTick(5_000L))
    }

    @Test fun passingShadowDoesNotDim() {
        val c = AutoDimController(thresholdLux = 10f)
        assertFalse(c.onLux(5f, 0L))
        assertFalse(c.onLux(100f, 2_000L))
        assertFalse(c.onTick(10_000L))
    }

    @Test fun restoresAfterSustainedBrightWithHysteresis() {
        val c = AutoDimController(thresholdLux = 10f)
        c.onLux(5f, 0L)
        assertTrue(c.onTick(4_000L))
        // Hysteresis band (above threshold, below restore level): stays dim.
        assertTrue(c.onLux(15f, 5_000L))
        assertTrue(c.onTick(20_000L))
        // Bright enough: restores after the shorter delay.
        assertTrue(c.onLux(100f, 21_000L))
        assertTrue(c.onTick(21_999L))
        assertFalse(c.onTick(22_000L))
    }

    @Test fun noReadingYetNeverDims() {
        val c = AutoDimController(thresholdLux = 10f)
        assertFalse(c.onTick(60_000L))
    }

    @Test fun calibratedThresholdTreatsCurrentLightAsDark() {
        val threshold = NightDimSettings.calibratedThresholdLux(4f)
        assertTrue(threshold > 4f)
        assertEquals(NightDimSettings.MAX_THRESHOLD_LUX, NightDimSettings.calibratedThresholdLux(10_000f))
    }

    @Test fun settingsAreSanitized() {
        val s = NightDimSettings(thresholdLux = 0f, nightBrightnessPercent = 99).sanitized()
        assertEquals(NightDimSettings.MIN_THRESHOLD_LUX, s.thresholdLux)
        assertEquals(NightDimSettings.MAX_NIGHT_BRIGHTNESS_PERCENT, s.nightBrightnessPercent)
    }
}
