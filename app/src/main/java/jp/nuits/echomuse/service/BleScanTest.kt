package jp.nuits.echomuse.service

import android.Manifest
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelUuid
import android.util.Log
import jp.nuits.muse.protocol.CommandFailure
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Verification-only BLE scan: can this Echo hear SwitchBot advertisements,
 * and can Plug Mini power be decoded from them?
 *
 * Format references:
 * - OpenWonderLabs/SwitchBotAPI-BLE devicetypes/plugmini.md (official):
 *   manufacturer data company id 0x0969; payload after the company id is
 *   MAC(6) sequence(1) state(1: 0x00 off / 0x80 on) flags(1) wifiRssi(1)
 *   then overload bit + power: byte10[0-6] is power MSB, byte11 power LSB.
 * - node-switchbot WoPlugMini.parseServiceData_JP/US: same layout with the
 *   2-byte company id included (14 bytes total), power watts =
 *   (((byte12 & 0x7F) << 8) + byte13) / 10, wifi_rssi magnitude byte.
 * - Device type is service-data byte 0 with bit7 cleared:
 *   Plug Mini JP = 'j'/'J', US = 'g'/'G'. Service UUID 0xFD3D.
 */
internal object SwitchBotAdvertisement {
    const val COMPANY_ID = 0x0969
    val SERVICE_UUID: ParcelUuid =
        ParcelUuid(UUID.fromString("0000fd3d-0000-1000-8000-00805f9b34fb"))

    data class PlugMini(
        val isOn: Boolean,
        val powerWatts: Double,
        val overload: Boolean,
        val wifiRssi: Int,
        val sequence: Int,
    )

    fun modelType(serviceData: ByteArray?): Char? {
        if (serviceData == null || serviceData.isEmpty()) return null
        return (serviceData[0].toInt() and 0x7F).toChar()
    }

    fun isPlugMiniType(type: Char?): Boolean = type == 'j' || type == 'J' || type == 'g' || type == 'G'

    /** manufacturerData is the payload after the 0x0969 company id (12 bytes). */
    fun parsePlugMini(manufacturerData: ByteArray?): PlugMini? {
        if (manufacturerData == null || manufacturerData.size < 12) return null
        val b = manufacturerData
        val powerRaw = ((b[10].toInt() and 0x7F) shl 8) or (b[11].toInt() and 0xFF)
        return PlugMini(
            isOn = (b[7].toInt() and 0xFF) == 0x80,
            powerWatts = powerRaw / 10.0,
            overload = (b[10].toInt() and 0x80) != 0,
            wifiRssi = -(b[9].toInt() and 0xFF),
            sequence = b[6].toInt() and 0xFF,
        )
    }

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}

internal object BleScanTest {
    private const val TAG = "EchoMuseBle"

    private class Seen(
        @Volatile var rssi: Int,
        @Volatile var serviceData: ByteArray?,
        @Volatile var manufacturerData: ByteArray?,
        val count: AtomicInteger = AtomicInteger(1),
    )

    suspend fun run(context: Context, scanSeconds: Int): JSONObject {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw CommandFailure(
                "permission_required",
                "ACCESS_FINE_LOCATION is not granted; BLE scan results are empty without it on Android 11. " +
                    "Grant via adb: pm grant jp.nuits.echomuse android.permission.ACCESS_FINE_LOCATION",
            )
        }
        val manager = context.getSystemService(BluetoothManager::class.java)
            ?: throw CommandFailure("unavailable", "BluetoothManager unavailable")
        val adapter = manager.adapter
            ?: throw CommandFailure("unavailable", "Bluetooth adapter unavailable")
        if (!adapter.isEnabled) throw CommandFailure("unavailable", "Bluetooth is off")
        val scanner = adapter.bluetoothLeScanner
            ?: throw CommandFailure("unavailable", "BLE scanner unavailable")

        val total = AtomicInteger(0)
        val switchBot = ConcurrentHashMap<String, Seen>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                total.incrementAndGet()
                val record = result.scanRecord ?: return
                val serviceData = record.getServiceData(SwitchBotAdvertisement.SERVICE_UUID)
                val manufacturerData =
                    record.getManufacturerSpecificData(SwitchBotAdvertisement.COMPANY_ID)
                if (serviceData == null && manufacturerData == null) return
                val mac = result.device.address
                val seen = switchBot[mac]
                if (seen == null) {
                    switchBot[mac] = Seen(result.rssi, serviceData, manufacturerData)
                } else {
                    seen.rssi = result.rssi
                    if (serviceData != null) seen.serviceData = serviceData
                    if (manufacturerData != null) seen.manufacturerData = manufacturerData
                    seen.count.incrementAndGet()
                }
                val type = SwitchBotAdvertisement.modelType(serviceData)
                if (SwitchBotAdvertisement.isPlugMiniType(type)) {
                    val plug = SwitchBotAdvertisement.parsePlugMini(manufacturerData)
                    if (plug != null) {
                        Log.i(
                            TAG,
                            "plugmini mac=$mac rssi=${result.rssi} power_w=${plug.powerWatts} " +
                                "on=${plug.isOn} wifi_rssi=${plug.wifiRssi} seq=${plug.sequence}",
                        )
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "scan failed errorCode=$errorCode")
            }
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setReportDelay(0)
            .build()
        try {
            scanner.startScan(null, settings, callback)
        } catch (e: SecurityException) {
            throw CommandFailure("permission_required", "BLE scan denied: ${e.message}")
        }
        try {
            delay(scanSeconds * 1000L)
        } finally {
            try {
                scanner.stopScan(callback)
            } catch (_: Exception) {
            }
        }

        val devices = JSONArray()
        for ((mac, seen) in switchBot.entries.sortedByDescending { it.value.rssi }) {
            val type = SwitchBotAdvertisement.modelType(seen.serviceData)
            val entry = JSONObject()
                .put("mac", mac)
                .put("rssi", seen.rssi)
                .put("seen_count", seen.count.get())
                .put(
                    "service_data_hex",
                    seen.serviceData?.let { with(SwitchBotAdvertisement) { it.toHex() } }
                        ?: JSONObject.NULL,
                )
                .put(
                    "manufacturer_data_hex",
                    seen.manufacturerData?.let { with(SwitchBotAdvertisement) { it.toHex() } }
                        ?: JSONObject.NULL,
                )
                .put("model_type", type?.toString() ?: JSONObject.NULL)
            if (SwitchBotAdvertisement.isPlugMiniType(type)) {
                val plug = SwitchBotAdvertisement.parsePlugMini(seen.manufacturerData)
                if (plug != null) {
                    entry.put(
                        "plug_mini",
                        JSONObject()
                            .put("is_on", plug.isOn)
                            .put("power_w", plug.powerWatts)
                            .put("overload", plug.overload)
                            .put("wifi_rssi", plug.wifiRssi)
                            .put("sequence", plug.sequence),
                    )
                }
            }
            devices.put(entry)
        }
        return JSONObject()
            .put("scan_seconds", scanSeconds)
            .put("total_advertisements", total.get())
            .put("switchbot_devices", devices)
    }
}
