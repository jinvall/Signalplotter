package com.example.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.ScanResult as WifiScanResult
import android.net.wifi.WifiManager
import android.net.wifi.rtt.RangingRequest
import android.net.wifi.rtt.RangingResult
import android.net.wifi.rtt.RangingResultCallback
import android.net.wifi.rtt.WifiRttManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.engine.RssiNavigationEngine
import com.example.engine.SignalAwarenessTracker
import com.example.model.RadioScanSnapshot
import com.example.model.ScannedSignal
import com.example.model.SensorTelemetry
import com.example.model.SignalMobilityStatus
import com.example.model.SignalType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class RadioScannerRepository(private val context: Context) {

    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val bluetoothManager = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter
    private val bleScanner: BluetoothLeScanner? get() = bluetoothAdapter?.bluetoothLeScanner

    private val isWifiRttSupported: Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_RTT)
    } else {
        false
    }

    private val wifiRttManager: WifiRttManager? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && isWifiRttSupported) {
        context.applicationContext.getSystemService(Context.WIFI_RTT_RANGING_SERVICE) as? WifiRttManager
    } else {
        null
    }

    private val signalCache = ConcurrentHashMap<String, ScannedSignal>()
    private val persistedStaticCache = ConcurrentHashMap<String, ScannedSignal>()
    private val wifiScanResultCache = ConcurrentHashMap<String, WifiScanResult>()
    private val awarenessTrackers = ConcurrentHashMap<String, SignalAwarenessTracker>()

    @Volatile
    private var currentTelemetry: SensorTelemetry = SensorTelemetry()

    private val _snapshot = MutableStateFlow(RadioScanSnapshot(isWifiRttSupported = isWifiRttSupported))
    val snapshot: StateFlow<RadioScanSnapshot> = _snapshot.asStateFlow()

    private var scanLoopJob: Job? = null
    private var isReceiversRegistered = false
    private var isBleScanning = false
    private var lockedSignalId: String? = null

    fun updateTelemetry(telemetry: SensorTelemetry) {
        currentTelemetry = telemetry
    }

    fun seedPersistedStaticSignals(saved: List<ScannedSignal>) {
        saved.forEach { sig ->
            persistedStaticCache[sig.id] = sig
        }
        publishSnapshot()
    }

    fun clearPersistedStaticSignals() {
        persistedStaticCache.clear()
        publishSnapshot()
    }

    fun removePersistedStaticSignal(signalId: String) {
        persistedStaticCache.remove(signalId)
        publishSnapshot()
    }

    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == WifiManager.SCAN_RESULTS_AVAILABLE_ACTION) {
                ingestWifiResults()
            }
        }
    }

    private val btDiscoveryReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == BluetoothDevice.ACTION_FOUND) {
                val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                val rssiShort = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
                if (device != null && rssiShort != Short.MIN_VALUE) {
                    val mac = device.address ?: return
                    val name = safeDeviceName(device) ?: "Classic BT Device"
                    val macType = classifyMacType(mac, isBle = false)
                    val ouiVendor = if (macType.contains("Universal")) OuiAndPayloadDecoder.lookupOuiVendor(mac) else null
                    upsertSignal(
                        id = "BT:$mac",
                        name = name,
                        bssidOrMac = mac,
                        rssi = rssiShort.toInt(),
                        type = SignalType.CLASSIC_BT,
                        frequencyMhz = null,
                        bandLabel = "BT",
                        detailLabel = bondLabel(device),
                        macAddressType = macType,
                        ouiVendor = ouiVendor,
                        deviceClassLabel = safeDeviceClass(device)
                    )
                    publishSnapshot(btPacketTime = System.currentTimeMillis())
                }
            }
        }
    }

    private val bleScanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val mac = device.address ?: return
            val record = result.scanRecord
            val decodedBlob = OuiAndPayloadDecoder.decodeBleRawBlob(record?.bytes, record)
            val recordName = record?.deviceName ?: decodedBlob.apOrDeviceNameHint
            val deviceName = if (!recordName.isNullOrBlank()) {
                recordName
            } else {
                safeDeviceName(device) ?: "BLE Beacon"
            }

            val txPower = record?.txPowerLevel?.takeIf { it != Int.MIN_VALUE && it in -100..20 }
            val mfgLabel = extractManufacturerLabel(record) ?: decodedBlob.manufacturerHint
            val blePayloadHint = decodedBlob.payloadHint ?: OuiAndPayloadDecoder.decodeBlePayloadHint(record)
            val services = extractServiceLabels(record)
            val connectable = result.isConnectable
            val macType = classifyMacType(mac, isBle = true)
            val ouiVendor = if (macType.contains("Public")) OuiAndPayloadDecoder.lookupOuiVendor(mac) else null

            upsertSignal(
                id = "BLE:$mac",
                name = deviceName,
                bssidOrMac = mac,
                rssi = result.rssi,
                type = SignalType.BLE,
                frequencyMhz = null,
                bandLabel = "BLE",
                detailLabel = if (connectable) "Connectable" else "Advertisement",
                macAddressType = macType,
                ouiVendor = ouiVendor,
                manufacturerLabel = mfgLabel,
                blePayloadHint = blePayloadHint,
                serviceLabels = services,
                txPowerDbm = txPower,
                deviceClassLabel = safeDeviceClass(device),
                isConnectable = connectable,
                decodedAsciiStrings = decodedBlob.asciiStrings,
                decodedBase64Payloads = decodedBlob.base64DecodedStrings,
                rawBlobBase64 = decodedBlob.rawBlobBase64,
                decodedManufacturerHint = decodedBlob.manufacturerHint,
                decodedApOrDeviceNameHint = decodedBlob.apOrDeviceNameHint
            )
            publishSnapshot(btPacketTime = System.currentTimeMillis())
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
        }

        override fun onScanFailed(errorCode: Int) {
            isBleScanning = false
        }
    }

    fun setLockedSignalId(id: String?) {
        lockedSignalId = id
    }

    fun hasRequiredScanPermissions(): Boolean {
        val hasLocation = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val hasBtScan = ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_SCAN
            ) == PackageManager.PERMISSION_GRANTED
            hasLocation && hasBtScan
        } else {
            hasLocation
        }
    }

    fun startScanning(scope: CoroutineScope) {
        registerReceivers()
        startBleScanIfPermitted()
        startClassicDiscoveryIfPermitted()

        if (scanLoopJob?.isActive == true) return
        scanLoopJob = scope.launch(Dispatchers.Default) {
            var tick = 0
            while (isActive) {
                ingestWifiResults()
                rangeLockedApWithRttIfCapable()
                if (tick % 6 == 0) {
                    triggerWifiScan()
                }
                if (tick % 4 == 0 && !isBleScanning) {
                    startBleScanIfPermitted()
                }
                recordSweepPresenceTick()
                pruneStaleSignals()
                publishSnapshot()
                tick++
                delay(2000L)
            }
        }
    }

    fun triggerImmediateSweep() {
        triggerWifiScan()
        ingestWifiResults()
        rangeLockedApWithRttIfCapable()
        startBleScanIfPermitted()
        startClassicDiscoveryIfPermitted()
        publishSnapshot()
    }

    fun stopScanning() {
        scanLoopJob?.cancel()
        scanLoopJob = null
        stopBleScanSafely()
        stopClassicDiscoverySafely()
        unregisterReceivers()
        _snapshot.value = _snapshot.value.copy(isScanning = false)
    }

    @SuppressLint("MissingPermission")
    private fun rangeLockedApWithRttIfCapable() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val rttMgr = wifiRttManager ?: return
        if (!rttMgr.isAvailable) return
        if (!hasWifiPermission()) return
        val targetId = lockedSignalId ?: return
        val scanResult = wifiScanResultCache[targetId] ?: return
        if (!scanResult.is80211mcResponder) return

        try {
            val request = RangingRequest.Builder().addAccessPoint(scanResult).build()
            rttMgr.startRanging(request, context.mainExecutor, object : RangingResultCallback() {
                override fun onRangingFailure(code: Int) = Unit

                override fun onRangingResults(results: MutableList<RangingResult>) {
                    val result = results.firstOrNull() ?: return
                    if (result.status == RangingResult.STATUS_SUCCESS) {
                        val distM = (result.distanceMm / 1000.0).coerceIn(0.2, 120.0)
                        val stdM = (result.distanceStdDevMm / 1000.0).coerceAtLeast(0.1)
                        val existing = signalCache[targetId] ?: return
                        signalCache[targetId] = existing.copy(
                            rttDistanceMeters = distM,
                            rttStdDevMeters = stdM,
                            estimatedDistanceMeters = distM,
                            rssiDbm = result.rssi,
                            lastSeenMs = System.currentTimeMillis()
                        )
                        publishSnapshot()
                    }
                }
            })
        } catch (_: SecurityException) {
        } catch (_: IllegalArgumentException) {
        }
    }

    private fun registerReceivers() {
        if (isReceiversRegistered) return
        isReceiversRegistered = true
        val wifiFilter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        val btFilter = IntentFilter(BluetoothDevice.ACTION_FOUND)
        ContextCompat.registerReceiver(
            context,
            wifiReceiver,
            wifiFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        ContextCompat.registerReceiver(
            context,
            btDiscoveryReceiver,
            btFilter,
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    private fun unregisterReceivers() {
        if (!isReceiversRegistered) return
        isReceiversRegistered = false
        runCatching { context.unregisterReceiver(wifiReceiver) }
        runCatching { context.unregisterReceiver(btDiscoveryReceiver) }
    }

    @SuppressLint("MissingPermission")
    private fun triggerWifiScan() {
        val wm = wifiManager ?: return
        if (!wm.isWifiEnabled) return
        if (!hasWifiPermission()) return
        try {
            @Suppress("DEPRECATION")
            wm.startScan()
        } catch (_: SecurityException) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun ingestWifiResults() {
        val wm = wifiManager ?: return
        if (!hasWifiPermission()) return
        val results = try {
            wm.scanResults
        } catch (_: SecurityException) {
            emptyList()
        } ?: emptyList()

        val now = System.currentTimeMillis()
        for (sr in results) {
            val bssid = sr.BSSID ?: continue
            val id = "WIFI:$bssid"
            wifiScanResultCache[id] = sr

            val rawSsid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                sr.wifiSsid?.toString()?.trim('"')
            } else {
                @Suppress("DEPRECATION")
                sr.SSID
            }
            val displaySsid = if (rawSsid.isNullOrBlank()) "<Hidden SSID>" else rawSsid
            val freq = sr.frequency
            val band = when {
                freq >= 5925 -> "6 GHz"
                freq >= 4900 -> "5 GHz"
                else -> "2.4 GHz"
            }
            val sec = parseWifiSecurity(sr.capabilities)
            val widthLabel = when (sr.channelWidth) {
                WifiScanResult.CHANNEL_WIDTH_20MHZ -> "20 MHz"
                WifiScanResult.CHANNEL_WIDTH_40MHZ -> "40 MHz"
                WifiScanResult.CHANNEL_WIDTH_80MHZ -> "80 MHz"
                WifiScanResult.CHANNEL_WIDTH_160MHZ -> "160 MHz"
                WifiScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> "80+80 MHz"
                else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    sr.channelWidth == WifiScanResult.CHANNEL_WIDTH_320MHZ
                ) "320 MHz" else null
            }
            val standardLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                when (sr.wifiStandard) {
                    WifiScanResult.WIFI_STANDARD_11BE -> "Wi-Fi 7 (802.11be)"
                    WifiScanResult.WIFI_STANDARD_11AX -> "Wi-Fi 6 (802.11ax)"
                    WifiScanResult.WIFI_STANDARD_11AC -> "Wi-Fi 5 (802.11ac)"
                    WifiScanResult.WIFI_STANDARD_11N -> "Wi-Fi 4 (802.11n)"
                    WifiScanResult.WIFI_STANDARD_LEGACY -> "802.11a/b/g"
                    else -> null
                }
            } else {
                null
            }
            val serviceTags = buildList {
                if (sr.is80211mcResponder) add("802.11mc RTT")
                if (sr.isPasspointNetwork) add("Passpoint")
            }
            val macType = classifyMacType(bssid, isBle = false)
            val ieChunks = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                sr.informationElements.mapNotNull { ie ->
                    runCatching {
                        val buf = ie.bytes.duplicate()
                        val arr = ByteArray(buf.remaining())
                        buf.get(arr)
                        WifiIeChunk(id = ie.id, idExt = ie.idExt, bytes = arr)
                    }.getOrNull()
                }
            } else {
                emptyList()
            }
            val decodedIe = OuiAndPayloadDecoder.decodeWifiInformationElements(ieChunks, rawSsid)
            val ouiVendor = OuiAndPayloadDecoder.lookupOuiVendor(bssid)

            upsertSignal(
                id = id,
                name = displaySsid,
                bssidOrMac = bssid.uppercase(),
                rssi = sr.level,
                type = SignalType.WIFI,
                frequencyMhz = freq,
                bandLabel = band,
                detailLabel = sec,
                timestampMs = now,
                channelNumber = frequencyToChannel(freq),
                channelWidthLabel = widthLabel,
                wifiStandardLabel = standardLabel,
                capabilitiesRaw = sr.capabilities?.takeIf { it.isNotBlank() },
                macAddressType = macType,
                ouiVendor = ouiVendor,
                serviceLabels = serviceTags,
                isRttCapable = sr.is80211mcResponder,
                decodedAsciiStrings = decodedIe.asciiStrings,
                decodedBase64Payloads = decodedIe.base64DecodedStrings,
                rawBlobBase64 = decodedIe.rawBlobBase64,
                decodedManufacturerHint = decodedIe.manufacturerHint,
                decodedApOrDeviceNameHint = decodedIe.apOrDeviceNameHint
            )
        }
        if (results.isNotEmpty()) {
            publishSnapshot(wifiScanTime = now)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBleScanIfPermitted() {
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) return
        if (!hasBluetoothScanPermission()) return
        if (isBleScanning) return
        val scanner = bleScanner ?: return

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        try {
            scanner.startScan(null, settings, bleScanCallback)
            isBleScanning = true
        } catch (_: SecurityException) {
            isBleScanning = false
        } catch (_: IllegalStateException) {
            isBleScanning = false
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScanSafely() {
        if (!isBleScanning) return
        isBleScanning = false
        if (!hasBluetoothScanPermission()) return
        try {
            bleScanner?.stopScan(bleScanCallback)
        } catch (_: SecurityException) {
        } catch (_: IllegalStateException) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun startClassicDiscoveryIfPermitted() {
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) return
        if (!hasBluetoothScanPermission()) return
        try {
            if (!adapter.isDiscovering) {
                adapter.startDiscovery()
            }
        } catch (_: SecurityException) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopClassicDiscoverySafely() {
        val adapter = bluetoothAdapter ?: return
        if (!hasBluetoothScanPermission()) return
        try {
            if (adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }
        } catch (_: SecurityException) {
        }
    }

    private fun upsertSignal(
        id: String,
        name: String,
        bssidOrMac: String,
        rssi: Int,
        type: SignalType,
        frequencyMhz: Int?,
        bandLabel: String,
        detailLabel: String,
        timestampMs: Long = System.currentTimeMillis(),
        channelNumber: Int? = null,
        channelWidthLabel: String? = null,
        wifiStandardLabel: String? = null,
        capabilitiesRaw: String? = null,
        macAddressType: String = "Hardware OUI",
        ouiVendor: String? = null,
        manufacturerLabel: String? = null,
        blePayloadHint: String? = null,
        serviceLabels: List<String> = emptyList(),
        txPowerDbm: Int? = null,
        deviceClassLabel: String? = null,
        isConnectable: Boolean? = null,
        isRttCapable: Boolean = false,
        decodedAsciiStrings: List<String> = emptyList(),
        decodedBase64Payloads: List<String> = emptyList(),
        rawBlobBase64: String? = null,
        decodedManufacturerHint: String? = null,
        decodedApOrDeviceNameHint: String? = null
    ) {
        val prev = signalCache[id]
        val smoothed = if (prev != null) {
            0.4 * rssi + 0.6 * prev.smoothedRssiDbm
        } else {
            rssi.toDouble()
        }
        val effectiveTxPower = txPowerDbm ?: prev?.txPowerDbm
        val dist = prev?.rttDistanceMeters ?: RssiNavigationEngine.estimateDistanceMeters(
            rssiDbm = smoothed,
            type = type,
            frequencyMhz = frequencyMhz,
            advertisedTxPowerDbm = effectiveTxPower
        )
        val bestName = if (name.startsWith("BLE Beacon") || name.startsWith("Classic BT") || name == "<Hidden SSID>") {
            prev?.name?.takeIf { !it.startsWith("BLE Beacon") && !it.startsWith("Classic BT") } ?: name
        } else {
            name
        }
        val mergedServices = if (serviceLabels.isNotEmpty()) {
            serviceLabels
        } else {
            prev?.serviceLabels ?: emptyList()
        }
        val mergedAscii = ((decodedAsciiStrings + (prev?.decodedAsciiStrings ?: emptyList())).distinct()).take(8)
        val mergedBase64 = ((decodedBase64Payloads + (prev?.decodedBase64Payloads ?: emptyList())).distinct()).take(6)

        val updatedSignal = ScannedSignal(
            id = id,
            name = bestName,
            bssidOrMac = bssidOrMac.uppercase(),
            rssiDbm = rssi,
            smoothedRssiDbm = smoothed,
            type = type,
            frequencyMhz = frequencyMhz,
            bandLabel = bandLabel,
            detailLabel = detailLabel,
            lastSeenMs = timestampMs,
            estimatedDistanceMeters = dist,
            firstSeenMs = prev?.firstSeenMs ?: timestampMs,
            observationCount = (prev?.observationCount ?: 0) + 1,
            channelNumber = channelNumber ?: prev?.channelNumber,
            channelWidthLabel = channelWidthLabel ?: prev?.channelWidthLabel,
            wifiStandardLabel = wifiStandardLabel ?: prev?.wifiStandardLabel,
            capabilitiesRaw = capabilitiesRaw ?: prev?.capabilitiesRaw,
            macAddressType = macAddressType,
            ouiVendor = ouiVendor ?: prev?.ouiVendor,
            manufacturerLabel = manufacturerLabel ?: prev?.manufacturerLabel,
            blePayloadHint = blePayloadHint ?: prev?.blePayloadHint,
            serviceLabels = mergedServices,
            txPowerDbm = effectiveTxPower,
            deviceClassLabel = deviceClassLabel ?: prev?.deviceClassLabel,
            isConnectable = isConnectable ?: prev?.isConnectable,
            isRttCapable = isRttCapable || (prev?.isRttCapable == true),
            rttDistanceMeters = prev?.rttDistanceMeters,
            rttStdDevMeters = prev?.rttStdDevMeters,
            decodedAsciiStrings = mergedAscii,
            decodedBase64Payloads = mergedBase64,
            rawBlobBase64 = rawBlobBase64 ?: prev?.rawBlobBase64,
            decodedManufacturerHint = decodedManufacturerHint ?: prev?.decodedManufacturerHint,
            decodedApOrDeviceNameHint = decodedApOrDeviceNameHint ?: prev?.decodedApOrDeviceNameHint
        )
        signalCache[id] = updatedSignal

        val tracker = awarenessTrackers.getOrPut(id) { SignalAwarenessTracker(id, updatedSignal.firstSeenMs) }
        tracker.recordHit(
            rssiDbm = rssi,
            smoothedRssiDbm = smoothed,
            telemetry = currentTelemetry,
            nowMs = timestampMs
        )
    }

    private fun recordSweepPresenceTick() {
        val now = System.currentTimeMillis()
        val movingNow = currentTelemetry.isMoving
        signalCache.values.forEach { sig ->
            val tracker = awarenessTrackers[sig.id] ?: return@forEach
            val recentWindow = if (sig.type == SignalType.WIFI) 30_000L else 6_000L
            tracker.recordSweepTick((now - sig.lastSeenMs) <= recentWindow, movingNow)
        }
    }

    private fun pruneStaleSignals() {
        val cutoff = System.currentTimeMillis() - 120_000L
        val keysToRemove = signalCache.entries
            .filter { it.value.lastSeenMs < cutoff && it.key != lockedSignalId }
            .map { it.key }
        keysToRemove.forEach {
            signalCache.remove(it)
            wifiScanResultCache.remove(it)
            awarenessTrackers.remove(it)
        }
    }

    private fun publishSnapshot(
        wifiScanTime: Long = _snapshot.value.lastWifiScanMs,
        btPacketTime: Long = _snapshot.value.lastBtPacketMs
    ) {
        val now = System.currentTimeMillis()
        val liveIds = HashSet<String>()
        val evaluatedLive = signalCache.values.map { sig ->
            liveIds.add(sig.id)
            val savedPrior = persistedStaticCache[sig.id]
            val tracker = awarenessTrackers[sig.id]
            if (tracker != null) {
                val eval = tracker.evaluate(sig, now)
                val resolvedBearing = if (eval.bearingResolved) {
                    eval.estimatedBearingDeg
                } else {
                    savedPrior?.estimatedBearingDeg ?: eval.estimatedBearingDeg
                }
                val isResolved = eval.bearingResolved || (savedPrior?.bearingResolved == true)
                val updated = sig.copy(
                    mobilityStatus = eval.mobilityStatus,
                    mobilityConfidence = eval.mobilityConfidence,
                    mobilityReason = eval.mobilityReason,
                    rssiStdDevDb = eval.rssiStdDevDb,
                    dutyCyclePercent = eval.dutyCyclePercent,
                    isCurrentlyPresent = eval.isCurrentlyPresent,
                    estimatedBearingDeg = resolvedBearing,
                    bearingResolved = isResolved,
                    bearingSectorCount = eval.bearingSectorCount,
                    isSavedFromPriorSession = false
                )
                if (updated.mobilityStatus == SignalMobilityStatus.STATIC) {
                    persistedStaticCache[updated.id] = updated.copy(isSavedFromPriorSession = false)
                }
                updated
            } else {
                sig
            }
        }
        val savedOnly = persistedStaticCache.values.filter { it.id !in liveIds }
        val combined = evaluatedLive + savedOnly

        val sorted = combined.sortedWith(
            compareByDescending<ScannedSignal> { it.isCurrentlyPresent }
                .thenByDescending { it.smoothedRssiDbm }
        )
        val staticCnt = sorted.count { it.mobilityStatus == SignalMobilityStatus.STATIC }
        val transientCnt = sorted.count { it.mobilityStatus == SignalMobilityStatus.TRANSIENT }
        val observingCnt = sorted.count { it.mobilityStatus == SignalMobilityStatus.OBSERVING }
        val savedCnt = sorted.count { it.isSavedFromPriorSession }

        val wifiOn = wifiManager?.isWifiEnabled == true
        val btSupported = bluetoothAdapter != null
        val btEnabled = bluetoothAdapter?.isEnabled == true

        val status = when {
            !hasRequiredScanPermissions() -> "Permissions required for live RF scanning"
            !wifiOn && !btEnabled -> "Wi-Fi and Bluetooth radios are off"
            !btSupported -> "Wi-Fi active • Bluetooth radio unavailable on this hardware"
            !btEnabled -> "Wi-Fi active • Enable Bluetooth to discover BT/BLE devices"
            else -> "Live RF awareness active • $staticCnt Static / $transientCnt Transient"
        }

        _snapshot.value = RadioScanSnapshot(
            signals = sorted,
            isWifiEnabled = wifiOn,
            isBluetoothSupported = btSupported,
            isBluetoothEnabled = btEnabled,
            isWifiRttSupported = isWifiRttSupported,
            lastWifiScanMs = wifiScanTime,
            lastBtPacketMs = btPacketTime,
            isScanning = scanLoopJob?.isActive == true,
            statusMessage = status,
            staticCount = staticCnt,
            transientCount = transientCnt,
            observingCount = observingCnt,
            savedStaticCount = savedCnt
        )
    }

    private fun hasWifiPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val nearby = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.NEARBY_WIFI_DEVICES
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return fine || nearby
    }

    private fun hasBluetoothScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_SCAN
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice): String? {
        if (!hasBluetoothConnectPermission()) return null
        return try {
            device.name?.takeIf { it.isNotBlank() }
        } catch (_: SecurityException) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceClass(device: BluetoothDevice): String? {
        if (!hasBluetoothConnectPermission()) return null
        return try {
            val major = device.bluetoothClass?.majorDeviceClass ?: return null
            when (major) {
                BluetoothClass.Device.Major.AUDIO_VIDEO -> "Audio / Video"
                BluetoothClass.Device.Major.COMPUTER -> "Computer"
                BluetoothClass.Device.Major.PHONE -> "Phone"
                BluetoothClass.Device.Major.PERIPHERAL -> "HID / Peripheral"
                BluetoothClass.Device.Major.WEARABLE -> "Wearable"
                BluetoothClass.Device.Major.HEALTH -> "Health Sensor"
                BluetoothClass.Device.Major.IMAGING -> "Imaging"
                BluetoothClass.Device.Major.NETWORKING -> "Networking"
                BluetoothClass.Device.Major.TOY -> "Smart Toy"
                else -> null
            }
        } catch (_: SecurityException) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun bondLabel(device: BluetoothDevice): String {
        if (!hasBluetoothConnectPermission()) return "Classic BT"
        return try {
            when (device.bondState) {
                BluetoothDevice.BOND_BONDED -> "Paired"
                BluetoothDevice.BOND_BONDING -> "Pairing"
                else -> "Unpaired"
            }
        } catch (_: SecurityException) {
            "Classic BT"
        }
    }

    private fun parseWifiSecurity(capabilities: String?): String {
        if (capabilities.isNullOrBlank()) return "Open"
        return when {
            capabilities.contains("WPA3") || capabilities.contains("SAE") -> "WPA3"
            capabilities.contains("WPA2") -> "WPA2"
            capabilities.contains("WPA") -> "WPA"
            capabilities.contains("WEP") -> "WEP"
            else -> "Open"
        }
    }

    private fun frequencyToChannel(freqMhz: Int): Int? = when {
        freqMhz == 2484 -> 14
        freqMhz in 2412..2472 -> (freqMhz - 2407) / 5
        freqMhz in 5180..5885 -> (freqMhz - 5000) / 5
        freqMhz in 5955..7115 -> (freqMhz - 5950) / 5
        else -> null
    }

    private fun classifyMacType(mac: String, isBle: Boolean): String {
        val firstOctet = mac.split(":").firstOrNull()?.toIntOrNull(16) ?: return "Unknown"
        if (isBle) {
            val topBits = (firstOctet and 0xC0) ushr 6
            return when (topBits) {
                3 -> "Random Static Address"
                1 -> "Resolvable Private (Rotating)"
                0 -> "Non-Resolvable Private"
                else -> "Public / Hardware MAC"
            }
        }
        val isLocallyAdministered = (firstOctet and 0x02) != 0
        return if (isLocallyAdministered) "Locally Administered / Virtual MAC" else "Universal Hardware OUI"
    }

    private fun extractManufacturerLabel(record: android.bluetooth.le.ScanRecord?): String? {
        val data = record?.manufacturerSpecificData ?: return null
        if (data.size() == 0) return null
        val companyId = data.keyAt(0)
        val hex = String.format("0x%04X", companyId)
        val name = when (companyId) {
            0x004C -> "Apple Inc."
            0x0006 -> "Microsoft"
            0x00E0 -> "Google"
            0x0075 -> "Samsung"
            0x0059 -> "Nordic Semiconductor"
            0x0087 -> "Garmin"
            0x000D -> "Texas Instruments"
            0x0157 -> "Anhui Huami / Zepp"
            0x02D5 -> "Tile / Life360"
            0x038F -> "Xiaomi"
            0x00D2 -> "Dialog Semiconductor"
            else -> "SIG Vendor"
        }
        return "$name ($hex)"
    }

    private fun extractServiceLabels(record: android.bluetooth.le.ScanRecord?): List<String> {
        val uuids = record?.serviceUuids ?: return emptyList()
        return uuids.map { parcelUuid ->
            val shortHex = parcelUuid.uuid.toString().substring(4, 8).uppercase()
            when (shortHex) {
                "FE9F" -> "Google Fast Pair (0xFE9F)"
                "FEAA" -> "Eddystone Beacon (0xFEAA)"
                "FD6F" -> "Exposure / Proximity (0xFD6F)"
                "FEED" -> "Tile Tracker (0xFEED)"
                "180D" -> "Heart Rate (0x180D)"
                "180F" -> "Battery Service (0x180F)"
                "1812" -> "BLE HID / Input (0x1812)"
                "180A" -> "Device Info (0x180A)"
                "184E", "184D", "1853" -> "LE Audio (0x$shortHex)"
                else -> "UUID 0x$shortHex"
            }
        }.distinct().take(4)
    }
}
