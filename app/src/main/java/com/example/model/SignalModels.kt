package com.example.model

enum class SignalType {
    WIFI,
    BLE,
    CLASSIC_BT
}

enum class SignalFilter {
    ALL,
    STATIC,
    TRANSIENT,
    WIFI,
    BLUETOOTH
}

enum class HeadingSourceMode {
    MAGNETIC_COMPASS,
    GYRO_RELATIVE,
    MANUAL_RELATIVE
}

enum class SignalMobilityStatus {
    OBSERVING,
    STATIC,
    TRANSIENT
}

data class ScannedSignal(
    val id: String,
    val name: String,
    val bssidOrMac: String,
    val rssiDbm: Int,
    val smoothedRssiDbm: Double,
    val type: SignalType,
    val frequencyMhz: Int? = null,
    val bandLabel: String,
    val detailLabel: String,
    val lastSeenMs: Long,
    val estimatedDistanceMeters: Double,
    val firstSeenMs: Long = lastSeenMs,
    val observationCount: Int = 1,
    val channelNumber: Int? = null,
    val channelWidthLabel: String? = null,
    val wifiStandardLabel: String? = null,
    val capabilitiesRaw: String? = null,
    val macAddressType: String = "Hardware OUI",
    val ouiVendor: String? = null,
    val manufacturerLabel: String? = null,
    val blePayloadHint: String? = null,
    val serviceLabels: List<String> = emptyList(),
    val txPowerDbm: Int? = null,
    val deviceClassLabel: String? = null,
    val isConnectable: Boolean? = null,
    val isRttCapable: Boolean = false,
    val rttDistanceMeters: Double? = null,
    val rttStdDevMeters: Double? = null,
    val decodedAsciiStrings: List<String> = emptyList(),
    val decodedBase64Payloads: List<String> = emptyList(),
    val rawBlobBase64: String? = null,
    val decodedManufacturerHint: String? = null,
    val decodedApOrDeviceNameHint: String? = null,
    val mobilityStatus: SignalMobilityStatus = SignalMobilityStatus.OBSERVING,
    val mobilityConfidence: Int = 20,
    val mobilityReason: String = "Gathering initial baseline samples",
    val rssiStdDevDb: Double = 0.0,
    val dutyCyclePercent: Int = 100,
    val isCurrentlyPresent: Boolean = true,
    val estimatedBearingDeg: Float? = null,
    val bearingResolved: Boolean = false,
    val bearingSectorCount: Int = 1,
    val isSavedFromPriorSession: Boolean = false
) {
    val isWifi: Boolean get() = type == SignalType.WIFI
}

data class RadioScanSnapshot(
    val signals: List<ScannedSignal> = emptyList(),
    val isWifiEnabled: Boolean = false,
    val isBluetoothSupported: Boolean = false,
    val isBluetoothEnabled: Boolean = false,
    val isWifiRttSupported: Boolean = false,
    val lastWifiScanMs: Long = 0L,
    val lastBtPacketMs: Long = 0L,
    val isScanning: Boolean = false,
    val statusMessage: String = "",
    val staticCount: Int = 0,
    val transientCount: Int = 0,
    val observingCount: Int = 0,
    val savedStaticCount: Int = 0
)

data class SensorTelemetry(
    val azimuthDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val isCompassCalibrated: Boolean = false,
    val hasCompassSensor: Boolean = false,
    val hasRelativeGyroSensor: Boolean = false,
    val hasMotionSensor: Boolean = false,
    val headingSourceMode: HeadingSourceMode = when {
        hasCompassSensor -> HeadingSourceMode.MAGNETIC_COMPASS
        hasRelativeGyroSensor -> HeadingSourceMode.GYRO_RELATIVE
        else -> HeadingSourceMode.MANUAL_RELATIVE
    },
    val manualFacingDeg: Float = 0f,
    val isMoving: Boolean = false,
    val stepCountSession: Int = 0,
    val angularVelocityRadSec: Float = 0f,
    val pdrX: Double = 0.0,
    val pdrY: Double = 0.0
)

enum class CalibrationQuestionType {
    SWEEP_360_CONFIRM,
    MOVEMENT_CONFIRM,
    CLEAR_PATH_CONFIRM,
    BODY_SHADOW_CONFIRM,
    LOCK_NEW_HEADING_CONFIRM
}

data class CalibrationPrompt(
    val id: String,
    val type: CalibrationQuestionType,
    val questionText: String,
    val detailHint: String,
    val proposedBearingDeg: Float? = null,
    val rssiDeltaDb: Double = 0.0
)

enum class HeadingLockStatus {
    INITIAL_LOCKED,
    CALIBRATING,
    HEADING_VERIFIED
}

data class SignalSamplePoint(
    val timestampMs: Long,
    val rawRssiDbm: Int,
    val smoothedRssiDbm: Double,
    val distanceMeters: Double,
    val azimuthDeg: Float,
    val isMoving: Boolean
)

enum class HistoryCategory {
    LOCK,
    RSSI_SHIFT,
    SENSOR_EVIDENCE,
    YN_CALIBRATION,
    HEADING_DECISION,
    REF_CALIBRATION
}

data class TrackingHistoryEntry(
    val id: String,
    val timestampMs: Long,
    val category: HistoryCategory,
    val title: String,
    val reasoning: String,
    val confidenceAtEvent: Int
)

data class SignalIntelligenceProfile(
    val primaryClassification: String,
    val hardwareIdentity: String,
    val inferredIntent: String,
    val securityAndPrivacyNote: String,
    val locationAccuracySummary: String,
    val technicalFacts: List<Pair<String, String>>,
    val pathLossModelDescription: String
)

data class SavedCalibrationInfo(
    val bssidOrMac: String,
    val calibratedTxPower1m: Double,
    val knownDistanceMeters: Double,
    val sampleCount: Int,
    val calibratedAtMs: Long
)

data class RssiCalibrationUiState(
    val isSampling: Boolean = false,
    val selectedDistanceMeters: Double = 1.0,
    val collectedSampleCount: Int = 0,
    val latestSampleRssi: Int? = null,
    val elapsedSeconds: Int = 0,
    val targetDurationSeconds: Int = 5,
    val feedbackMessage: String = "",
    val savedCalibration: SavedCalibrationInfo? = null
)

data class TargetLockState(
    val target: ScannedSignal,
    val initialLockedBearingDeg: Float,
    val activeDisplayedBearingDeg: Float,
    val candidateBearingDeg: Float? = null,
    val confidenceScore: Int = 12,
    val sensorConfidencePart: Int = 4,
    val rssiGradientConfidencePart: Int = 0,
    val userYnConfidencePart: Int = 0,
    val headingLockStatus: HeadingLockStatus = HeadingLockStatus.INITIAL_LOCKED,
    val baselineRssiDbm: Double = target.smoothedRssiDbm,
    val rssiDeltaFromBaseline: Double = 0.0,
    val estimatedDistanceMeters: Double = target.estimatedDistanceMeters,
    val distanceHistoryMeters: List<Double> = listOf(target.estimatedDistanceMeters),
    val sectorSpreadDb: Double = 0.0,
    val coveredSectorCount: Int = 1,
    val activePrompt: CalibrationPrompt? = null,
    val answeredPromptCount: Int = 0,
    val lastCalibrationNote: String = "Initial bearing locked constant. Walk or sweep 360° and answer calibration checks to verify true heading.",
    val lockTimestampMs: Long = System.currentTimeMillis(),
    val minRssiDbm: Int = target.rssiDbm,
    val maxRssiDbm: Int = target.rssiDbm,
    val avgRssiDbm: Double = target.rssiDbm.toDouble(),
    val minDistanceMeters: Double = target.estimatedDistanceMeters,
    val maxDistanceMeters: Double = target.estimatedDistanceMeters,
    val sampleCount: Int = 1,
    val sampleHistory: List<SignalSamplePoint> = emptyList(),
    val reasoningHistory: List<TrackingHistoryEntry> = emptyList(),
    val currentReasoningSummary: String = "",
    val userTrailPoints: List<Pair<Double, Double>> = listOf(0.0 to 0.0),
    val currentUserRelXY: Pair<Double, Double> = 0.0 to 0.0,
    val trilateratedTargetXY: Pair<Double, Double>? = null,
    val spatialBaselineMeters: Double = 0.0,
    val hasTurnDiversity: Boolean = false,
    val anchorCount: Int = 1,
    val estimatedAccuracyRadiusMeters: Double = target.estimatedDistanceMeters * 0.65,
    val rangingMethodLabel: String = "Kalman RSSI (Range-Only)",
    val customTxPower1m: Double? = null
)

const val HEADING_CONFIDENCE_THRESHOLD = 70
