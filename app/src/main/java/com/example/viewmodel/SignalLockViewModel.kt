package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.SignalLockDatabase
import com.example.data.StaticSignalRepository
import com.example.engine.RssiNavigationEngine
import com.example.model.HeadingLockStatus
import com.example.model.RadioScanSnapshot
import com.example.model.RssiCalibrationUiState
import com.example.model.ScannedSignal
import com.example.model.SensorTelemetry
import com.example.model.SignalFilter
import com.example.model.SignalMobilityStatus
import com.example.model.SignalType
import com.example.model.TargetLockState
import com.example.sensors.DeviceSensorTracker
import com.example.sensors.RadioScannerRepository
import com.example.sensors.SignalCalibrationStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

data class SignalLockUiState(
    val hasPermissions: Boolean = false,
    val scanSnapshot: RadioScanSnapshot = RadioScanSnapshot(),
    val filteredSignals: List<ScannedSignal> = emptyList(),
    val selectedFilter: SignalFilter = SignalFilter.ALL,
    val searchQuery: String = "",
    val telemetry: SensorTelemetry = SensorTelemetry(),
    val targetLockState: TargetLockState? = null,
    val isHeadingUpRadar: Boolean = true,
    val calibrationUiState: RssiCalibrationUiState = RssiCalibrationUiState(),
    val overviewRangeMeters: Float = 35f,
    val selectedOverviewSignalId: String? = null
)

class SignalLockViewModel(application: Application) : AndroidViewModel(application) {

    private val scannerRepo = RadioScannerRepository(application.applicationContext)
    private val sensorTracker = DeviceSensorTracker(application.applicationContext)
    private val calibrationStore = SignalCalibrationStore(application.applicationContext)
    private val staticSignalRepo by lazy {
        StaticSignalRepository(SignalLockDatabase.getInstance(application).staticSignalDao())
    }
    private val navEngine = RssiNavigationEngine()
    private val lastSavedStaticSignatures = mutableMapOf<String, String>()

    private val _hasPermissions = MutableStateFlow(scannerRepo.hasRequiredScanPermissions())
    private val _selectedFilter = MutableStateFlow(SignalFilter.ALL)
    private val _searchQuery = MutableStateFlow("")
    private val _targetLockState = MutableStateFlow<TargetLockState?>(null)
    private val _isHeadingUpRadar = MutableStateFlow(true)
    private val _calibrationUiState = MutableStateFlow(RssiCalibrationUiState())
    private val _overviewRangeMeters = MutableStateFlow(35f)
    private val _selectedOverviewSignalId = MutableStateFlow<String?>(null)

    private var targetTrackingJob: Job? = null
    private var calibrationJob: Job? = null

    val uiState: StateFlow<SignalLockUiState> = combine(
        _hasPermissions,
        scannerRepo.snapshot,
        _selectedFilter,
        _searchQuery,
        sensorTracker.telemetry,
        _targetLockState,
        _isHeadingUpRadar,
        _calibrationUiState,
        _overviewRangeMeters,
        _selectedOverviewSignalId
    ) { values ->
        val perms = values[0] as Boolean
        val snapshot = values[1] as RadioScanSnapshot
        val filter = values[2] as SignalFilter
        val query = values[3] as String
        val telemetry = values[4] as SensorTelemetry
        val lockState = values[5] as TargetLockState?
        val headingUp = values[6] as Boolean
        val calState = values[7] as RssiCalibrationUiState
        val overviewRange = values[8] as Float
        val selectedOverviewId = values[9] as String?

        val trimmed = query.trim().lowercase()
        val filtered = snapshot.signals.filter { sig ->
            val matchesFilter = when (filter) {
                SignalFilter.ALL -> true
                SignalFilter.STATIC -> sig.mobilityStatus == SignalMobilityStatus.STATIC
                SignalFilter.TRANSIENT -> sig.mobilityStatus == SignalMobilityStatus.TRANSIENT
                SignalFilter.WIFI -> sig.type == SignalType.WIFI
                SignalFilter.BLUETOOTH -> sig.type == SignalType.BLE || sig.type == SignalType.CLASSIC_BT
            }
            val matchesQuery = trimmed.isEmpty() ||
                sig.name.lowercase().contains(trimmed) ||
                sig.bssidOrMac.lowercase().contains(trimmed) ||
                (sig.ouiVendor?.lowercase()?.contains(trimmed) == true) ||
                (sig.manufacturerLabel?.lowercase()?.contains(trimmed) == true)
            matchesFilter && matchesQuery
        }

        SignalLockUiState(
            hasPermissions = perms,
            scanSnapshot = snapshot,
            filteredSignals = filtered,
            selectedFilter = filter,
            searchQuery = query,
            telemetry = telemetry,
            targetLockState = lockState,
            isHeadingUpRadar = headingUp,
            calibrationUiState = calState,
            overviewRangeMeters = overviewRange,
            selectedOverviewSignalId = selectedOverviewId
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = SignalLockUiState(hasPermissions = scannerRepo.hasRequiredScanPermissions())
    )

    init {
        sensorTracker.start()
        viewModelScope.launch {
            sensorTracker.telemetry.collect { telemetry ->
                scannerRepo.updateTelemetry(telemetry)
            }
        }
        viewModelScope.launch {
            val savedSignals = withContext(Dispatchers.IO) {
                staticSignalRepo.loadPersistedStaticSignals()
            }
            if (savedSignals.isNotEmpty()) {
                scannerRepo.seedPersistedStaticSignals(savedSignals)
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            scannerRepo.snapshot.collect { snap ->
                val liveStatics = snap.signals.filter {
                    it.mobilityStatus == SignalMobilityStatus.STATIC && !it.isSavedFromPriorSession
                }
                val lock = _targetLockState.value
                val enrichedStatics = liveStatics.map { sig ->
                    if (lock != null && lock.target.id == sig.id && lock.headingLockStatus == HeadingLockStatus.HEADING_VERIFIED) {
                        sig.copy(
                            estimatedBearingDeg = lock.activeDisplayedBearingDeg,
                            bearingResolved = true,
                            estimatedDistanceMeters = lock.estimatedDistanceMeters
                        )
                    } else {
                        sig
                    }
                }
                val changed = enrichedStatics.filter { sig ->
                    val sigKey = "${sig.name}|${sig.bearingResolved}|${sig.estimatedBearingDeg?.roundToInt()}|${sig.observationCount / 2}|${sig.rssiDbm / 3}"
                    val prev = lastSavedStaticSignatures[sig.id]
                    if (prev != sigKey) {
                        lastSavedStaticSignatures[sig.id] = sigKey
                        true
                    } else {
                        false
                    }
                }
                if (changed.isNotEmpty()) {
                    staticSignalRepo.saveStaticSignals(changed)
                }
            }
        }
        if (_hasPermissions.value) {
            scannerRepo.startScanning(viewModelScope)
        }
    }

    fun onPermissionsUpdated() {
        val granted = scannerRepo.hasRequiredScanPermissions()
        _hasPermissions.value = granted
        if (granted) {
            scannerRepo.startScanning(viewModelScope)
            scannerRepo.triggerImmediateSweep()
        }
    }

    fun onResumeSensors() {
        sensorTracker.start()
        if (scannerRepo.hasRequiredScanPermissions()) {
            _hasPermissions.value = true
            scannerRepo.startScanning(viewModelScope)
        }
    }

    fun onPauseSensors() {
        sensorTracker.stop()
        scannerRepo.stopScanning()
    }

    fun setFilter(filter: SignalFilter) {
        _selectedFilter.value = filter
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setOverviewRangeMeters(rangeMeters: Float) {
        _overviewRangeMeters.value = rangeMeters
    }

    fun selectOverviewSignal(signalId: String?) {
        _selectedOverviewSignalId.value = signalId
    }

    fun clearPersistedStaticSignals() {
        viewModelScope.launch(Dispatchers.IO) {
            staticSignalRepo.clearAll()
            lastSavedStaticSignatures.clear()
        }
        scannerRepo.clearPersistedStaticSignals()
    }

    fun removePersistedStaticSignal(signalId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            staticSignalRepo.removeSignal(signalId)
            lastSavedStaticSignatures.remove(signalId)
        }
        scannerRepo.removePersistedStaticSignal(signalId)
    }

    fun triggerManualScan() {
        if (scannerRepo.hasRequiredScanPermissions()) {
            scannerRepo.startScanning(viewModelScope)
            scannerRepo.triggerImmediateSweep()
        }
    }

    fun lockOnTarget(signal: ScannedSignal) {
        calibrationJob?.cancel()
        calibrationJob = null
        scannerRepo.setLockedSignalId(signal.id)
        sensorTracker.resetRelativeHeadingZero()

        val savedCal = calibrationStore.getCalibration(signal.bssidOrMac)
        val initial = navEngine.lockTarget(
            signal = signal,
            telemetry = sensorTracker.telemetry.value,
            customTxPower1m = savedCal?.calibratedTxPower1m
        )
        _targetLockState.value = initial
        _calibrationUiState.value = RssiCalibrationUiState(
            selectedDistanceMeters = savedCal?.knownDistanceMeters ?: 1.0,
            savedCalibration = savedCal,
            feedbackMessage = savedCal?.let {
                "Loaded saved calibration (${String.format("%.1f", it.knownDistanceMeters)}m → Tx@1m = ${String.format("%.1f", it.calibratedTxPower1m)} dBm)"
            } ?: ""
        )
        startTargetTrackingLoop(signal.id)
    }

    fun unlockTarget() {
        calibrationJob?.cancel()
        calibrationJob = null
        targetTrackingJob?.cancel()
        targetTrackingJob = null
        scannerRepo.setLockedSignalId(null)
        navEngine.unlockTarget()
        _targetLockState.value = null
        _calibrationUiState.value = RssiCalibrationUiState()
    }

    fun answerCalibrationQuestion(answerYes: Boolean) {
        val updated = navEngine.answerCalibrationQuestion(
            answerYes = answerYes,
            telemetry = sensorTracker.telemetry.value
        )
        if (updated != null) {
            _targetLockState.value = updated
        }
    }

    fun recenterInitialLock() {
        sensorTracker.resetRelativeHeadingZero()
        val reset = navEngine.recenterBaseline(sensorTracker.telemetry.value)
        if (reset != null) {
            _targetLockState.value = reset
        }
    }

    fun toggleRadarOrientation() {
        _isHeadingUpRadar.value = !_isHeadingUpRadar.value
    }

    fun setManualFacing(deg: Float) {
        sensorTracker.setManualFacing(deg)
        scannerRepo.updateTelemetry(sensorTracker.telemetry.value)
        val lock = _targetLockState.value ?: return
        val latestSignal = scannerRepo.snapshot.value.signals.find { it.id == lock.target.id } ?: lock.target
        val updated = navEngine.processUpdate(
            latestSignal = latestSignal,
            telemetry = sensorTracker.telemetry.value
        )
        if (updated != null) {
            _targetLockState.value = updated
        }
    }

    fun selectCalibrationDistance(distanceMeters: Double) {
        if (_calibrationUiState.value.isSampling) return
        _calibrationUiState.value = _calibrationUiState.value.copy(
            selectedDistanceMeters = distanceMeters.coerceIn(0.3, 10.0),
            feedbackMessage = ""
        )
    }

    fun startReferenceCalibration() {
        val lockState = _targetLockState.value ?: return
        if (_calibrationUiState.value.isSampling) return

        val signalId = lockState.target.id
        val knownDistanceMeters = _calibrationUiState.value.selectedDistanceMeters
        val targetDurationSec = 5

        calibrationJob?.cancel()
        triggerManualScan()

        calibrationJob = viewModelScope.launch {
            val collectedRssi = mutableListOf<Int>()
            val baselineSignal = scannerRepo.snapshot.value.signals.find { it.id == signalId }
            var lastSeenMs = baselineSignal?.lastSeenMs ?: 0L
            var lastObsCount = baselineSignal?.observationCount ?: 0

            _calibrationUiState.value = _calibrationUiState.value.copy(
                isSampling = true,
                collectedSampleCount = 0,
                latestSampleRssi = null,
                elapsedSeconds = 0,
                targetDurationSeconds = targetDurationSec,
                feedbackMessage = "Hold steady at ${String.format("%.1f", knownDistanceMeters)} m — listening for live RF packets…"
            )

            val startMs = System.currentTimeMillis()
            val windowMs = targetDurationSec * 1000L

            while (isActive) {
                val now = System.currentTimeMillis()
                val elapsed = now - startMs
                val currentSig = scannerRepo.snapshot.value.signals.find { it.id == signalId }
                if (currentSig != null && (currentSig.lastSeenMs > lastSeenMs || currentSig.observationCount > lastObsCount)) {
                    lastSeenMs = currentSig.lastSeenMs
                    lastObsCount = currentSig.observationCount
                    collectedRssi += currentSig.rssiDbm
                }

                _calibrationUiState.value = _calibrationUiState.value.copy(
                    collectedSampleCount = collectedRssi.size,
                    latestSampleRssi = collectedRssi.lastOrNull(),
                    elapsedSeconds = ((elapsed / 1000L).toInt()).coerceIn(0, targetDurationSec)
                )

                if (elapsed >= windowMs) break
                delay(200L)
            }

            if (collectedRssi.isEmpty()) {
                _calibrationUiState.value = _calibrationUiState.value.copy(
                    isSampling = false,
                    elapsedSeconds = targetDurationSec,
                    feedbackMessage = "No live RF packets arrived during the 5s window (Android may throttle Wi-Fi scans). Wait briefly, tap Scan Now, and retry."
                )
                return@launch
            }

            val avgRssi = if (collectedRssi.size >= 5) {
                val sorted = collectedRssi.sorted()
                sorted.subList(1, sorted.size - 1).average()
            } else {
                collectedRssi.average()
            }

            val (_, n) = RssiNavigationEngine.pathLossParameters(
                type = lockState.target.type,
                frequencyMhz = lockState.target.frequencyMhz,
                advertisedTxPowerDbm = lockState.target.txPowerDbm,
                customTxPower1m = null
            )
            val tx1m = (avgRssi + 10.0 * n * log10(knownDistanceMeters)).coerceIn(-90.0, -10.0)

            val saved = calibrationStore.saveCalibration(
                bssidOrMac = lockState.target.bssidOrMac,
                txPower1m = tx1m,
                knownDistanceMeters = knownDistanceMeters,
                sampleCount = collectedRssi.size
            )
            val updatedLock = navEngine.applyReferenceCalibration(
                txPower1m = tx1m,
                knownDistanceMeters = knownDistanceMeters,
                sampleCount = collectedRssi.size,
                telemetry = sensorTracker.telemetry.value
            )
            if (updatedLock != null) {
                _targetLockState.value = updatedLock
            }
            _calibrationUiState.value = _calibrationUiState.value.copy(
                isSampling = false,
                elapsedSeconds = targetDurationSec,
                collectedSampleCount = collectedRssi.size,
                savedCalibration = saved,
                feedbackMessage = "Calibrated from ${collectedRssi.size} live sample(s) at ${String.format("%.1f", knownDistanceMeters)} m → Tx@1m = ${String.format("%.1f", tx1m)} dBm."
            )
        }
    }

    fun cancelReferenceCalibration() {
        calibrationJob?.cancel()
        calibrationJob = null
        _calibrationUiState.value = _calibrationUiState.value.copy(
            isSampling = false,
            feedbackMessage = "Calibration cancelled."
        )
    }

    fun clearSavedCalibration() {
        val lockState = _targetLockState.value ?: return
        calibrationJob?.cancel()
        calibrationJob = null
        calibrationStore.clearCalibration(lockState.target.bssidOrMac)
        val updated = navEngine.clearReferenceCalibration(sensorTracker.telemetry.value)
        if (updated != null) {
            _targetLockState.value = updated
        }
        _calibrationUiState.value = _calibrationUiState.value.copy(
            isSampling = false,
            savedCalibration = null,
            collectedSampleCount = 0,
            latestSampleRssi = null,
            feedbackMessage = "Cleared saved reference calibration; reverted to default path-loss baseline."
        )
    }

    private fun startTargetTrackingLoop(signalId: String) {
        targetTrackingJob?.cancel()
        targetTrackingJob = viewModelScope.launch {
            while (isActive) {
                delay(400L)
                val latestSignal = scannerRepo.snapshot.value.signals.find { it.id == signalId }
                    ?: _targetLockState.value?.target
                if (latestSignal != null) {
                    val updated = navEngine.processUpdate(
                        latestSignal = latestSignal,
                        telemetry = sensorTracker.telemetry.value
                    )
                    if (updated != null) {
                        _targetLockState.value = updated
                    }
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        calibrationJob?.cancel()
        sensorTracker.stop()
        scannerRepo.stopScanning()
    }
}
