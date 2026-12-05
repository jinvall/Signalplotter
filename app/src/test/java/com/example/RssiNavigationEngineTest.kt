package com.example

import com.example.engine.RssiNavigationEngine
import com.example.model.HEADING_CONFIDENCE_THRESHOLD
import com.example.model.HeadingLockStatus
import com.example.model.HeadingSourceMode
import com.example.model.HistoryCategory
import com.example.model.ScannedSignal
import com.example.model.SensorTelemetry
import com.example.model.SignalType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RssiNavigationEngineTest {

    private fun sampleSignal(rssi: Int = -68): ScannedSignal = ScannedSignal(
        id = "WIFI:AA:BB:CC:11:22:33",
        name = "StudioAP_5G",
        bssidOrMac = "AA:BB:CC:11:22:33",
        rssiDbm = rssi,
        smoothedRssiDbm = rssi.toDouble(),
        type = SignalType.WIFI,
        frequencyMhz = 5180,
        bandLabel = "5 GHz",
        detailLabel = "WPA3",
        lastSeenMs = 1000L,
        estimatedDistanceMeters = RssiNavigationEngine.estimateDistanceMeters(rssi.toDouble(), SignalType.WIFI, 5180),
        channelNumber = 36,
        channelWidthLabel = "80 MHz",
        wifiStandardLabel = "Wi-Fi 6 (802.11ax)",
        capabilitiesRaw = "[WPA3-SAE][ESS]",
        macAddressType = "Universal Hardware OUI"
    )

    @Test
    fun `initial locked angle stays constant when stationary or below confidence threshold`() {
        val engine = RssiNavigationEngine()
        val initialTelemetry = SensorTelemetry(
            azimuthDeg = 42f,
            hasCompassSensor = true,
            isCompassCalibrated = true,
            isMoving = false
        )

        val locked = engine.lockTarget(sampleSignal(-68), initialTelemetry, nowMs = 1000L)
        assertEquals(42f, locked.initialLockedBearingDeg, 0.01f)
        assertEquals(42f, locked.activeDisplayedBearingDeg, 0.01f)
        assertEquals(HeadingLockStatus.INITIAL_LOCKED, locked.headingLockStatus)
        assertEquals(1, locked.reasoningHistory.size)
        assertEquals(HistoryCategory.LOCK, locked.reasoningHistory.first().category)
        assertTrue(locked.currentReasoningSummary.contains("Holding initial bearing"))

        // Feed stationary RSSI fluctuations without sweeping or Y/N confirmation
        var state = locked
        for (i in 1..10) {
            state = engine.processUpdate(
                latestSignal = sampleSignal(if (i % 2 == 0) -63 else -72),
                telemetry = initialTelemetry.copy(azimuthDeg = 44f),
                nowMs = 1000L + i * 700L
            )!!
        }

        assertTrue(state.confidenceScore < HEADING_CONFIDENCE_THRESHOLD)
        assertEquals(42f, state.activeDisplayedBearingDeg, 0.01f)
        assertEquals(-72, state.minRssiDbm)
        assertEquals(-63, state.maxRssiDbm)
        assertTrue(state.sampleHistory.size >= 3)
    }

    @Test
    fun `bearing updates only once sensors directional RSSI and YN answers reach confidence threshold`() {
        val engine = RssiNavigationEngine()
        val baseTelemetry = SensorTelemetry(
            azimuthDeg = 30f,
            hasCompassSensor = true,
            hasMotionSensor = true,
            isCompassCalibrated = true,
            isMoving = true,
            stepCountSession = 0
        )

        var state = engine.lockTarget(sampleSignal(-74), baseTelemetry, nowMs = 1000L)
        assertEquals(30f, state.activeDisplayedBearingDeg, 0.01f)

        val sweepSamples = listOf(
            0f to -78,
            45f to -75,
            90f to -70,
            135f to -60,
            180f to -51,
            225f to -59,
            270f to -71,
            315f to -77
        )

        sweepSamples.forEachIndexed { idx, (deg, rssi) ->
            state = engine.processUpdate(
                latestSignal = sampleSignal(rssi),
                telemetry = baseTelemetry.copy(azimuthDeg = deg, stepCountSession = idx + 1),
                nowMs = 2000L + idx * 1000L
            )!!
        }

        state = engine.answerCalibrationQuestion(true, baseTelemetry.copy(azimuthDeg = 180f, stepCountSession = 8), nowMs = 12000L)!!
        state = engine.answerCalibrationQuestion(true, baseTelemetry.copy(azimuthDeg = 180f, stepCountSession = 9), nowMs = 14000L)!!
        if (state.headingLockStatus != HeadingLockStatus.HEADING_VERIFIED && state.activePrompt != null) {
            state = engine.answerCalibrationQuestion(true, baseTelemetry.copy(azimuthDeg = 180f, stepCountSession = 10), nowMs = 16000L)!!
        }

        assertTrue("Expected confidence >= $HEADING_CONFIDENCE_THRESHOLD, got ${state.confidenceScore}", state.confidenceScore >= HEADING_CONFIDENCE_THRESHOLD)
        assertEquals(HeadingLockStatus.HEADING_VERIFIED, state.headingLockStatus)
        assertNotEquals(30f, state.activeDisplayedBearingDeg)
        assertTrue("Verified bearing (${state.activeDisplayedBearingDeg}) should point near 180°", state.activeDisplayedBearingDeg in 140f..220f)
        assertTrue(state.reasoningHistory.any { it.category == HistoryCategory.YN_CALIBRATION })
        assertTrue(state.reasoningHistory.any { it.category == HistoryCategory.HEADING_DECISION })
        assertTrue(state.currentReasoningSummary.contains("Verified heading"))
    }

    @Test
    fun `signal intelligence profile captures wifi and ble intent accurately`() {
        val wifiIntel = RssiNavigationEngine.describeSignalIntel(sampleSignal(-60))
        assertTrue(wifiIntel.primaryClassification.contains("Wi-Fi 6"))
        assertTrue(wifiIntel.inferredIntent.contains("Infrastructure Wireless Access Point"))
        assertTrue(wifiIntel.technicalFacts.any { it.first == "BSSID / AP MAC" && it.second == "AA:BB:CC:11:22:33" })

        val bleBeacon = ScannedSignal(
            id = "BLE:D1:22:33:44:55:66",
            name = "Tile Tracker",
            bssidOrMac = "D1:22:33:44:55:66",
            rssiDbm = -72,
            smoothedRssiDbm = -72.0,
            type = SignalType.BLE,
            bandLabel = "BLE",
            detailLabel = "Advertisement",
            lastSeenMs = 1000L,
            estimatedDistanceMeters = 3.5,
            macAddressType = "Random Static Address",
            manufacturerLabel = "Tile / Life360 (0x02D5)",
            serviceLabels = listOf("Tile Tracker (0xFEED)"),
            isConnectable = false
        )
        val bleIntel = RssiNavigationEngine.describeSignalIntel(bleBeacon)
        assertTrue(bleIntel.inferredIntent.contains("Non-Connectable BLE Beacon"))
        assertTrue(bleIntel.technicalFacts.any { it.first == "Manufacturer / Vendor" && it.second.contains("Tile") })
        assertTrue(bleIntel.securityAndPrivacyNote.contains("Read-only broadcast"))
    }

    @Test
    fun `2D PDR L-turn trilateration solves target position and tightens accuracy`() {
        val engine = RssiNavigationEngine()
        // True target at (x=10m East, y=0m North)
        val startTelemetry = SensorTelemetry(
            azimuthDeg = 0f,
            hasCompassSensor = true,
            hasMotionSensor = true,
            isCompassCalibrated = true,
            isMoving = true,
            pdrX = 0.0,
            pdrY = 0.0
        )

        fun rssiAt(x: Double, y: Double): Int {
            val d = kotlin.math.hypot(10.0 - x, 0.0 - y)
            return (-48.0 - 25.0 * kotlin.math.log10(d.coerceAtLeast(1.0))).toInt()
        }

        var state = engine.lockTarget(sampleSignal(rssiAt(0.0, 0.0)), startTelemetry, nowMs = 1000L)

        // Walk an L-path: North 4m then East 4m (breaks mirror ambiguity)
        val path = listOf(
            Triple(0.0, 2.0, 0f),
            Triple(0.0, 4.0, 0f),
            Triple(2.0, 4.0, 90f),
            Triple(4.0, 4.0, 90f)
        )
        path.forEachIndexed { idx, (px, py, az) ->
            state = engine.processUpdate(
                latestSignal = sampleSignal(rssiAt(px, py)),
                telemetry = startTelemetry.copy(azimuthDeg = az, pdrX = px, pdrY = py, stepCountSession = (idx + 1) * 3),
                nowMs = 2000L + idx * 1000L
            )!!
        }

        assertTrue("Expected turn diversity from L-path", state.hasTurnDiversity)
        assertTrue("Expected baseline >= 4m, got ${state.spatialBaselineMeters}", state.spatialBaselineMeters >= 4.0)
        assertTrue("Expected 2D Trilateration label, got ${state.rangingMethodLabel}", state.rangingMethodLabel.contains("2D PDR Trilateration"))
        assertTrue("Expected candidate bearing near East/SE (60..145 deg), got ${state.candidateBearingDeg}", (state.candidateBearingDeg ?: -1f) in 60f..145f)
    }

    @Test
    fun `distance increases monotonically as RSSI weakens`() {
        val close = RssiNavigationEngine.estimateDistanceMeters(-46.0, SignalType.WIFI, 2437)
        val mid = RssiNavigationEngine.estimateDistanceMeters(-65.0, SignalType.WIFI, 2437)
        val far = RssiNavigationEngine.estimateDistanceMeters(-82.0, SignalType.WIFI, 2437)

        assertTrue(close < mid)
        assertTrue(mid < far)
    }

    @Test
    fun `reference RSSI calibration updates Tx1m distance calculation and resets cleanly`() {
        val engine = RssiNavigationEngine()
        val telemetry = SensorTelemetry(azimuthDeg = 10f, hasCompassSensor = true, isCompassCalibrated = true)
        val locked = engine.lockTarget(sampleSignal(-55), telemetry, nowMs = 1000L)
        val uncalibratedDist = locked.estimatedDistanceMeters

        // Simulate user calibrating at 1.0m where real RSSI measured -38 dBm -> Tx@1m = -38.0 dBm
        val calibrated = engine.applyReferenceCalibration(
            txPower1m = -38.0,
            knownDistanceMeters = 1.0,
            sampleCount = 6,
            telemetry = telemetry,
            nowMs = 3000L
        )!!
        assertEquals(-38.0, calibrated.customTxPower1m ?: 0.0, 0.01)
        assertTrue("Expected distance to increase from uncalibrated ($uncalibratedDist) when Tx@1m shifts stronger to -38", calibrated.estimatedDistanceMeters > uncalibratedDist)
        assertTrue(calibrated.reasoningHistory.any { it.category == HistoryCategory.REF_CALIBRATION })
        val intel = RssiNavigationEngine.describeSignalIntel(calibrated.target, calibrated)
        assertTrue(intel.pathLossModelDescription.contains("User-calibrated"))

        val cleared = engine.clearReferenceCalibration(telemetry, nowMs = 5000L)!!
        assertEquals(null, cleared.customTxPower1m)
        assertTrue(cleared.estimatedDistanceMeters < calibrated.estimatedDistanceMeters)
    }

    @Test
    fun `no-compass gyro relative and manual facing modes populate directional sectors`() {
        // 1. Gyro-relative device (no magnetometer)
        val gyroEngine = RssiNavigationEngine()
        val gyroBase = SensorTelemetry(
            azimuthDeg = 0f,
            hasCompassSensor = false,
            hasRelativeGyroSensor = true,
            hasMotionSensor = true,
            headingSourceMode = HeadingSourceMode.GYRO_RELATIVE,
            isMoving = true
        )
        var gyroState = gyroEngine.lockTarget(sampleSignal(-74), gyroBase, nowMs = 1000L)
        listOf(0f to -76, 90f to -64, 180f to -54, 180f to -52, 270f to -72).forEachIndexed { idx, (deg, rssi) ->
            gyroState = gyroEngine.processUpdate(
                latestSignal = sampleSignal(rssi),
                telemetry = gyroBase.copy(azimuthDeg = deg),
                nowMs = 2000L + idx * 1000L
            )!!
        }
        assertTrue("Gyro relative mode should cover 4 sectors, got ${gyroState.coveredSectorCount}", gyroState.coveredSectorCount >= 4)
        assertTrue("Candidate bearing should point near 180° (BACK), got ${gyroState.candidateBearingDeg}", (gyroState.candidateBearingDeg ?: -1f) in 135f..225f)

        // 2. Manual-relative device (neither compass nor gyro)
        val manualEngine = RssiNavigationEngine()
        val manualBase = SensorTelemetry(
            azimuthDeg = 0f,
            hasCompassSensor = false,
            hasRelativeGyroSensor = false,
            headingSourceMode = HeadingSourceMode.MANUAL_RELATIVE,
            manualFacingDeg = 0f,
            isMoving = true
        )
        var manualState = manualEngine.lockTarget(sampleSignal(-75), manualBase, nowMs = 1000L)
        listOf(0f to -75, 90f to -52, 90f to -51, 180f to -74, 270f to -78).forEachIndexed { idx, (deg, rssi) ->
            manualState = manualEngine.processUpdate(
                latestSignal = sampleSignal(rssi),
                telemetry = manualBase.copy(manualFacingDeg = deg),
                nowMs = 2000L + idx * 1000L
            )!!
        }
        assertTrue("Manual relative mode should cover 4 sectors, got ${manualState.coveredSectorCount}", manualState.coveredSectorCount >= 4)
        assertTrue("Candidate bearing should point near 90° (RIGHT), got ${manualState.candidateBearingDeg}", (manualState.candidateBearingDeg ?: -1f) in 55f..125f)
    }
}
