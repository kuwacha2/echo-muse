package jp.nuits.echomuse.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BleScanTestTest {
    // Manufacturer payload after company id 0x0969, per SwitchBotAPI-BLE plugmini.md:
    // MAC(6) seq state flags wifiRssi powerHi powerLo
    private fun plugPayload(
        state: Int = 0x80,
        wifiRssiMagnitude: Int = 55,
        powerRaw: Int = 95, // 9.5 W
        overload: Boolean = false,
    ): ByteArray {
        val hi = ((powerRaw shr 8) and 0x7F) or if (overload) 0x80 else 0
        return byteArrayOf(
            0x01, 0x02, 0x03, 0x04, 0x05, 0x06,
            42, state.toByte(), 0, wifiRssiMagnitude.toByte(),
            hi.toByte(), (powerRaw and 0xFF).toByte(),
        )
    }

    @Test fun parsesPlugMiniPower() {
        val plug = SwitchBotAdvertisement.parsePlugMini(plugPayload())!!
        assertTrue(plug.isOn)
        assertEquals(9.5, plug.powerWatts, 0.001)
        assertFalse(plug.overload)
        assertEquals(-55, plug.wifiRssi)
        assertEquals(42, plug.sequence)
    }

    @Test fun parsesOffAndOverloadAndLargePower() {
        val plug = SwitchBotAdvertisement.parsePlugMini(
            plugPayload(state = 0x00, powerRaw = 12345, overload = true),
        )!!
        assertFalse(plug.isOn)
        assertEquals(1234.5, plug.powerWatts, 0.001)
        assertTrue(plug.overload)
    }

    @Test fun rejectsShortPayload() {
        assertNull(SwitchBotAdvertisement.parsePlugMini(null))
        assertNull(SwitchBotAdvertisement.parsePlugMini(byteArrayOf(1, 2, 3)))
    }

    @Test fun modelTypeClearsEncryptionBit() {
        assertEquals('j', SwitchBotAdvertisement.modelType(byteArrayOf('j'.code.toByte())))
        assertEquals(
            'j',
            SwitchBotAdvertisement.modelType(byteArrayOf(('j'.code or 0x80).toByte())),
        )
        assertNull(SwitchBotAdvertisement.modelType(null))
        assertTrue(SwitchBotAdvertisement.isPlugMiniType('j'))
        assertTrue(SwitchBotAdvertisement.isPlugMiniType('J'))
        assertTrue(SwitchBotAdvertisement.isPlugMiniType('g'))
        assertFalse(SwitchBotAdvertisement.isPlugMiniType('T'))
        assertFalse(SwitchBotAdvertisement.isPlugMiniType(null))
    }
}
