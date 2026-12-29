package jp.nuits.echomuse.service

import android.Manifest
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * Near-real-time Plug Mini power from BLE advertisements, for the standby
 * dashboard power panel. The hourly Wh record stays with the effie collector;
 * this only feeds the "current W" line.
 *
 * No MAC is hardcoded: any Plug Mini (model type j/J/g/G) heard nearby is a
 * candidate, and the strongest-RSSI fresh one wins, so a replacement plug or
 * a second plug needs no code change.
 *
 * Scan mode is LOW_POWER: the plug advertises many times per second (278 in
 * 20 s measured on device), so even a duty-cycled scan window catches several
 * advertisements, while keeping radio/CPU cost and wake-word impact minimal.
 * When advertisements stop, the last reading is kept and flagged stale so
 * the panel can show it in grey with its reception time.
 *
 * Scanning runs always (standby, call, pairing): BLE scan uses neither the
 * microphone nor the pairing GATT server, and stopping/starting around calls
 * would risk Android's scan-start throttling (5 starts per 30 s).
 */
internal data class PlugCandidate(
    val mac: String,
    val rssi: Int,
    val powerWatts: Double,
    val isOn: Boolean,
    val overload: Boolean,
    val seenAtElapsedMs: Long,
)

data class BlePowerReading(
    val powerWatts: Double,
    val rssi: Int,
    val isOn: Boolean,
    val overload: Boolean,
    val updatedAtElapsedMs: Long,
    /** Wall-clock reception time for the HH:MM label; 0 when unknown. */
    val updatedAtWallMs: Long = 0L,
    /** True once no advertisement has been heard for [BlePowerLogic.STALE_MS]. */
    val stale: Boolean = false,
)

internal object BlePowerLogic {
    /** A candidate counts as present if heard within this window. */
    const val CANDIDATE_FRESH_MS = 30_000L

    /** Reading turns stale (grey last value) after this silence. */
    const val STALE_MS = 60_000L

    /**
     * Silence after which a supposedly-running scan is restarted. Android
     * can silently stop delivering results for a long-running scan while
     * startScan still looks successful (observed 2026-12-27: reception
     * stopped for ~35 h with scanning=true and no error). The plug
     * advertises many times per second, so minutes of silence mean the
     * scan is dead, not that the plug went quiet.
     */
    const val RESTART_SILENCE_MS = 5 * 60_000L

    /** UI/state updates are throttled to at most this often. */
    const val EMIT_INTERVAL_MS = 2_000L

    /** Samples kept for the median smoothing window. */
    const val MEDIAN_WINDOW = 5

    fun selectPlug(candidates: Collection<PlugCandidate>, nowMs: Long): PlugCandidate? =
        candidates
            .filter { nowMs - it.seenAtElapsedMs <= CANDIDATE_FRESH_MS }
            .maxWithOrNull(
                compareBy<PlugCandidate> { it.rssi }.thenBy { it.seenAtElapsedMs },
            )

    fun median(samples: List<Double>): Double? {
        if (samples.isEmpty()) return null
        val sorted = samples.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid]
        else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    fun isStale(updatedAtElapsedMs: Long, nowMs: Long): Boolean =
        updatedAtElapsedMs <= 0L || nowMs - updatedAtElapsedMs > STALE_MS

    fun ageSeconds(updatedAtElapsedMs: Long, nowMs: Long): Long? =
        if (updatedAtElapsedMs <= 0L) null
        else ((nowMs - updatedAtElapsedMs).coerceAtLeast(0L)) / 1000L

    /**
     * True when a scan that claims to be running has heard no Plug Mini
     * advertisement for [RESTART_SILENCE_MS] and should be restarted.
     * [lastPlugSeenMs] is 0 before the first reception, in which case the
     * scan start time is the reference.
     */
    fun shouldRestartScan(
        scanning: Boolean,
        lastPlugSeenMs: Long,
        scanStartedMs: Long,
        nowMs: Long,
    ): Boolean {
        if (!scanning) return false
        val reference = maxOf(lastPlugSeenMs, scanStartedMs)
        return reference > 0L && nowMs - reference > RESTART_SILENCE_MS
    }

    fun isFresh(reading: BlePowerReading?, nowMs: Long): Boolean =
        reading != null && !reading.stale && !isStale(reading.updatedAtElapsedMs, nowMs)

    /**
     * Current-W label: the last received value stays visible when stale
     * (rendered grey by the UI); "— W" only before the first reception.
     */
    fun currentWattsLabel(reading: BlePowerReading?): String =
        reading?.let { "%.1f W".format(it.powerWatts) } ?: "— W"

    /** Power panel lines: current W first, then feeder (hourly Wh) lines. */
    fun panelLines(reading: BlePowerReading?, feederText: String, nowMs: Long): List<String> {
        val feeder = feederText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return (listOf(currentWattsLabel(reading)) + feeder).take(3)
    }
}

internal class BlePowerMonitor(
    private val context: Context,
    private val onReading: (BlePowerReading?) -> Unit,
) {
    private val candidates = ConcurrentHashMap<String, PlugCandidate>()
    private val samples = ArrayDeque<Double>()
    @Volatile private var scanning = false
    @Volatile private var lastStartElapsedMs = 0L
    @Volatile private var lastEmitElapsedMs = 0L
    @Volatile private var lastPlugSeenElapsedMs = 0L
    @Volatile private var lastReading: BlePowerReading? = null
    @Volatile private var permissionLogged = false

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val record = result.scanRecord ?: return
            val serviceData = record.getServiceData(SwitchBotAdvertisement.SERVICE_UUID)
            val type = SwitchBotAdvertisement.modelType(serviceData)
            if (!SwitchBotAdvertisement.isPlugMiniType(type)) return
            val plug = SwitchBotAdvertisement.parsePlugMini(
                record.getManufacturerSpecificData(SwitchBotAdvertisement.COMPANY_ID),
            ) ?: return
            val now = SystemClock.elapsedRealtime()
            lastPlugSeenElapsedMs = now
            candidates[result.device.address] = PlugCandidate(
                mac = result.device.address,
                rssi = result.rssi,
                powerWatts = plug.powerWatts,
                isOn = plug.isOn,
                overload = plug.overload,
                seenAtElapsedMs = now,
            )
            maybeEmit(now)
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "power scan failed errorCode=$errorCode")
            scanning = false
        }
    }

    private fun maybeEmit(nowMs: Long) {
        if (nowMs - lastEmitElapsedMs < BlePowerLogic.EMIT_INTERVAL_MS) return
        val selected = BlePowerLogic.selectPlug(candidates.values, nowMs) ?: return
        lastEmitElapsedMs = nowMs
        synchronized(samples) {
            samples.addLast(selected.powerWatts)
            while (samples.size > BlePowerLogic.MEDIAN_WINDOW) samples.removeFirst()
        }
        val smoothed = synchronized(samples) { BlePowerLogic.median(samples.toList()) }
            ?: selected.powerWatts
        val reading = BlePowerReading(
            powerWatts = smoothed,
            rssi = selected.rssi,
            isOn = selected.isOn,
            overload = selected.overload,
            updatedAtElapsedMs = selected.seenAtElapsedMs,
            updatedAtWallMs = System.currentTimeMillis() - (nowMs - selected.seenAtElapsedMs),
            stale = false,
        )
        lastReading = reading
        onReading(reading)
    }

    /**
     * Idempotent; call periodically (watchdog) so a late permission grant,
     * Bluetooth toggle, or scan failure recovers without a restart.
     * Also emits the stale transition once: the last value stays on the
     * panel, rendered grey, instead of dropping back to "— W".
     */
    fun ensureScanning() {
        val now = SystemClock.elapsedRealtime()
        val reading = lastReading
        if (reading != null && !reading.stale &&
            BlePowerLogic.isStale(reading.updatedAtElapsedMs, now)
        ) {
            val staleReading = reading.copy(stale = true)
            lastReading = staleReading
            synchronized(samples) { samples.clear() }
            candidates.entries.removeIf {
                now - it.value.seenAtElapsedMs > BlePowerLogic.STALE_MS
            }
            onReading(staleReading)
        }
        if (BlePowerLogic.shouldRestartScan(
                scanning, lastPlugSeenElapsedMs, lastStartElapsedMs, now,
            )
        ) {
            // The scan claims to run but nothing has been heard for a
            // while: Android silently stopped delivering results. Stop it
            // so the start path below re-registers a fresh scan. This is
            // what a manual ble.scan_test accidentally achieved when the
            // freeze was first noticed.
            Log.w(TAG, "BLE power scan silent too long; restarting")
            try {
                context.getSystemService(BluetoothManager::class.java)
                    ?.adapter?.bluetoothLeScanner?.stopScan(callback)
            } catch (e: Exception) {
                Log.w(TAG, "BLE power scan stop failed: ${e.message}")
            }
            scanning = false
        }
        if (scanning) return
        // Respect Android's scan-start throttling; retry on a later tick.
        if (now - lastStartElapsedMs < MIN_RESTART_INTERVAL_MS) return
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            if (!permissionLogged) {
                permissionLogged = true
                Log.w(
                    TAG,
                    "ACCESS_FINE_LOCATION not granted; BLE power display disabled. " +
                        "Grant via adb: pm grant jp.nuits.echomuse " +
                        "android.permission.ACCESS_FINE_LOCATION",
                )
            }
            return
        }
        permissionLogged = false
        val manager = context.getSystemService(BluetoothManager::class.java) ?: return
        val adapter = manager.adapter ?: return
        if (!adapter.isEnabled) return
        val scanner = adapter.bluetoothLeScanner ?: return
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .setReportDelay(0)
            .build()
        // A filter is required for long-running scans: Android stops
        // delivering results for filter-less scans (documented for
        // screen-off; observed here on 2026-12-27 with the screen on,
        // reception froze ~35 h with no error). Filtering on the
        // SwitchBot company id (empty data = prefix match on any
        // payload) keeps the scan registered and also cuts callback
        // traffic from unrelated advertisers. The 5-minute silence
        // watchdog stays as a second line of defence.
        val filters = listOf(
            ScanFilter.Builder()
                .setManufacturerData(
                    SwitchBotAdvertisement.COMPANY_ID,
                    byteArrayOf(),
                )
                .build(),
        )
        try {
            lastStartElapsedMs = now
            scanner.startScan(filters, settings, callback)
            scanning = true
            Log.i(TAG, "BLE power scan started (LOW_POWER, filtered)")
        } catch (e: SecurityException) {
            Log.w(TAG, "BLE power scan denied: ${e.message}")
        } catch (e: IllegalStateException) {
            Log.w(TAG, "BLE power scan start failed: ${e.message}")
        }
    }

    fun currentReading(): BlePowerReading? = lastReading

    fun isScanning(): Boolean = scanning

    companion object {
        private const val TAG = "EchoMuseBle"
        private const val MIN_RESTART_INTERVAL_MS = 30_000L
    }
}
