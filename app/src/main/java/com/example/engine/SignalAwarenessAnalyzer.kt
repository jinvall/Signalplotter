package com.example.engine

import com.example.model.HeadingSourceMode
import com.example.model.ScannedSignal
import com.example.model.SensorTelemetry
import com.example.model.SignalMobilityStatus
import com.example.model.SignalType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class SignalAwarenessEvaluation(
    val mobilityStatus: SignalMobilityStatus,
    val mobilityConfidence: Int,
    val mobilityReason: String,
    val rssiStdDevDb: Double,
    val dutyCyclePercent: Int,
    val isCurrentlyPresent: Boolean,
    val estimatedBearingDeg: Float?,
    val bearingResolved: Boolean,
    val bearingSectorCount: Int
)

private data class ObservationSample(
    val timestampMs: Long,
    val rssiDbm: Int,
    val userWasMoving: Boolean
)

class SignalAwarenessTracker(
    val signalId: String,
    firstSeenMs: Long
) {
    private val samples = mutableListOf<ObservationSample>()
    private val sectorRssiSum = DoubleArray(SECTOR_COUNT)
    private val sectorCounts = IntArray(SECTOR_COUNT)

    private var lastSampledRssi: Double? = null
    private var motionSin: Double = 0.0
    private var motionCos: Double = 0.0
    private var motionVotes: Int = 0

    private var sweepTicksPresent: Int = 0
    private var sweepTicksMissed: Int = 0
    private var lastHitMs: Long = firstSeenMs
    private val firstTimestampMs: Long = firstSeenMs
    private var hadEstablishedStatic: Boolean = false
    private var userMovedSinceLastHit: Boolean = false

    fun recordHit(
        rssiDbm: Int,
        smoothedRssiDbm: Double,
        telemetry: SensorTelemetry,
        nowMs: Long
    ) {
        lastHitMs = nowMs
        userMovedSinceLastHit = false
        sweepTicksPresent++

        samples += ObservationSample(
            timestampMs = nowMs,
            rssiDbm = rssiDbm,
            userWasMoving = telemetry.isMoving
        )
        if (samples.size > MAX_SAMPLES) {
            samples.removeAt(0)
        }

        val activeAzimuth = when (telemetry.headingSourceMode) {
            HeadingSourceMode.MANUAL_RELATIVE -> telemetry.manualFacingDeg
            HeadingSourceMode.MAGNETIC_COMPASS,
            HeadingSourceMode.GYRO_RELATIVE -> telemetry.azimuthDeg
        }
        recordSectorSample(activeAzimuth, smoothedRssiDbm)

        val prevRssi = lastSampledRssi
        if (telemetry.isMoving && prevRssi != null) {
            val delta = smoothedRssiDbm - prevRssi
            if (abs(delta) >= 2.0) {
                val inferredBearing = if (delta > 0) {
                    activeAzimuth
                } else {
                    RssiNavigationEngine.normalizeDegrees(activeAzimuth + 180f)
                }
                val rad = inferredBearing * PI / 180.0
                val weight = (abs(delta) / 3.0).coerceIn(0.4, 2.0)
                motionSin += sin(rad) * weight
                motionCos += cos(rad) * weight
                motionVotes++
                lastSampledRssi = smoothedRssiDbm
            }
        } else if (prevRssi == null || (!telemetry.isMoving && abs(smoothedRssiDbm - prevRssi) >= 4.0)) {
            lastSampledRssi = smoothedRssiDbm
        }
    }

    fun recordSweepTick(wasSeenRecently: Boolean, userCurrentlyMoving: Boolean = false) {
        if (!wasSeenRecently) {
            sweepTicksMissed++
            if (userCurrentlyMoving) {
                userMovedSinceLastHit = true
            }
        }
    }

    fun evaluate(signal: ScannedSignal, nowMs: Long): SignalAwarenessEvaluation {
        val silenceGapMs = (nowMs - signal.lastSeenMs).coerceAtLeast(0L)
        val ageMs = (nowMs - firstTimestampMs).coerceAtLeast(0L)

        // Presence timeout threshold differs by protocol (BLE advertises every <1-2s; Android throttles Wi-Fi ~15-30s)
        val absentThresholdMs = if (signal.type == SignalType.WIFI) 32_000L else 12_000L
        val isPresent = silenceGapMs <= absentThresholdMs

        val totalTicks = (sweepTicksPresent + sweepTicksMissed).coerceAtLeast(1)
        val dutyCycle = ((sweepTicksPresent.toDouble() / totalTicks) * 100.0).roundToInt().coerceIn(0, 100)

        // Stationary samples isolate *transmitter* motion from *user* walking around an AP
        val stationarySamples = samples.filter { !it.userWasMoving }
        val analysisSamples = if (stationarySamples.size >= 3) stationarySamples else samples

        val stdDevDb = computeStdDev(analysisSamples.map { it.rssiDbm.toDouble() })
        val stationarySpanDb = if (stationarySamples.size >= 3) {
            (stationarySamples.maxOf { it.rssiDbm } - stationarySamples.minOf { it.rssiDbm }).toDouble()
        } else {
            0.0
        }
        val overallSpanDb = if (samples.size >= 2) {
            (samples.maxOf { it.rssiDbm } - samples.minOf { it.rssiDbm }).toDouble()
        } else {
            0.0
        }
        val stationaryTrendDb = if (stationarySamples.size >= 4) {
            val headAvg = stationarySamples.take(stationarySamples.size / 2).map { it.rssiDbm }.average()
            val tailAvg = stationarySamples.takeLast(stationarySamples.size / 2).map { it.rssiDbm }.average()
            tailAvg - headAvg
        } else {
            0.0
        }

        val isEphemeralMac = signal.macAddressType.contains("Resolvable Private", ignoreCase = true) ||
            signal.macAddressType.contains("Non-Resolvable Private", ignoreCase = true) ||
            (signal.macAddressType.contains("Locally Administered", ignoreCase = true) &&
                (signal.name.contains("iPhone", ignoreCase = true) ||
                    signal.name.contains("Pixel", ignoreCase = true) ||
                    signal.name.contains("Galaxy", ignoreCase = true) ||
                    signal.name.contains("Hotspot", ignoreCase = true)))

        val (coveredSectors, sectorSpread, sectorBearing) = computeSectorStats()
        val combinedBearing = combineBearing(sectorBearing, motionSin, motionCos, motionVotes)
        val bearingResolved = combinedBearing != null && (sectorSpread >= 2.5 || motionVotes >= 1)

        // Classification Decision (strictly grounded in live observations)
        val (status, confidence, reason) = classifyMobility(
            signal = signal,
            ageMs = ageMs,
            silenceGapMs = silenceGapMs,
            isPresent = isPresent,
            sampleCount = samples.size,
            stationaryCount = stationarySamples.size,
            stdDevDb = stdDevDb,
            stationarySpanDb = stationarySpanDb,
            overallSpanDb = overallSpanDb,
            stationaryTrendDb = stationaryTrendDb,
            dutyCycle = dutyCycle,
            isEphemeralMac = isEphemeralMac
        )

        return SignalAwarenessEvaluation(
            mobilityStatus = status,
            mobilityConfidence = confidence,
            mobilityReason = reason,
            rssiStdDevDb = stdDevDb,
            dutyCyclePercent = dutyCycle,
            isCurrentlyPresent = isPresent,
            estimatedBearingDeg = combinedBearing,
            bearingResolved = bearingResolved,
            bearingSectorCount = coveredSectors
        )
    }

    private fun classifyMobility(
        signal: ScannedSignal,
        ageMs: Long,
        silenceGapMs: Long,
        isPresent: Boolean,
        sampleCount: Int,
        stationaryCount: Int,
        stdDevDb: Double,
        stationarySpanDb: Double,
        overallSpanDb: Double,
        stationaryTrendDb: Double,
        dutyCycle: Int,
        isEphemeralMac: Boolean
    ): Triple<SignalMobilityStatus, Int, String> {
        // 1. Disappeared after being seen: differentiate transient drive-by vs user walking away from established Static AP
        if (!isPresent && ageMs >= 10_000L) {
            val agoSec = (silenceGapMs / 1000L).coerceAtLeast(1L)
            if (hadEstablishedStatic && !isEphemeralMac && userMovedSinceLastHit) {
                return Triple(
                    SignalMobilityStatus.STATIC,
                    78,
                    "Saved static emitter (out of range ${agoSec}s after walking away)"
                )
            }
            return Triple(
                SignalMobilityStatus.TRANSIENT,
                84,
                "Signal dropped out (${agoSec}s silent after $sampleCount hit(s))"
            )
        }

        // 2. Strong Transient Evidence: High stationary RSSI variance / monotone approach-departure drift
        if (stationaryCount >= 3 && (stdDevDb >= 4.2 || stationarySpanDb >= 10.0 || abs(stationaryTrendDb) >= 6.0)) {
            val trendStr = if (abs(stationaryTrendDb) >= 6.0) {
                " • ${if (stationaryTrendDb > 0) "+" else ""}${String.format("%.1f", stationaryTrendDb)} dB drift"
            } else {
                ""
            }
            return Triple(
                SignalMobilityStatus.TRANSIENT,
                (70 + (stdDevDb * 4).roundToInt()).coerceIn(72, 95),
                "Unsteady stationary RSSI (σ ${String.format("%.1f", stdDevDb)} dB$trendStr)"
            )
        }

        // 3. Transient Evidence: Rotating/Ephemeral mobile MAC combined with signal shift or intermittency
        if (isEphemeralMac && (overallSpanDb >= 5.0 || dutyCycle < 55 || signal.blePayloadHint?.contains("Nearby") == true || signal.blePayloadHint?.contains("AirPods") == true)) {
            return Triple(
                SignalMobilityStatus.TRANSIENT,
                78,
                "Mobile/rotating MAC profile (${String.format("%.0f", overallSpanDb)} dB shift)"
            )
        }

        // 4. Transient Evidence: Low presence duty cycle over sustained window
        if (ageMs >= 20_000L && dutyCycle < 40) {
            return Triple(
                SignalMobilityStatus.TRANSIENT,
                74,
                "Intermittent presence (${dutyCycle}% duty cycle over ${ageMs / 1000L}s)"
            )
        }

        // 5. Need minimum observation horizon before calling STATIC (avoid premature certainty)
        val minSamplesForStatic = if (signal.type == SignalType.WIFI) 2 else 3
        val minAgeMsForStatic = if (signal.type == SignalType.WIFI) 12_000L else 10_000L
        if (sampleCount < minSamplesForStatic || ageMs < minAgeMsForStatic) {
            val remSec = ((minAgeMsForStatic - ageMs) / 1000L).coerceAtLeast(1L)
            return Triple(
                SignalMobilityStatus.OBSERVING,
                (20 + sampleCount * 12).coerceAtMost(55),
                "Observing baseline ($sampleCount sample(s), ~${remSec}s to classify)"
            )
        }

        // 6. Strong Static Evidence: Persistent presence with low stationary RSSI variance
        val isInfraWifi = signal.type == SignalType.WIFI && !isEphemeralMac
        val steadyStationary = (stationaryCount >= 2 && stdDevDb <= 3.3) || (overallSpanDb <= 6.0)
        if (isPresent && (steadyStationary || (isInfraWifi && dutyCycle >= 60 && stdDevDb <= 4.0))) {
            hadEstablishedStatic = true
            val conf = (68 + (sampleCount * 3).coerceAtMost(20) + if (isInfraWifi) 6 else 0).coerceIn(70, 96)
            val sigmaLabel = "σ ${String.format("%.1f", stdDevDb)} dB"
            val tagLabel = if (isInfraWifi) "Persistent AP ($sigmaLabel)" else "Steady emitter ($sigmaLabel)"
            return Triple(SignalMobilityStatus.STATIC, conf, tagLabel)
        }

        // 7. Borderline mobile/jittery behavior after full observation window
        if (stdDevDb > 3.5 || isEphemeralMac) {
            return Triple(
                SignalMobilityStatus.TRANSIENT,
                66,
                "Variable RF signature (σ ${String.format("%.1f", stdDevDb)} dB)"
            )
        }

        return Triple(
            SignalMobilityStatus.STATIC,
            68,
            "Persistent across ${ageMs / 1000L}s ($sampleCount hits)"
        )
    }

    private fun recordSectorSample(azimuthDeg: Float, rssiDbm: Double) {
        val sectorSize = 360f / SECTOR_COUNT
        val idx = ((RssiNavigationEngine.normalizeDegrees(azimuthDeg) / sectorSize).toInt())
            .coerceIn(0, SECTOR_COUNT - 1)
        if (sectorCounts[idx] == 0) {
            sectorRssiSum[idx] = rssiDbm
            sectorCounts[idx] = 1
        } else {
            val prevAvg = sectorRssiSum[idx] / sectorCounts[idx]
            val updated = 0.4 * rssiDbm + 0.6 * prevAvg
            sectorCounts[idx] = (sectorCounts[idx] + 1).coerceAtMost(20)
            sectorRssiSum[idx] = updated * sectorCounts[idx]
        }
    }

    private fun computeSectorStats(): Triple<Int, Double, Float?> {
        var covered = 0
        var maxRssi = Double.NEGATIVE_INFINITY
        var minRssi = Double.POSITIVE_INFINITY
        val averages = DoubleArray(SECTOR_COUNT) { Double.NaN }

        for (i in 0 until SECTOR_COUNT) {
            if (sectorCounts[i] > 0) {
                val avg = sectorRssiSum[i] / sectorCounts[i]
                averages[i] = avg
                covered++
                if (avg > maxRssi) maxRssi = avg
                if (avg < minRssi) minRssi = avg
            }
        }

        if (covered < 2) return Triple(covered, 0.0, null)
        val spread = (maxRssi - minRssi).coerceAtLeast(0.0)
        if (spread < 2.5) return Triple(covered, spread, null)

        var sinSum = 0.0
        var cosSum = 0.0
        val sectorSize = 360.0 / SECTOR_COUNT
        for (i in 0 until SECTOR_COUNT) {
            val avg = averages[i]
            if (!avg.isNaN()) {
                val weight = exp((avg - maxRssi) / 3.0)
                val centerDeg = i * sectorSize + sectorSize / 2.0
                val rad = centerDeg * PI / 180.0
                sinSum += sin(rad) * weight
                cosSum += cos(rad) * weight
            }
        }
        val angleDeg = RssiNavigationEngine.normalizeDegrees(Math.toDegrees(atan2(sinSum, cosSum)).toFloat())
        return Triple(covered, spread, angleDeg)
    }

    private fun combineBearing(
        sectorBearing: Float?,
        mSin: Double,
        mCos: Double,
        mCount: Int
    ): Float? {
        if (sectorBearing == null && mCount == 0) return null
        var s = if (mCount > 0) mSin else 0.0
        var c = if (mCount > 0) mCos else 0.0
        if (sectorBearing != null) {
            val rad = sectorBearing * PI / 180.0
            s += sin(rad) * 1.6
            c += cos(rad) * 1.6
        }
        return RssiNavigationEngine.normalizeDegrees(Math.toDegrees(atan2(s, c)).toFloat())
    }

    private fun computeStdDev(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        return sqrt(variance)
    }

    companion object {
        private const val SECTOR_COUNT = 12
        private const val MAX_SAMPLES = 40

        fun deterministicRangeSlotDeg(bssidOrMac: String): Float {
            // Stable angle slot purely for non-overlapping display of range-only signals (never claimed as bearing)
            var hash = 0
            for (ch in bssidOrMac) {
                hash = (hash * 31 + ch.code) and 0x7FFFFFFF
            }
            return (hash % 360).toFloat()
        }
    }
}
