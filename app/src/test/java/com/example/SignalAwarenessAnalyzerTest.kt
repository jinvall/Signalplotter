package com.example

import com.example.engine.SignalAwarenessTracker
import com.example.model.HeadingSourceMode
import com.example.model.ScannedSignal
import com.example.model.SensorTelemetry
import com.example.model.SignalMobilityStatus
import com.example.model.SignalType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SignalAwarenessAnalyzerTest {

    private fun makeWifiSignal(
        id: String = "WIFI:AA:BB:CC:11:22:33",
        mac: String = "AA:BB:CC:11:22:33",
        rssi: Int = -58,
        firstSeenMs: Long = 0L,
        lastSeenMs: Long = 0L
    ) = ScannedSignal(
        id = id,
        name = "StudioRouter_5G",
        bssidOrMac = mac,
        rssiDbm = rssi,
        smoothedRssiDbm = rssi.toDouble(),
        type = SignalType.WIFI,
        frequencyMhz = 5180,
        bandLabel = "5 GHz",
        detailLabel = "WPA2",
        lastSeenMs = lastSeenMs,
        estimatedDistanceMeters = 4.0,
        firstSeenMs = firstSeenMs,
        macAddressType = "Universal Hardware OUI"
    )

    private fun makeTelemetry(
        azimuthDeg: Float = 0f,
        isMoving: Boolean = false
    ) = SensorTelemetry(
        azimuthDeg = azimuthDeg,
        hasCompassSensor = true,
        hasMotionSensor = true,
        headingSourceMode = HeadingSourceMode.MAGNETIC_COMPASS,
        isMoving = isMoving
    )

    @Test
    fun `steady wifi router remains STATIC even when user walks around`() {
        val t0 = 1_000_000L
        val tracker = SignalAwarenessTracker("WIFI:AA:BB:CC:11:22:33", t0)

        // Two stationary baseline hits + two hits while walking
        tracker.recordHit(-58, -58.0, makeTelemetry(0f, isMoving = false), t0 + 1_000L)
        tracker.recordHit(-59, -58.4, makeTelemetry(20f, isMoving = false), t0 + 5_000L)
        tracker.recordHit(-54, -56.6, makeTelemetry(45f, isMoving = true), t0 + 10_000L)
        tracker.recordHit(-63, -59.2, makeTelemetry(90f, isMoving = true), t0 + 15_000L)

        val sig = makeWifiSignal(firstSeenMs = t0, lastSeenMs = t0 + 15_000L)
        val eval = tracker.evaluate(sig, t0 + 16_000L)

        assertEquals(SignalMobilityStatus.STATIC, eval.mobilityStatus)
        assertTrue(eval.isCurrentlyPresent)
        assertTrue(eval.mobilityConfidence >= 68)
    }

    @Test
    fun `high stationary RSSI drift classifies emitter as TRANSIENT`() {
        val t0 = 2_000_000L
        val tracker = SignalAwarenessTracker("BLE:11:22:33:44:55:66", t0)

        val movingBeacon = makeWifiSignal(
            id = "BLE:11:22:33:44:55:66",
            mac = "11:22:33:44:55:66",
            firstSeenMs = t0,
            lastSeenMs = t0 + 12_000L
        ).copy(type = SignalType.BLE, bandLabel = "BLE")

        // Phone is completely stationary, yet emitter signal approaches sharply (-84 -> -54 dBm)
        tracker.recordHit(-84, -84.0, makeTelemetry(0f, isMoving = false), t0 + 1_000L)
        tracker.recordHit(-76, -80.8, makeTelemetry(0f, isMoving = false), t0 + 4_000L)
        tracker.recordHit(-65, -74.5, makeTelemetry(0f, isMoving = false), t0 + 8_000L)
        tracker.recordHit(-54, -66.3, makeTelemetry(0f, isMoving = false), t0 + 12_000L)

        val eval = tracker.evaluate(movingBeacon, t0 + 13_000L)
        assertEquals(SignalMobilityStatus.TRANSIENT, eval.mobilityStatus)
        assertTrue(eval.rssiStdDevDb >= 4.2)
    }

    @Test
    fun `established static emitter stays STATIC if user walks out of range`() {
        val t0 = 3_000_000L
        val tracker = SignalAwarenessTracker("WIFI:AA:BB:CC:11:22:33", t0)

        tracker.recordHit(-58, -58.0, makeTelemetry(0f, isMoving = false), t0 + 1_000L)
        tracker.recordHit(-58, -58.0, makeTelemetry(0f, isMoving = false), t0 + 8_000L)
        tracker.recordHit(-59, -58.4, makeTelemetry(0f, isMoving = false), t0 + 15_000L)

        val sigWhilePresent = makeWifiSignal(firstSeenMs = t0, lastSeenMs = t0 + 15_000L)
        val initialEval = tracker.evaluate(sigWhilePresent, t0 + 16_000L)
        assertEquals(SignalMobilityStatus.STATIC, initialEval.mobilityStatus)

        // User walks away and signal goes silent past absence threshold
        tracker.recordSweepTick(wasSeenRecently = false, userCurrentlyMoving = true)
        val evalAfterWalkAway = tracker.evaluate(sigWhilePresent, t0 + 55_000L)
        assertEquals(SignalMobilityStatus.STATIC, evalAfterWalkAway.mobilityStatus)
        assertFalse(evalAfterWalkAway.isCurrentlyPresent)
    }

    @Test
    fun `sector RSSI sweep resolves directional bearing accurately`() {
        val t0 = 4_000_000L
        val tracker = SignalAwarenessTracker("WIFI:AA:BB:CC:11:22:33", t0)

        // Peak RSSI at 90 degrees (East) while user rotates stationary
        tracker.recordHit(-72, -72.0, makeTelemetry(0f, isMoving = false), t0 + 1_000L)
        tracker.recordHit(-54, -54.0, makeTelemetry(90f, isMoving = false), t0 + 3_000L)
        tracker.recordHit(-74, -74.0, makeTelemetry(180f, isMoving = false), t0 + 5_000L)
        tracker.recordHit(-78, -78.0, makeTelemetry(270f, isMoving = false), t0 + 7_000L)

        val sig = makeWifiSignal(firstSeenMs = t0, lastSeenMs = t0 + 7_000L)
        val eval = tracker.evaluate(sig, t0 + 8_000L)

        assertTrue(eval.bearingResolved)
        assertNotNull(eval.estimatedBearingDeg)
        val bearing = eval.estimatedBearingDeg!!
        assertTrue("Expected bearing near 90° but got $bearing°", abs(bearing - 90f) < 25f)
    }

    @Test
    fun `deterministic range slot is stable per MAC`() {
        val a1 = SignalAwarenessTracker.deterministicRangeSlotDeg("AA:BB:CC:11:22:33")
        val a2 = SignalAwarenessTracker.deterministicRangeSlotDeg("AA:BB:CC:11:22:33")
        assertEquals(a1, a2, 0.001f)
        assertTrue(a1 in 0f..359f)
    }
}
