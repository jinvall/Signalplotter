package com.example.engine

import com.example.model.CalibrationPrompt
import com.example.model.CalibrationQuestionType
import com.example.model.HEADING_CONFIDENCE_THRESHOLD
import com.example.model.HeadingLockStatus
import com.example.model.HeadingSourceMode
import com.example.model.HistoryCategory
import com.example.model.ScannedSignal
import com.example.model.SensorTelemetry
import com.example.model.SignalIntelligenceProfile
import com.example.model.SignalSamplePoint
import com.example.model.SignalType
import com.example.model.TargetLockState
import com.example.model.TrackingHistoryEntry
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private data class SpatialAnchor(
    val x: Double,
    val y: Double,
    val rangeMeters: Double,
    val weight: Double
)

private data class TrilaterationResult(
    val targetX: Double,
    val targetY: Double,
    val rmsErrorMeters: Double
)

class RssiNavigationEngine {

    private val sectorRssiSum = DoubleArray(SECTOR_COUNT)
    private val sectorCounts = IntArray(SECTOR_COUNT)

    private var lockedState: TargetLockState? = null
    private var lockStartSteps: Int = 0
    private var originPdrX: Double = 0.0
    private var originPdrY: Double = 0.0

    // 1D Kalman Filter state for RSSI
    private var kalmanRssi: Double = -70.0
    private var kalmanVariance: Double = 4.0

    private var lastSampledRssi: Double = -70.0
    private var observedMotionSamples: Int = 0
    private var motionVectorSin: Double = 0.0
    private var motionVectorCos: Double = 0.0
    private var motionVoteCount: Int = 0

    private val spatialAnchors = mutableListOf<SpatialAnchor>()
    private val trailPoints = mutableListOf<Pair<Double, Double>>()

    private var userYnScore: Int = 0
    private var obstructionPenaltyActive: Boolean = false
    private var lastPromptType: CalibrationQuestionType? = null
    private var promptCounter: Int = 0
    private var lastPromptUpdateMs: Long = 0L

    private var rssiSum: Double = 0.0
    private var historyCounter: Int = 0
    private var lastLoggedRssiShift: Double = 0.0
    private var lastLoggedSectorMilestone: Int = 1
    private var lastLoggedMotionVotes: Int = 0
    private var lastLoggedTrilatMilestone: Boolean = false
    private var lastLoggedTurnMilestone: Boolean = false
    private var lastSampleChartMs: Long = 0L

    private var lastHeadingMode: HeadingSourceMode = HeadingSourceMode.MAGNETIC_COMPASS

    fun lockTarget(
        signal: ScannedSignal,
        telemetry: SensorTelemetry,
        customTxPower1m: Double? = null,
        nowMs: Long = System.currentTimeMillis()
    ): TargetLockState {
        resetBuffers()
        lastHeadingMode = telemetry.headingSourceMode
        val initialBearing = when (telemetry.headingSourceMode) {
            HeadingSourceMode.MANUAL_RELATIVE -> normalizeDegrees(telemetry.manualFacingDeg)
            HeadingSourceMode.MAGNETIC_COMPASS,
            HeadingSourceMode.GYRO_RELATIVE -> normalizeDegrees(telemetry.azimuthDeg)
        }
        lockStartSteps = telemetry.stepCountSession
        originPdrX = telemetry.pdrX
        originPdrY = telemetry.pdrY

        kalmanRssi = signal.smoothedRssiDbm
        kalmanVariance = 4.0
        lastSampledRssi = signal.smoothedRssiDbm
        lastLoggedRssiShift = signal.smoothedRssiDbm
        rssiSum = signal.rssiDbm.toDouble()
        lastSampleChartMs = nowMs

        val startDist = signal.rttDistanceMeters ?: estimateDistanceMeters(
            rssiDbm = kalmanRssi,
            type = signal.type,
            frequencyMhz = signal.frequencyMhz,
            advertisedTxPowerDbm = signal.txPowerDbm,
            customTxPower1m = customTxPower1m
        )
        spatialAnchors += SpatialAnchor(
            x = 0.0,
            y = 0.0,
            rangeMeters = startDist,
            weight = if (signal.rttDistanceMeters != null) 4.0 else 1.0
        )
        trailPoints += (0.0 to 0.0)

        recordSectorSample(initialBearing, kalmanRssi)

        val firstPrompt = createPrompt(
            type = CalibrationQuestionType.SWEEP_360_CONFIRM,
            candidateBearing = null,
            deltaDb = 0.0
        )
        lastPromptType = firstPrompt.type
        lastPromptUpdateMs = nowMs

        val firstSample = SignalSamplePoint(
            timestampMs = nowMs,
            rawRssiDbm = signal.rssiDbm,
            smoothedRssiDbm = kalmanRssi,
            distanceMeters = startDist,
            azimuthDeg = initialBearing,
            isMoving = telemetry.isMoving
        )

        val methodLabel = if (signal.rttDistanceMeters != null) {
            "802.11mc RTT (Hardware ToF)"
        } else if (customTxPower1m != null) {
            "Calibrated Kalman RSSI"
        } else {
            "Kalman RSSI (Range-Only)"
        }
        val initialAccuracy = signal.rttStdDevMeters?.coerceAtLeast(0.8) ?: (startDist * 0.65).coerceIn(1.8, 18.0)

        val calClause = customTxPower1m?.let {
            " Saved reference Tx@1m=${String.format("%.1f", it)} dBm applied."
        } ?: ""
        val lockEntry = createHistoryEntry(
            nowMs = nowMs,
            category = HistoryCategory.LOCK,
            title = "Target Locked (${signal.rssiDbm} dBm • ~${String.format("%.1f", startDist)}m ±${String.format("%.1f", initialAccuracy)}m)",
            reasoning = "Baseline locked at ${initialBearing.roundToInt()}° (${directionLabel(initialBearing, telemetry.headingSourceMode)}). Radar holds this angle constant until sensor/trilateration + Y/N confidence reaches $HEADING_CONFIDENCE_THRESHOLD%.$calClause",
            confidence = 12
        )

        val summary = buildReasoningSummary(
            initialBearing = initialBearing,
            displayedBearing = initialBearing,
            candidateBearing = null,
            confidence = 12,
            lockStatus = HeadingLockStatus.INITIAL_LOCKED,
            coveredSectors = 1,
            sectorSpread = 0.0,
            motionVotes = 0,
            spatialBaseline = 0.0,
            hasTurnDiversity = false,
            hasRtt = signal.rttDistanceMeters != null,
            accuracyMeters = initialAccuracy,
            isMoving = telemetry.isMoving,
            headingMode = telemetry.headingSourceMode
        )

        val initialSensorScore = when (telemetry.headingSourceMode) {
            HeadingSourceMode.MAGNETIC_COMPASS -> 6
            HeadingSourceMode.GYRO_RELATIVE -> 5
            HeadingSourceMode.MANUAL_RELATIVE -> 3
        }

        val initialState = TargetLockState(
            target = signal.copy(estimatedDistanceMeters = startDist, smoothedRssiDbm = kalmanRssi),
            initialLockedBearingDeg = initialBearing,
            activeDisplayedBearingDeg = initialBearing,
            candidateBearingDeg = null,
            confidenceScore = 12,
            sensorConfidencePart = initialSensorScore,
            rssiGradientConfidencePart = 0,
            userYnConfidencePart = 0,
            headingLockStatus = HeadingLockStatus.INITIAL_LOCKED,
            baselineRssiDbm = kalmanRssi,
            rssiDeltaFromBaseline = 0.0,
            estimatedDistanceMeters = startDist,
            distanceHistoryMeters = listOf(startDist),
            sectorSpreadDb = 0.0,
            coveredSectorCount = 1,
            activePrompt = firstPrompt,
            answeredPromptCount = 0,
            lastCalibrationNote = "Target locked at ${initialBearing.roundToInt()}°. Walk an L-path or sweep 360° + answer Y/N checks to reach $HEADING_CONFIDENCE_THRESHOLD%.",
            lockTimestampMs = nowMs,
            minRssiDbm = signal.rssiDbm,
            maxRssiDbm = signal.rssiDbm,
            avgRssiDbm = signal.rssiDbm.toDouble(),
            minDistanceMeters = startDist,
            maxDistanceMeters = startDist,
            sampleCount = 1,
            sampleHistory = listOf(firstSample),
            reasoningHistory = listOf(lockEntry),
            currentReasoningSummary = summary,
            userTrailPoints = trailPoints.toList(),
            currentUserRelXY = 0.0 to 0.0,
            trilateratedTargetXY = null,
            spatialBaselineMeters = 0.0,
            hasTurnDiversity = false,
            anchorCount = 1,
            estimatedAccuracyRadiusMeters = initialAccuracy,
            rangingMethodLabel = methodLabel,
            customTxPower1m = customTxPower1m
        )
        lockedState = initialState
        return initialState
    }

    fun unlockTarget() {
        lockedState = null
        resetBuffers()
    }

    fun recenterBaseline(telemetry: SensorTelemetry, nowMs: Long = System.currentTimeMillis()): TargetLockState? {
        val current = lockedState ?: return null
        return lockTarget(current.target, telemetry, current.customTxPower1m, nowMs)
    }

    fun applyReferenceCalibration(
        txPower1m: Double,
        knownDistanceMeters: Double,
        sampleCount: Int,
        telemetry: SensorTelemetry,
        nowMs: Long = System.currentTimeMillis()
    ): TargetLockState? {
        val current = lockedState ?: return null
        val (oldTx, n) = pathLossParameters(
            type = current.target.type,
            frequencyMhz = current.target.frequencyMhz,
            advertisedTxPowerDbm = current.target.txPowerDbm,
            customTxPower1m = current.customTxPower1m
        )
        val scale = 10.0.pow((txPower1m - oldTx) / (10.0 * n))
        for (i in spatialAnchors.indices) {
            val anchor = spatialAnchors[i]
            if (anchor.weight < 3.5) {
                spatialAnchors[i] = anchor.copy(
                    rangeMeters = (anchor.rangeMeters * scale).coerceIn(0.4, 85.0)
                )
            }
        }
        val updatedDist = current.target.rttDistanceMeters ?: estimateDistanceMeters(
            rssiDbm = kalmanRssi,
            type = current.target.type,
            frequencyMhz = current.target.frequencyMhz,
            advertisedTxPowerDbm = current.target.txPowerDbm,
            customTxPower1m = txPower1m
        )
        val entry = createHistoryEntry(
            nowMs = nowMs,
            category = HistoryCategory.REF_CALIBRATION,
            title = "RSSI Reference Calibrated (${String.format("%.1f", knownDistanceMeters)}m → Tx@1m ${String.format("%.1f", txPower1m)} dBm)",
            reasoning = "Measured $sampleCount live RF samples at ${String.format("%.1f", knownDistanceMeters)}m (n=$n). Updated range baseline from ${String.format("%.1f", oldTx)} to ${String.format("%.1f", txPower1m)} dBm.",
            confidence = current.confidenceScore
        )
        val updatedHistory = (listOf(entry) + current.reasoningHistory).take(40)
        val methodLabel = if (current.target.rttDistanceMeters != null) {
            current.rangingMethodLabel
        } else if (current.hasTurnDiversity) {
            "2D PDR Trilateration + Calibrated RSSI"
        } else {
            "Calibrated Kalman RSSI"
        }
        val updated = current.copy(
            target = current.target.copy(estimatedDistanceMeters = updatedDist),
            estimatedDistanceMeters = updatedDist,
            minDistanceMeters = updatedDist,
            maxDistanceMeters = updatedDist,
            distanceHistoryMeters = (current.distanceHistoryMeters + updatedDist).takeLast(24),
            customTxPower1m = txPower1m,
            rangingMethodLabel = methodLabel,
            reasoningHistory = updatedHistory,
            lastCalibrationNote = "Reference RSSI calibrated at ${String.format("%.1f", knownDistanceMeters)}m (Tx@1m = ${String.format("%.1f", txPower1m)} dBm)."
        )
        lockedState = updated
        return processUpdate(updated.target, telemetry, nowMs) ?: updated
    }

    fun clearReferenceCalibration(
        telemetry: SensorTelemetry,
        nowMs: Long = System.currentTimeMillis()
    ): TargetLockState? {
        val current = lockedState ?: return null
        val oldTx = current.customTxPower1m ?: return current
        val (defaultTx, n) = pathLossParameters(
            type = current.target.type,
            frequencyMhz = current.target.frequencyMhz,
            advertisedTxPowerDbm = current.target.txPowerDbm,
            customTxPower1m = null
        )
        val scale = 10.0.pow((defaultTx - oldTx) / (10.0 * n))
        for (i in spatialAnchors.indices) {
            val anchor = spatialAnchors[i]
            if (anchor.weight < 3.5) {
                spatialAnchors[i] = anchor.copy(
                    rangeMeters = (anchor.rangeMeters * scale).coerceIn(0.4, 85.0)
                )
            }
        }
        val defaultDist = current.target.rttDistanceMeters ?: estimateDistanceMeters(
            rssiDbm = kalmanRssi,
            type = current.target.type,
            frequencyMhz = current.target.frequencyMhz,
            advertisedTxPowerDbm = current.target.txPowerDbm,
            customTxPower1m = null
        )
        val entry = createHistoryEntry(
            nowMs = nowMs,
            category = HistoryCategory.REF_CALIBRATION,
            title = "Reference Calibration Cleared",
            reasoning = "Reverted to default ${current.target.type.name} path-loss baseline (Tx@1m = ${String.format("%.1f", defaultTx)} dBm).",
            confidence = current.confidenceScore
        )
        val updated = current.copy(
            target = current.target.copy(estimatedDistanceMeters = defaultDist),
            estimatedDistanceMeters = defaultDist,
            customTxPower1m = null,
            reasoningHistory = (listOf(entry) + current.reasoningHistory).take(40),
            lastCalibrationNote = "Reverted to default path-loss distance baseline."
        )
        lockedState = updated
        return processUpdate(updated.target, telemetry, nowMs) ?: updated
    }

    fun processUpdate(
        latestSignal: ScannedSignal,
        telemetry: SensorTelemetry,
        nowMs: Long = System.currentTimeMillis()
    ): TargetLockState? {
        val current = lockedState ?: return null
        lastHeadingMode = telemetry.headingSourceMode

        // 1. 1D Kalman Filter on RSSI (rejects extreme stationary multipath jumps)
        val rawRssi = latestSignal.rssiDbm.toDouble()
        val processNoiseQ = if (telemetry.isMoving) 1.4 else 0.35
        val measurementNoiseR = 6.5
        val priorVar = kalmanVariance + processNoiseQ
        val kalmanGain = priorVar / (priorVar + measurementNoiseR)
        val innovation = rawRssi - kalmanRssi
        val gatedInnovation = if (!telemetry.isMoving && abs(innovation) > 9.0) {
            innovation.coerceIn(-4.5, 4.5)
        } else {
            innovation
        }
        kalmanRssi += kalmanGain * gatedInnovation
        kalmanVariance = (1.0 - kalmanGain) * priorVar

        val rssiDistance = estimateDistanceMeters(
            rssiDbm = kalmanRssi,
            type = latestSignal.type,
            frequencyMhz = latestSignal.frequencyMhz,
            advertisedTxPowerDbm = latestSignal.txPowerDbm,
            customTxPower1m = current.customTxPower1m
        )
        val activeRangeMeters = latestSignal.rttDistanceMeters ?: rssiDistance

        val currentAzimuth = when (telemetry.headingSourceMode) {
            HeadingSourceMode.MANUAL_RELATIVE -> normalizeDegrees(telemetry.manualFacingDeg)
            HeadingSourceMode.MAGNETIC_COMPASS,
            HeadingSourceMode.GYRO_RELATIVE -> normalizeDegrees(telemetry.azimuthDeg)
        }

        // 2. Pedestrian Dead Reckoning (PDR) relative coordinates
        val relX = telemetry.pdrX - originPdrX
        val relY = telemetry.pdrY - originPdrY
        val lastTrail = trailPoints.lastOrNull()
        if (lastTrail == null || hypot(relX - lastTrail.first, relY - lastTrail.second) >= 0.45) {
            trailPoints += (relX to relY)
            if (trailPoints.size > 60) trailPoints.removeAt(0)
        }

        val lastAnchor = spatialAnchors.lastOrNull()
        if (lastAnchor == null || hypot(relX - lastAnchor.x, relY - lastAnchor.y) >= 0.70) {
            spatialAnchors += SpatialAnchor(
                x = relX,
                y = relY,
                rangeMeters = activeRangeMeters,
                weight = if (latestSignal.rttDistanceMeters != null) 4.0 else 1.0
            )
            if (spatialAnchors.size > 28) spatialAnchors.removeAt(0)
        }

        val (baselineSpan, hasTurnDiversity) = computeSpatialGeometry(spatialAnchors)
        val trilatResult = if (spatialAnchors.size >= 3 && baselineSpan >= 1.8) {
            solve2DTrilateration(spatialAnchors)
        } else {
            null
        }

        val trilatBearingDeg: Float? = trilatResult?.let { res ->
            val dx = res.targetX - relX
            val dy = res.targetY - relY
            if (hypot(dx, dy) >= 0.3) {
                normalizeDegrees(Math.toDegrees(atan2(dx, dy)).toFloat())
            } else null
        }

        // 3. Directional Sector & Motion-Vector Evidence
        recordSectorSample(currentAzimuth, kalmanRssi)

        val stepDelta = (telemetry.stepCountSession - lockStartSteps).coerceAtLeast(0)
        val rssiStepChange = kalmanRssi - lastSampledRssi
        var motionVoteReasoning: String? = null
        if (telemetry.isMoving) {
            observedMotionSamples = (observedMotionSamples + 1).coerceAtMost(40)
            if (abs(rssiStepChange) >= 1.8) {
                val inferredBearing = if (rssiStepChange > 0) {
                    currentAzimuth
                } else {
                    normalizeDegrees(currentAzimuth + 180f)
                }
                val rad = inferredBearing * PI / 180.0
                val weight = (abs(rssiStepChange) / 3.0).coerceIn(0.5, 2.5)
                motionVectorSin += sin(rad) * weight
                motionVectorCos += cos(rad) * weight
                motionVoteCount++
                lastSampledRssi = kalmanRssi
                motionVoteReasoning = if (rssiStepChange > 0) {
                    "Motion toward ${currentAzimuth.roundToInt()}° strengthened RSSI (+${String.format("%.1f", rssiStepChange)} dB) → weighted ${inferredBearing.roundToInt()}° (${directionLabel(inferredBearing, telemetry.headingSourceMode)})."
                } else {
                    "Motion toward ${currentAzimuth.roundToInt()}° weakened RSSI (${String.format("%.1f", rssiStepChange)} dB) → weighted opposite ${inferredBearing.roundToInt()}° (${directionLabel(inferredBearing, telemetry.headingSourceMode)})."
                }
            }
        } else if (abs(rssiStepChange) >= 4.0) {
            lastSampledRssi = kalmanRssi
        }

        val (coveredSectors, sectorSpread, sectorCandidate) = computeSectorStats()
        val candidateBearing = combineAllBearingHypotheses(
            sectorCandidate = sectorCandidate,
            mSin = motionVectorSin,
            mCos = motionVectorCos,
            mCount = motionVoteCount,
            trilatBearing = trilatBearingDeg,
            hasTurnDiversity = hasTurnDiversity,
            trilatRms = trilatResult?.rmsErrorMeters
        )

        // 4. Confidence Score (0..100): Sensors/PDR (0..35) + RSSI/Trilat Fit (0..35) + Y/N (0..30)
        val compassQualityScore = when (telemetry.headingSourceMode) {
            HeadingSourceMode.MAGNETIC_COMPASS -> if (telemetry.isCompassCalibrated) 8 else 5
            HeadingSourceMode.GYRO_RELATIVE -> 6
            HeadingSourceMode.MANUAL_RELATIVE -> 3
        }
        val sweepCoverageScore = ((coveredSectors - 1).coerceIn(0, 8) * 1.75).roundToInt()
        val pdrScore = ((baselineSpan * 2.0).roundToInt().coerceAtMost(8) + if (hasTurnDiversity) 5 else 0)
        val motionScore = ((observedMotionSamples / 3) + (stepDelta.coerceAtMost(4))).coerceIn(0, 5)
        val sensorPart = (compassQualityScore + sweepCoverageScore + pdrScore + motionScore).coerceIn(0, 35)

        val hasDirectionalObservation = coveredSectors >= 2 || motionVoteCount >= 1 || trilatResult != null
        val trilatBonus = if (trilatResult != null) {
            val fitQuality = (1.0 - (trilatResult.rmsErrorMeters / 6.0)).coerceIn(0.2, 1.0)
            ((if (hasTurnDiversity) 14.0 else 8.0) * fitQuality).roundToInt()
        } else {
            0
        }
        val rawGradientScore = if (hasDirectionalObservation) {
            ((sectorSpread * 3.4).roundToInt() + (motionVoteCount * 3).coerceAtMost(10) + trilatBonus)
        } else {
            0
        }
        val gradientPart = if (obstructionPenaltyActive) {
            (rawGradientScore * 0.65).roundToInt().coerceIn(0, 35)
        } else {
            rawGradientScore.coerceIn(0, 35)
        }

        val totalConfidence = (sensorPart + gradientPart + userYnScore).coerceIn(0, 100)

        // CRITICAL INVARIANT:
        // Initial locked angle stays strictly constant until confidence reaches threshold
        val canUpdateHeading = totalConfidence >= HEADING_CONFIDENCE_THRESHOLD && candidateBearing != null
        val displayedBearing = if (canUpdateHeading) {
            candidateBearing!!
        } else {
            current.initialLockedBearingDeg
        }

        val lockStatus = when {
            canUpdateHeading -> HeadingLockStatus.HEADING_VERIFIED
            totalConfidence >= 40 -> HeadingLockStatus.CALIBRATING
            else -> HeadingLockStatus.INITIAL_LOCKED
        }

        val displayDist = if (trilatResult != null && hasTurnDiversity && latestSignal.rttDistanceMeters == null) {
            val trilatDist = hypot(trilatResult.targetX - relX, trilatResult.targetY - relY)
            (0.45 * trilatDist + 0.55 * activeRangeMeters).coerceIn(0.4, 85.0)
        } else {
            activeRangeMeters
        }

        val accuracyRadius = computeAccuracyRadius(
            distanceMeters = displayDist,
            hasRtt = latestSignal.rttDistanceMeters != null,
            rttStdDev = latestSignal.rttStdDevMeters,
            trilatResult = trilatResult,
            hasTurnDiversity = hasTurnDiversity,
            baselineSpan = baselineSpan,
            confidence = totalConfidence
        )

        val methodLabel = when {
            latestSignal.rttDistanceMeters != null && trilatResult != null -> "802.11mc RTT + 2D PDR"
            latestSignal.rttDistanceMeters != null -> "802.11mc RTT (Time-of-Flight)"
            trilatResult != null && hasTurnDiversity -> if (current.customTxPower1m != null) "2D PDR Trilateration + Calibrated" else "2D PDR Trilateration + Kalman"
            trilatResult != null -> "Linear PDR + Kalman RSSI"
            current.customTxPower1m != null -> "Calibrated Kalman RSSI"
            else -> "Kalman RSSI (Range-Only)"
        }

        val updatedPrompt = selectNextPromptIfNeeded(
            currentPrompt = current.activePrompt,
            nowMs = nowMs,
            coveredSectors = coveredSectors,
            sectorSpread = sectorSpread,
            isMoving = telemetry.isMoving,
            stepDelta = stepDelta,
            rssiDeltaFromBaseline = kalmanRssi - current.baselineRssiDbm,
            candidateBearing = candidateBearing,
            totalConfidence = totalConfidence,
            lockStatus = lockStatus
        )

        val newCount = current.sampleCount + 1
        rssiSum += latestSignal.rssiDbm
        val newMinRssi = minOf(current.minRssiDbm, latestSignal.rssiDbm)
        val newMaxRssi = maxOf(current.maxRssiDbm, latestSignal.rssiDbm)
        val newAvgRssi = rssiSum / newCount
        val newMinDist = minOf(current.minDistanceMeters, displayDist)
        val newMaxDist = maxOf(current.maxDistanceMeters, displayDist)

        val updatedSamples = if (nowMs - lastSampleChartMs >= 650L || abs(latestSignal.rssiDbm - (current.sampleHistory.lastOrNull()?.rawRssiDbm ?: latestSignal.rssiDbm)) >= 2) {
            lastSampleChartMs = nowMs
            (current.sampleHistory + SignalSamplePoint(
                timestampMs = nowMs,
                rawRssiDbm = latestSignal.rssiDbm,
                smoothedRssiDbm = kalmanRssi,
                distanceMeters = displayDist,
                azimuthDeg = currentAzimuth,
                isMoving = telemetry.isMoving
            )).takeLast(45)
        } else {
            current.sampleHistory
        }

        val newEvents = mutableListOf<TrackingHistoryEntry>()

        if (lockStatus != current.headingLockStatus) {
            if (lockStatus == HeadingLockStatus.HEADING_VERIFIED) {
                newEvents += createHistoryEntry(
                    nowMs = nowMs,
                    category = HistoryCategory.HEADING_DECISION,
                    title = "Heading Verified at ${displayedBearing.roundToInt()}° (${directionLabel(displayedBearing, telemetry.headingSourceMode)})",
                    reasoning = "Confidence reached $totalConfidence% (≥ $HEADING_CONFIDENCE_THRESHOLD%). Unlocked initial ${current.initialLockedBearingDeg.roundToInt()}° angle via $methodLabel (±${String.format("%.1f", accuracyRadius)}m).",
                    confidence = totalConfidence
                )
            } else if (lockStatus == HeadingLockStatus.CALIBRATING) {
                newEvents += createHistoryEntry(
                    nowMs = nowMs,
                    category = HistoryCategory.HEADING_DECISION,
                    title = "Calibrating Direction ($totalConfidence%)",
                    reasoning = "Confidence crossed 40%, while initial ${current.initialLockedBearingDeg.roundToInt()}° bearing stays locked until $HEADING_CONFIDENCE_THRESHOLD% is reached.",
                    confidence = totalConfidence
                )
            }
        }

        if (trilatResult != null && !lastLoggedTrilatMilestone) {
            lastLoggedTrilatMilestone = true
            newEvents += createHistoryEntry(
                nowMs = nowMs,
                category = HistoryCategory.SENSOR_EVIDENCE,
                title = "2D Spatial Trilateration Active (${spatialAnchors.size} anchors)",
                reasoning = "Walked ${String.format("%.1f", baselineSpan)}m baseline. Solved 2D target estimate near ${trilatBearingDeg?.roundToInt() ?: 0}° (RMS fit error ${String.format("%.1f", trilatResult.rmsErrorMeters)}m).",
                confidence = totalConfidence
            )
        }

        if (hasTurnDiversity && !lastLoggedTurnMilestone) {
            lastLoggedTurnMilestone = true
            newEvents += createHistoryEntry(
                nowMs = nowMs,
                category = HistoryCategory.SENSOR_EVIDENCE,
                title = "2D L-Turn Diversity Achieved",
                reasoning = "Non-collinear walking path resolved left/right mirror ambiguity in 2D space, tightening accuracy to ±${String.format("%.1f", accuracyRadius)}m.",
                confidence = totalConfidence
            )
        }

        if (motionVoteReasoning != null && motionVoteCount > lastLoggedMotionVotes) {
            lastLoggedMotionVotes = motionVoteCount
            newEvents += createHistoryEntry(
                nowMs = nowMs,
                category = HistoryCategory.SENSOR_EVIDENCE,
                title = "Motion-RSSI Vector Correlation",
                reasoning = motionVoteReasoning,
                confidence = totalConfidence
            )
        }

        if (coveredSectors >= lastLoggedSectorMilestone + 2) {
            lastLoggedSectorMilestone = coveredSectors
            val candText = candidateBearing?.let { " Peak candidate near ${it.roundToInt()}° (${directionLabel(it, telemetry.headingSourceMode)})." } ?: ""
            newEvents += createHistoryEntry(
                nowMs = nowMs,
                category = HistoryCategory.SENSOR_EVIDENCE,
                title = "${if (telemetry.headingSourceMode == HeadingSourceMode.MAGNETIC_COMPASS) "Compass" else "Sector"} Sweep: $coveredSectors/12 Sectors Sampled",
                reasoning = "Observed ${String.format("%.1f", sectorSpread)} dB directional spread across scanned headings.$candText",
                confidence = totalConfidence
            )
        }

        val shiftFromLastLog = kalmanRssi - lastLoggedRssiShift
        if (abs(shiftFromLastLog) >= 3.0) {
            lastLoggedRssiShift = kalmanRssi
            val dirWord = if (shiftFromLastLog > 0) "strengthened" else "weakened"
            val contextWord = if (telemetry.isMoving) "while moving (${currentAzimuth.roundToInt()}°)" else "while stationary (possible body shadow or multipath)"
            newEvents += createHistoryEntry(
                nowMs = nowMs,
                category = HistoryCategory.RSSI_SHIFT,
                title = "Signal $dirWord (${if (shiftFromLastLog > 0) "+" else ""}${String.format("%.1f", shiftFromLastLog)} dB)",
                reasoning = "Kalman RSSI shifted to ${String.format("%.1f", kalmanRssi)} dBm (~${String.format("%.1f", displayDist)}m) $contextWord.",
                confidence = totalConfidence
            )
        }

        val updatedReasoningHistory = if (newEvents.isEmpty()) {
            current.reasoningHistory
        } else {
            (newEvents.reversed() + current.reasoningHistory).take(40)
        }

        val updatedHistory = (current.distanceHistoryMeters + displayDist).takeLast(24)
        val updatedSignal = latestSignal.copy(
            smoothedRssiDbm = kalmanRssi,
            estimatedDistanceMeters = displayDist
        )

        val summary = buildReasoningSummary(
            initialBearing = current.initialLockedBearingDeg,
            displayedBearing = displayedBearing,
            candidateBearing = candidateBearing,
            confidence = totalConfidence,
            lockStatus = lockStatus,
            coveredSectors = coveredSectors,
            sectorSpread = sectorSpread,
            motionVotes = motionVoteCount,
            spatialBaseline = baselineSpan,
            hasTurnDiversity = hasTurnDiversity,
            hasRtt = latestSignal.rttDistanceMeters != null,
            accuracyMeters = accuracyRadius,
            isMoving = telemetry.isMoving,
            headingMode = telemetry.headingSourceMode
        )

        val updatedState = current.copy(
            target = updatedSignal,
            activeDisplayedBearingDeg = displayedBearing,
            candidateBearingDeg = candidateBearing,
            confidenceScore = totalConfidence,
            sensorConfidencePart = sensorPart,
            rssiGradientConfidencePart = gradientPart,
            userYnConfidencePart = userYnScore,
            headingLockStatus = lockStatus,
            rssiDeltaFromBaseline = kalmanRssi - current.baselineRssiDbm,
            estimatedDistanceMeters = displayDist,
            distanceHistoryMeters = updatedHistory,
            sectorSpreadDb = sectorSpread,
            coveredSectorCount = coveredSectors,
            activePrompt = updatedPrompt,
            minRssiDbm = newMinRssi,
            maxRssiDbm = newMaxRssi,
            avgRssiDbm = newAvgRssi,
            minDistanceMeters = newMinDist,
            maxDistanceMeters = newMaxDist,
            sampleCount = newCount,
            sampleHistory = updatedSamples,
            reasoningHistory = updatedReasoningHistory,
            currentReasoningSummary = summary,
            userTrailPoints = trailPoints.toList(),
            currentUserRelXY = relX to relY,
            trilateratedTargetXY = trilatResult?.let { it.targetX to it.targetY },
            spatialBaselineMeters = baselineSpan,
            hasTurnDiversity = hasTurnDiversity,
            anchorCount = spatialAnchors.size,
            estimatedAccuracyRadiusMeters = accuracyRadius,
            rangingMethodLabel = methodLabel
        )
        lockedState = updatedState
        return updatedState
    }

    fun answerCalibrationQuestion(
        answerYes: Boolean,
        telemetry: SensorTelemetry,
        nowMs: Long = System.currentTimeMillis()
    ): TargetLockState? {
        val current = lockedState ?: return null
        val prompt = current.activePrompt ?: return current

        var note: String
        when (prompt.type) {
            CalibrationQuestionType.SWEEP_360_CONFIRM -> {
                if (answerYes) {
                    userYnScore = (userYnScore + 12).coerceAtMost(30)
                    obstructionPenaltyActive = false
                    note = "360° sweep confirmed (+12% Y/N confidence). Evaluating directional RSSI peak."
                } else {
                    userYnScore = (userYnScore - 4).coerceAtLeast(0)
                    note = "Sweep not completed yet. Rotate slowly in place or walk an L-path for 2D trilateration."
                }
            }

            CalibrationQuestionType.MOVEMENT_CONFIRM -> {
                if (answerYes) {
                    userYnScore = (userYnScore + 12).coerceAtMost(30)
                    observedMotionSamples = (observedMotionSamples + 4).coerceAtMost(40)
                    note = "Physical movement confirmed (+12% Y/N confidence). Feeding 2D displacement anchors."
                } else {
                    motionVectorSin = 0.0
                    motionVectorCos = 0.0
                    motionVoteCount = 0
                    observedMotionSamples = 0
                    userYnScore = (userYnScore - 5).coerceAtLeast(0)
                    note = "Stationary state confirmed. Rejected multipath drift; initial angle held constant."
                }
            }

            CalibrationQuestionType.CLEAR_PATH_CONFIRM -> {
                if (answerYes) {
                    userYnScore = (userYnScore + 10).coerceAtMost(30)
                    obstructionPenaltyActive = false
                    note = "Line-of-sight clear confirmed (+10% Y/N confidence). Directional gain accepted."
                } else {
                    obstructionPenaltyActive = true
                    userYnScore = (userYnScore + 3).coerceAtMost(30)
                    note = "Obstruction noted. Applying wall-attenuation safeguard before updating heading."
                }
            }

            CalibrationQuestionType.BODY_SHADOW_CONFIRM -> {
                if (answerYes) {
                    userYnScore = (userYnScore + 12).coerceAtMost(30)
                    val activeAz = if (telemetry.headingSourceMode == HeadingSourceMode.MANUAL_RELATIVE) {
                        telemetry.manualFacingDeg
                    } else {
                        telemetry.azimuthDeg
                    }
                    val oppositeBearing = normalizeDegrees(activeAz + 180f)
                    val rad = oppositeBearing * PI / 180.0
                    motionVectorSin += sin(rad) * 2.0
                    motionVectorCos += cos(rad) * 2.0
                    motionVoteCount++
                    note = "Body-shadowing cue confirmed (+12% Y/N confidence). Weighted signal toward ${oppositeBearing.roundToInt()}° (${directionLabel(oppositeBearing, telemetry.headingSourceMode)})."
                } else {
                    note = "No body shadowing. Continuing multi-sector & 2D spatial comparison."
                }
            }

            CalibrationQuestionType.LOCK_NEW_HEADING_CONFIRM -> {
                if (answerYes) {
                    userYnScore = 30
                    obstructionPenaltyActive = false
                    note = "Operator confirmed candidate heading! Confidence verified."
                } else {
                    userYnScore = (userYnScore - 10).coerceAtLeast(0)
                    note = "Candidate heading rejected by operator. Maintaining initial locked bearing."
                }
            }
        }

        val (coveredSectors, sectorSpread, sectorCandidate) = computeSectorStats()
        val trilatResult = if (spatialAnchors.size >= 3 && current.spatialBaselineMeters >= 1.8) {
            solve2DTrilateration(spatialAnchors)
        } else null
        val trilatBearing = trilatResult?.let { res ->
            val dx = res.targetX - current.currentUserRelXY.first
            val dy = res.targetY - current.currentUserRelXY.second
            if (hypot(dx, dy) >= 0.3) normalizeDegrees(Math.toDegrees(atan2(dx, dy)).toFloat()) else null
        }

        val candidateBearing = combineAllBearingHypotheses(
            sectorCandidate = sectorCandidate,
            mSin = motionVectorSin,
            mCos = motionVectorCos,
            mCount = motionVoteCount,
            trilatBearing = trilatBearing,
            hasTurnDiversity = current.hasTurnDiversity,
            trilatRms = trilatResult?.rmsErrorMeters
        )

        val boostedSensor = if (prompt.type == CalibrationQuestionType.LOCK_NEW_HEADING_CONFIRM && answerYes) {
            maxOf(current.sensorConfidencePart, 24)
        } else {
            current.sensorConfidencePart
        }
        val boostedGradient = if (prompt.type == CalibrationQuestionType.LOCK_NEW_HEADING_CONFIRM && answerYes) {
            maxOf(current.rssiGradientConfidencePart, 20)
        } else {
            current.rssiGradientConfidencePart
        }

        val newTotal = (boostedSensor + boostedGradient + userYnScore).coerceIn(0, 100)
        val canUpdateHeading = newTotal >= HEADING_CONFIDENCE_THRESHOLD && candidateBearing != null
        val displayedBearing = if (canUpdateHeading) candidateBearing!! else current.initialLockedBearingDeg

        val newStatus = when {
            canUpdateHeading -> HeadingLockStatus.HEADING_VERIFIED
            newTotal >= 40 -> HeadingLockStatus.CALIBRATING
            else -> HeadingLockStatus.INITIAL_LOCKED
        }

        val nextPrompt = createFollowUpPromptAfterAnswer(
            justAnswered = prompt.type,
            answerYes = answerYes,
            coveredSectors = coveredSectors,
            sectorSpread = sectorSpread,
            candidateBearing = candidateBearing,
            rssiDelta = current.rssiDeltaFromBaseline,
            totalConfidence = newTotal,
            lockStatus = newStatus
        )
        lastPromptType = nextPrompt?.type
        lastPromptUpdateMs = nowMs

        val newEvents = mutableListOf<TrackingHistoryEntry>()
        val answerWord = if (answerYes) "YES" else "NO"
        newEvents += createHistoryEntry(
            nowMs = nowMs,
            category = HistoryCategory.YN_CALIBRATION,
            title = "Operator Answered $answerWord (${shortPromptLabel(prompt.type)})",
            reasoning = note,
            confidence = newTotal
        )

        if (newStatus != current.headingLockStatus && newStatus == HeadingLockStatus.HEADING_VERIFIED) {
            newEvents += createHistoryEntry(
                nowMs = nowMs,
                category = HistoryCategory.HEADING_DECISION,
                title = "Heading Verified at ${displayedBearing.roundToInt()}° (${directionLabel(displayedBearing, telemetry.headingSourceMode)})",
                reasoning = "Confidence reached $newTotal% (≥ $HEADING_CONFIDENCE_THRESHOLD%). Initial angle ${current.initialLockedBearingDeg.roundToInt()}° unlocked and rotated to verified bearing.",
                confidence = newTotal
            )
        }

        val updatedReasoningHistory = (newEvents.reversed() + current.reasoningHistory).take(40)
        val summary = buildReasoningSummary(
            initialBearing = current.initialLockedBearingDeg,
            displayedBearing = displayedBearing,
            candidateBearing = candidateBearing,
            confidence = newTotal,
            lockStatus = newStatus,
            coveredSectors = coveredSectors,
            sectorSpread = sectorSpread,
            motionVotes = motionVoteCount,
            spatialBaseline = current.spatialBaselineMeters,
            hasTurnDiversity = current.hasTurnDiversity,
            hasRtt = current.target.rttDistanceMeters != null,
            accuracyMeters = current.estimatedAccuracyRadiusMeters,
            isMoving = telemetry.isMoving,
            headingMode = telemetry.headingSourceMode
        )

        val updatedState = current.copy(
            activeDisplayedBearingDeg = displayedBearing,
            candidateBearingDeg = candidateBearing,
            confidenceScore = newTotal,
            sensorConfidencePart = boostedSensor,
            rssiGradientConfidencePart = boostedGradient,
            userYnConfidencePart = userYnScore,
            headingLockStatus = newStatus,
            activePrompt = nextPrompt,
            answeredPromptCount = current.answeredPromptCount + 1,
            lastCalibrationNote = note,
            reasoningHistory = updatedReasoningHistory,
            currentReasoningSummary = summary
        )
        lockedState = updatedState
        return updatedState
    }

    private fun computeSpatialGeometry(anchors: List<SpatialAnchor>): Pair<Double, Boolean> {
        if (anchors.size < 2) return 0.0 to false
        var maxDist = 0.0
        var bestA = anchors.first()
        var bestB = anchors.last()
        for (i in anchors.indices) {
            for (j in i + 1 until anchors.size) {
                val d = hypot(anchors[j].x - anchors[i].x, anchors[j].y - anchors[i].y)
                if (d > maxDist) {
                    maxDist = d
                    bestA = anchors[i]
                    bestB = anchors[j]
                }
            }
        }
        if (maxDist < 0.8) return maxDist to false

        // Measure max perpendicular distance from the primary baseline chord (detects L-turns!)
        val ux = (bestB.x - bestA.x) / maxDist
        val uy = (bestB.y - bestA.y) / maxDist
        var maxPerp = 0.0
        for (a in anchors) {
            val dx = a.x - bestA.x
            val dy = a.y - bestA.y
            val cross = abs(dx * uy - dy * ux)
            if (cross > maxPerp) maxPerp = cross
        }
        return maxDist to (maxPerp >= 1.2)
    }

    private fun solve2DTrilateration(anchors: List<SpatialAnchor>): TrilaterationResult? {
        if (anchors.size < 3) return null

        // Step 1: Coarse polar grid search centered on latest anchor to avoid local minima
        val last = anchors.last()
        var bestX = last.x
        var bestY = last.y + last.rangeMeters
        var bestLoss = Double.MAX_VALUE

        val radii = listOf(
            (last.rangeMeters * 0.6).coerceAtLeast(0.5),
            last.rangeMeters,
            (last.rangeMeters * 1.4).coerceAtMost(70.0)
        )
        for (r in radii) {
            for (deg in 0 until 360 step 15) {
                val rad = deg * PI / 180.0
                val cx = last.x + sin(rad) * r
                val cy = last.y + cos(rad) * r
                val loss = weightedLoss(anchors, cx, cy)
                if (loss < bestLoss) {
                    bestLoss = loss
                    bestX = cx
                    bestY = cy
                }
            }
        }

        // Step 2: Damped Gauss-Newton refinement (8 iterations)
        var x = bestX
        var y = bestY
        for (iter in 0 until 8) {
            var h11 = 0.05
            var h12 = 0.0
            var h22 = 0.05
            var g1 = 0.0
            var g2 = 0.0

            for (a in anchors) {
                val dx = x - a.x
                val dy = y - a.y
                val d = hypot(dx, dy).coerceAtLeast(0.25)
                val err = d - a.rangeMeters
                val jx = dx / d
                val jy = dy / d
                val w = a.weight

                h11 += w * jx * jx
                h12 += w * jx * jy
                h22 += w * jy * jy
                g1 += w * err * jx
                g2 += w * err * jy
            }

            val det = h11 * h22 - h12 * h12
            if (abs(det) < 1e-6) break
            val stepX = (h22 * g1 - h12 * g2) / det
            val stepY = (h11 * g2 - h12 * g1) / det
            x -= stepX.coerceIn(-4.0, 4.0)
            y -= stepY.coerceIn(-4.0, 4.0)
            if (hypot(stepX, stepY) < 0.02) break
        }

        val finalLoss = weightedLoss(anchors, x, y)
        val totalWeight = anchors.sumOf { it.weight }.coerceAtLeast(1.0)
        val rms = sqrt(finalLoss / totalWeight)
        return TrilaterationResult(x, y, rms)
    }

    private fun weightedLoss(anchors: List<SpatialAnchor>, x: Double, y: Double): Double {
        var sum = 0.0
        for (a in anchors) {
            val d = hypot(x - a.x, y - a.y)
            val e = d - a.rangeMeters
            sum += a.weight * e * e
        }
        return sum
    }

    private fun computeAccuracyRadius(
        distanceMeters: Double,
        hasRtt: Boolean,
        rttStdDev: Double?,
        trilatResult: TrilaterationResult?,
        hasTurnDiversity: Boolean,
        baselineSpan: Double,
        confidence: Int
    ): Double {
        if (hasRtt) {
            val baseRtt = (rttStdDev ?: 1.1).coerceIn(0.6, 3.0)
            return if (hasTurnDiversity && trilatResult != null) baseRtt else (baseRtt * 1.35)
        }
        if (trilatResult != null && hasTurnDiversity) {
            return (trilatResult.rmsErrorMeters * 0.9 + 0.8).coerceIn(1.2, 12.0)
        }
        if (trilatResult != null && baselineSpan >= 2.0) {
            return (trilatResult.rmsErrorMeters * 1.35 + 1.5).coerceIn(2.0, 16.0)
        }
        val confFactor = (1.0 - confidence / 160.0).coerceIn(0.35, 0.75)
        return (distanceMeters * confFactor).coerceIn(1.8, 22.0)
    }

    private fun combineAllBearingHypotheses(
        sectorCandidate: Float?,
        mSin: Double,
        mCos: Double,
        mCount: Int,
        trilatBearing: Float?,
        hasTurnDiversity: Boolean,
        trilatRms: Double?
    ): Float? {
        var totalSin = mSin
        var totalCos = mCos
        var hasAny = mCount > 0

        if (sectorCandidate != null) {
            val rad = sectorCandidate * PI / 180.0
            totalSin += sin(rad) * 1.5
            totalCos += cos(rad) * 1.5
            hasAny = true
        }
        if (trilatBearing != null) {
            val rad = trilatBearing * PI / 180.0
            val qualityBoost = if (hasTurnDiversity) 3.2 else 1.8
            val rmsScale = if (trilatRms != null) (1.0 / (1.0 + trilatRms / 4.0)) else 0.7
            totalSin += sin(rad) * qualityBoost * rmsScale
            totalCos += cos(rad) * qualityBoost * rmsScale
            hasAny = true
        }
        if (!hasAny) return null
        return normalizeDegrees(Math.toDegrees(atan2(totalSin, totalCos)).toFloat())
    }

    private fun buildReasoningSummary(
        initialBearing: Float,
        displayedBearing: Float,
        candidateBearing: Float?,
        confidence: Int,
        lockStatus: HeadingLockStatus,
        coveredSectors: Int,
        sectorSpread: Double,
        motionVotes: Int,
        spatialBaseline: Double,
        hasTurnDiversity: Boolean,
        hasRtt: Boolean,
        accuracyMeters: Double,
        isMoving: Boolean,
        headingMode: HeadingSourceMode
    ): String {
        val accText = "±${String.format("%.1f", accuracyMeters)}m est. precision"
        val sectorWord = if (headingMode == HeadingSourceMode.MAGNETIC_COMPASS) "compass sectors" else "body-relative sectors"
        return when (lockStatus) {
            HeadingLockStatus.HEADING_VERIFIED -> {
                "Verified heading at ${displayedBearing.roundToInt()}° (${directionLabel(displayedBearing, headingMode)}) with $confidence% confidence ($accText). " +
                    "Fused $coveredSectors/12 $sectorWord (${String.format("%.1f", sectorSpread)} dB spread)" +
                    (if (spatialBaseline >= 1.8) ", ${String.format("%.1f", spatialBaseline)}m 2D PDR baseline" else "") +
                    (if (hasTurnDiversity) " with L-turn diversity" else "") +
                    (if (hasRtt) ", 802.11mc RTT ToF ranging" else "") +
                    (if (motionVotes > 0) ", and $motionVotes motion-RSSI vote(s)" else "") +
                    "."
            }
            else -> {
                val needed = (HEADING_CONFIDENCE_THRESHOLD - confidence).coerceAtLeast(0)
                val candClause = candidateBearing?.let {
                    " Emerging solver points near ${it.roundToInt()}° (${directionLabel(it, headingMode)}), held as candidate."
                } ?: ""
                val nextStep = when {
                    headingMode == HeadingSourceMode.MANUAL_RELATIVE && coveredSectors < 3 ->
                        " No compass/gyro hardware: turn physically & tap FWD/R/BACK/L above to sample real directional RSSI."
                    headingMode == HeadingSourceMode.GYRO_RELATIVE && coveredSectors < 4 ->
                        " Gyro relative tracking active: turn smoothly 360° from start orientation and answer Y/N checks."
                    spatialBaseline < 2.0 -> " Walk ~3–5m then turn 90° (L-path) for 2D trilateration."
                    !hasTurnDiversity -> " Turn 90° and walk 3m to break left/right mirror ambiguity."
                    else -> if (isMoving) " Actively refining 2D intersection ($accText)." else " Stationary jitter gated ($accText)."
                }
                "Holding initial bearing ${initialBearing.roundToInt()}° constant ($confidence% / $HEADING_CONFIDENCE_THRESHOLD%, +$needed% needed).$candClause$nextStep"
            }
        }
    }

    private fun shortPromptLabel(type: CalibrationQuestionType): String = when (type) {
        CalibrationQuestionType.SWEEP_360_CONFIRM -> "360° Sweep"
        CalibrationQuestionType.MOVEMENT_CONFIRM -> "Step Displacement"
        CalibrationQuestionType.CLEAR_PATH_CONFIRM -> "Clear Line-of-Sight"
        CalibrationQuestionType.BODY_SHADOW_CONFIRM -> "Body Shadowing"
        CalibrationQuestionType.LOCK_NEW_HEADING_CONFIRM -> "Confirm Candidate Heading"
    }

    private fun createHistoryEntry(
        nowMs: Long,
        category: HistoryCategory,
        title: String,
        reasoning: String,
        confidence: Int
    ): TrackingHistoryEntry {
        historyCounter++
        return TrackingHistoryEntry(
            id = "hist_$historyCounter",
            timestampMs = nowMs,
            category = category,
            title = title,
            reasoning = reasoning,
            confidenceAtEvent = confidence
        )
    }

    private fun selectNextPromptIfNeeded(
        currentPrompt: CalibrationPrompt?,
        nowMs: Long,
        coveredSectors: Int,
        sectorSpread: Double,
        isMoving: Boolean,
        stepDelta: Int,
        rssiDeltaFromBaseline: Double,
        candidateBearing: Float?,
        totalConfidence: Int,
        lockStatus: HeadingLockStatus
    ): CalibrationPrompt? {
        if (lockStatus == HeadingLockStatus.HEADING_VERIFIED) {
            return null
        }
        if (currentPrompt != null && (nowMs - lastPromptUpdateMs) < 12_000L) {
            return currentPrompt
        }

        val nextType = when {
            candidateBearing != null && totalConfidence in 52 until HEADING_CONFIDENCE_THRESHOLD &&
                lastPromptType != CalibrationQuestionType.LOCK_NEW_HEADING_CONFIRM ->
                CalibrationQuestionType.LOCK_NEW_HEADING_CONFIRM

            (isMoving || stepDelta >= 3) && lastPromptType != CalibrationQuestionType.MOVEMENT_CONFIRM ->
                CalibrationQuestionType.MOVEMENT_CONFIRM

            rssiDeltaFromBaseline <= -3.5 && lastPromptType != CalibrationQuestionType.BODY_SHADOW_CONFIRM ->
                CalibrationQuestionType.BODY_SHADOW_CONFIRM

            rssiDeltaFromBaseline >= 3.0 && lastPromptType != CalibrationQuestionType.CLEAR_PATH_CONFIRM ->
                CalibrationQuestionType.CLEAR_PATH_CONFIRM

            coveredSectors < 4 && lastPromptType != CalibrationQuestionType.SWEEP_360_CONFIRM ->
                CalibrationQuestionType.SWEEP_360_CONFIRM

            else -> return currentPrompt
        }

        lastPromptType = nextType
        lastPromptUpdateMs = nowMs
        return createPrompt(nextType, candidateBearing, rssiDeltaFromBaseline)
    }

    private fun createFollowUpPromptAfterAnswer(
        justAnswered: CalibrationQuestionType,
        answerYes: Boolean,
        coveredSectors: Int,
        sectorSpread: Double,
        candidateBearing: Float?,
        rssiDelta: Double,
        totalConfidence: Int,
        lockStatus: HeadingLockStatus
    ): CalibrationPrompt? {
        if (lockStatus == HeadingLockStatus.HEADING_VERIFIED) {
            return null
        }

        val nextType = when {
            candidateBearing != null && totalConfidence >= 50 ->
                CalibrationQuestionType.LOCK_NEW_HEADING_CONFIRM
            justAnswered == CalibrationQuestionType.SWEEP_360_CONFIRM && answerYes ->
                CalibrationQuestionType.CLEAR_PATH_CONFIRM
            justAnswered == CalibrationQuestionType.SWEEP_360_CONFIRM && !answerYes ->
                CalibrationQuestionType.MOVEMENT_CONFIRM
            justAnswered == CalibrationQuestionType.MOVEMENT_CONFIRM ->
                if (rssiDelta < -2.0) CalibrationQuestionType.BODY_SHADOW_CONFIRM
                else CalibrationQuestionType.CLEAR_PATH_CONFIRM
            justAnswered == CalibrationQuestionType.CLEAR_PATH_CONFIRM ->
                if (coveredSectors < 4 || sectorSpread < 3.0) CalibrationQuestionType.SWEEP_360_CONFIRM
                else CalibrationQuestionType.BODY_SHADOW_CONFIRM
            else -> CalibrationQuestionType.MOVEMENT_CONFIRM
        }
        return createPrompt(nextType, candidateBearing, rssiDelta)
    }

    private fun createPrompt(
        type: CalibrationQuestionType,
        candidateBearing: Float?,
        deltaDb: Double
    ): CalibrationPrompt {
        promptCounter++
        val bearingLabel = candidateBearing?.let { "${it.roundToInt()}° (${directionLabel(it, lastHeadingMode)})" } ?: "current sector"
        return when (type) {
            CalibrationQuestionType.SWEEP_360_CONFIRM -> CalibrationPrompt(
                id = "prompt_$promptCounter",
                type = type,
                questionText = if (lastHeadingMode == HeadingSourceMode.MANUAL_RELATIVE) {
                    "Did you physically turn through 360° and tap your facing directions (FWD/R/BACK/L)?"
                } else {
                    "Did you complete a slow 360° turn holding the phone out in front of you?"
                },
                detailHint = "Scanning all sectors lets your body block & peak the RF signal.",
                proposedBearingDeg = candidateBearing,
                rssiDeltaDb = deltaDb
            )
            CalibrationQuestionType.MOVEMENT_CONFIRM -> CalibrationPrompt(
                id = "prompt_$promptCounter",
                type = type,
                questionText = "Have you walked at least 4–5 steps forward since locking the signal?",
                detailHint = "Confirms RSSI change is from physical displacement for 2D trilateration.",
                proposedBearingDeg = candidateBearing,
                rssiDeltaDb = deltaDb
            )
            CalibrationQuestionType.CLEAR_PATH_CONFIRM -> CalibrationPrompt(
                id = "prompt_$promptCounter",
                type = type,
                questionText = "Is the path toward $bearingLabel clear of thick walls or metal doors?",
                detailHint = "Helps distinguish true line-of-sight gain from sudden doorway diffraction.",
                proposedBearingDeg = candidateBearing,
                rssiDeltaDb = deltaDb
            )
            CalibrationQuestionType.BODY_SHADOW_CONFIRM -> CalibrationPrompt(
                id = "prompt_$promptCounter",
                type = type,
                questionText = "Did the signal weaken when your body stood between the phone and that direction?",
                detailHint = "2.4/5 GHz signals attenuate 5–10 dB through the human body, revealing direction.",
                proposedBearingDeg = candidateBearing,
                rssiDeltaDb = deltaDb
            )
            CalibrationQuestionType.LOCK_NEW_HEADING_CONFIRM -> CalibrationPrompt(
                id = "prompt_$promptCounter",
                type = type,
                questionText = "Stronger signal gradient detected near $bearingLabel. Apply this updated heading to the radar?",
                detailHint = "Answering YES unlocks the initial angle and rotates target lock to $bearingLabel.",
                proposedBearingDeg = candidateBearing,
                rssiDeltaDb = deltaDb
            )
        }
    }

    private fun recordSectorSample(azimuthDeg: Float, rssiDbm: Double) {
        val sectorSize = 360f / SECTOR_COUNT
        val idx = ((normalizeDegrees(azimuthDeg) / sectorSize).toInt()).coerceIn(0, SECTOR_COUNT - 1)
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
        if (spread < 2.0) return Triple(covered, spread, null)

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

        val angleDeg = normalizeDegrees(Math.toDegrees(atan2(sinSum, cosSum)).toFloat())
        return Triple(covered, spread, angleDeg)
    }

    private fun resetBuffers() {
        sectorRssiSum.fill(0.0)
        sectorCounts.fill(0)
        observedMotionSamples = 0
        motionVectorSin = 0.0
        motionVectorCos = 0.0
        motionVoteCount = 0
        spatialAnchors.clear()
        trailPoints.clear()
        userYnScore = 0
        obstructionPenaltyActive = false
        lastPromptType = null
        rssiSum = 0.0
        lastLoggedSectorMilestone = 1
        lastLoggedMotionVotes = 0
        lastLoggedTrilatMilestone = false
        lastLoggedTurnMilestone = false
        lastSampleChartMs = 0L
    }

    companion object {
        private const val SECTOR_COUNT = 12

        fun pathLossParameters(
            type: SignalType,
            frequencyMhz: Int? = null,
            advertisedTxPowerDbm: Int? = null,
            customTxPower1m: Double? = null
        ): Pair<Double, Double> {
            val (defaultTx, defaultN) = when (type) {
                SignalType.WIFI -> {
                    if ((frequencyMhz ?: 2437) >= 4900) -48.0 to 2.5 else -44.0 to 2.3
                }
                SignalType.BLE -> {
                    // Android ScanRecord.txPowerLevel is TX power at 0m (typically ~41 dB above 1m RSSI)
                    val calibrated1m = advertisedTxPowerDbm?.let { (it - 41.0).coerceIn(-75.0, -40.0) } ?: -59.0
                    calibrated1m to 2.4
                }
                SignalType.CLASSIC_BT -> -55.0 to 2.4
            }
            return (customTxPower1m ?: defaultTx) to defaultN
        }

        fun estimateDistanceMeters(
            rssiDbm: Double,
            type: SignalType,
            frequencyMhz: Int? = null,
            advertisedTxPowerDbm: Int? = null,
            customTxPower1m: Double? = null
        ): Double {
            val (txPower1m, pathLossN) = pathLossParameters(type, frequencyMhz, advertisedTxPowerDbm, customTxPower1m)
            val exponent = (txPower1m - rssiDbm) / (10.0 * pathLossN)
            return 10.0.pow(exponent).coerceIn(0.4, 85.0)
        }

        fun describeSignalIntel(signal: ScannedSignal, lockState: TargetLockState? = null): SignalIntelligenceProfile {
            val (txPower1m, pathLossN) = pathLossParameters(
                type = signal.type,
                frequencyMhz = signal.frequencyMhz,
                advertisedTxPowerDbm = signal.txPowerDbm,
                customTxPower1m = lockState?.customTxPower1m
            )
            val modelDesc = if (signal.rttDistanceMeters != null) {
                "802.11mc RTT Time-of-Flight active (±${String.format("%.1f", signal.rttStdDevMeters ?: 1.0)}m hardware std dev); RSSI fallback: Tx@1m=${String.format("%.1f", txPower1m)} dBm, n=$pathLossN"
            } else if (lockState?.customTxPower1m != null) {
                "User-calibrated Log-Distance model: Tx@1m = ${String.format("%.1f", txPower1m)} dBm, indoor attenuation n = $pathLossN"
            } else if (signal.txPowerDbm != null) {
                "Calibrated from broadcast TX power (${signal.txPowerDbm} dBm → Tx@1m=${txPower1m.roundToInt()} dBm, n=$pathLossN)"
            } else {
                "Kalman-filtered Log-Distance model: Tx@1m = ${txPower1m.roundToInt()} dBm, indoor attenuation n = $pathLossN"
            }

            val accuracyPart = lockState?.let { st ->
                val turnAdvice = when {
                    st.target.rttDistanceMeters != null -> "Hardware 802.11mc RTT ranging active — distance accuracy within ±${String.format("%.1f", st.estimatedAccuracyRadiusMeters)}m."
                    st.hasTurnDiversity -> "2D PDR L-turn baseline (${String.format("%.1f", st.spatialBaselineMeters)}m across ${st.anchorCount} anchors) yields ±${String.format("%.1f", st.estimatedAccuracyRadiusMeters)}m precision."
                    st.spatialBaselineMeters >= 1.8 -> "Linear walk (${String.format("%.1f", st.spatialBaselineMeters)}m) narrows range to ±${String.format("%.1f", st.estimatedAccuracyRadiusMeters)}m. Turn 90° and walk 3m to remove mirror ambiguity."
                    else -> "Range-only accuracy is ±${String.format("%.1f", st.estimatedAccuracyRadiusMeters)}m. Walk 3–5m and make a 90° L-turn to triangulate true 2D position."
                }
                "${st.rangingMethodLabel}: $turnAdvice"
            } ?: "Estimated range ~${String.format("%.1f", signal.estimatedDistanceMeters)}m."

            return when (signal.type) {
                SignalType.WIFI -> {
                    val isHidden = signal.name == "<Hidden SSID>"
                    val isVirtualMac = signal.macAddressType.contains("Locally Administered")
                    val vendorStr = signal.ouiVendor
                        ?: signal.decodedManufacturerHint
                        ?: if (isVirtualMac) "Virtual / Randomized AP MAC" else "Unregistered OUI (${signal.bssidOrMac.take(8)})"
                    val channelNote = when {
                        signal.frequencyMhz == null -> ""
                        signal.frequencyMhz >= 5925 -> "6 GHz Wi-Fi 6E/7 clean spectrum (short range, low wall penetration)."
                        signal.frequencyMhz in 5260..5720 -> "5 GHz DFS channel (enterprise/high-capacity band; radar-avoidance capable)."
                        signal.frequencyMhz >= 5180 -> "5 GHz UNII band (high bandwidth, moderate wall attenuation)."
                        signal.channelNumber in listOf(1, 6, 11) -> "2.4 GHz non-overlapping channel ${signal.channelNumber} (standard long-range infrastructure)."
                        else -> "2.4 GHz overlapping channel ${signal.channelNumber ?: "?"} (long wall penetration, higher congestion risk)."
                    }
                    val widthRole = when (signal.channelWidthLabel) {
                        "160 MHz", "320 MHz" -> "Ultra-wide ${signal.channelWidthLabel} channel typical of modern Wi-Fi 6/7 primary routers."
                        "80 MHz" -> "Wide 80 MHz channel typical of residential/office main access points."
                        "20 MHz" -> "Narrow 20 MHz channel often used by IoT gateways, hotspots, or dense enterprise deployments."
                        else -> ""
                    }

                    val classification = buildString {
                        append(signal.wifiStandardLabel ?: "802.11 Wireless AP")
                        append(" • ${signal.bandLabel}")
                        (signal.ouiVendor ?: signal.decodedManufacturerHint)?.let { append(" • $it") }
                    }
                    val hardwareId = buildString {
                        append(vendorStr)
                        signal.decodedApOrDeviceNameHint?.let { append(" • Name: $it") }
                        append(" • ${signal.bandLabel}${signal.channelNumber?.let { " Ch $it" } ?: ""}${signal.channelWidthLabel?.let { " ($it)" } ?: ""}")
                    }

                    val intent = buildString {
                        if (isHidden) {
                            append("Stealth / Hidden-SSID Infrastructure Access Point: transmitting 802.11 beacon frames with SSID omitted to stay concealed from casual scans while serving pre-configured clients via BSSID ${signal.bssidOrMac}. ")
                        } else if (isVirtualMac && (signal.name.contains("iPhone", ignoreCase = true) || signal.name.contains("Pixel", ignoreCase = true) || signal.name.contains("Galaxy", ignoreCase = true) || signal.name.contains("Hotspot", ignoreCase = true))) {
                            append("Mobile Personal Hotspot (\"${signal.name}\"): temporary tethered AP sharing cellular uplink over a locally administered MAC. ")
                        } else {
                            append("Infrastructure Wireless Access Point (\"${signal.name}\"): broadcasting continuous 802.11 management beacons to advertise network presence, client association, and BSS roaming. ")
                        }
                        if (signal.decodedManufacturerHint != null || signal.decodedApOrDeviceNameHint != null) {
                            append("IE Blob Revealed: ")
                            signal.decodedManufacturerHint?.let { append("Mfg/Model [$it]. ") }
                            signal.decodedApOrDeviceNameHint?.let { append("AP/Device Name [$it]. ") }
                        }
                        if (signal.decodedBase64Payloads.isNotEmpty()) {
                            append("Base64 payload decoded: ${signal.decodedBase64Payloads.joinToString("; ")}. ")
                        }
                        if (channelNote.isNotEmpty()) append("$channelNote ")
                        if (widthRole.isNotEmpty()) append(widthRole)
                    }

                    val securityNote = buildString {
                        append("Auth: ${signal.detailLabel}. ")
                        if (signal.detailLabel == "Open") append("Unencrypted traffic risk (open BSS). ")
                        if (isVirtualMac) append("Locally administered BSSID suggests virtual/guest SSID, mesh backhaul, or mobile hotspot. ")
                        if (signal.isRttCapable) append("Supports 802.11mc Fine Timing Measurement (Wi-Fi RTT). ")
                        if (signal.serviceLabels.contains("Passpoint")) append("Hotspot 2.0 / Passpoint enabled.")
                    }.trim()

                    val facts = buildList {
                        add("SSID" to signal.name)
                        add("BSSID / AP MAC" to signal.bssidOrMac)
                        add("Hardware / OUI Vendor" to vendorStr)
                        signal.decodedManufacturerHint?.let { add("IE Vendor / WPS Mfg" to it) }
                        signal.decodedApOrDeviceNameHint?.let { add("IE AP / Device Name" to it) }
                        add("MAC Address Type" to signal.macAddressType)
                        val radioSpec = buildString {
                            append(signal.bandLabel)
                            signal.frequencyMhz?.let { append(" ($it MHz)") }
                            signal.channelNumber?.let { append(" • Ch $it") }
                            signal.channelWidthLabel?.let { append(" • $it") }
                        }
                        add("Spectrum & Channel" to radioSpec)
                        signal.wifiStandardLabel?.let { add("Wi-Fi Standard" to it) }
                        add("Security" to signal.detailLabel)
                        signal.capabilitiesRaw?.let { add("Raw Capabilities" to it) }
                        if (signal.serviceLabels.isNotEmpty()) {
                            add("Extended Features" to signal.serviceLabels.joinToString(", "))
                        }
                        if (signal.decodedAsciiStrings.isNotEmpty()) {
                            add("Decoded Blob ASCII" to signal.decodedAsciiStrings.joinToString(" | "))
                        }
                        if (signal.decodedBase64Payloads.isNotEmpty()) {
                            add("Base64 → ASCII" to signal.decodedBase64Payloads.joinToString(" | "))
                        }
                        signal.rawBlobBase64?.let {
                            add("Vendor IE Blob (Base64)" to it.take(72) + if (it.length > 72) "…" else "")
                        }
                        add("Observed Sweeps" to "${signal.observationCount} scan(s)")
                    }
                    SignalIntelligenceProfile(classification, hardwareId, intent, securityNote, accuracyPart, facts, modelDesc)
                }

                SignalType.BLE -> {
                    val connectable = signal.isConnectable == true
                    val vendorStr = signal.manufacturerLabel ?: signal.decodedManufacturerHint ?: signal.ouiVendor ?: "Unspecified BLE Silicon"
                    val classification = buildString {
                        append("Bluetooth Low Energy (2.4 GHz ISM)")
                        (signal.manufacturerLabel ?: signal.decodedManufacturerHint)?.let { append(" • $it") }
                    }
                    val hardwareId = buildString {
                        append(vendorStr)
                        signal.blePayloadHint?.let { append(" • $it") }
                    }

                    val intent = buildString {
                        if (signal.blePayloadHint != null) {
                            append("Decoded Frame — ${signal.blePayloadHint}: ")
                        }
                        if (connectable) {
                            append("Connectable BLE Peripheral actively advertising GATT services so host devices can establish a low-energy link, pair, or read/write sensor characteristics.")
                        } else {
                            append("Non-Connectable BLE Beacon / Broadcaster emitting periodic unidirectional advertisement packets for proximity detection, Find-My/location relaying, or telemetry broadcast.")
                        }
                        if (signal.decodedBase64Payloads.isNotEmpty()) {
                            append(" Base64 payload decoded: ${signal.decodedBase64Payloads.joinToString("; ")}.")
                        }
                        if (signal.serviceLabels.isNotEmpty()) {
                            append(" Advertised GATT/Beacon profiles: ${signal.serviceLabels.joinToString(", ")}.")
                        }
                    }

                    val securityNote = buildString {
                        append("Address Mode: ${signal.macAddressType}. ")
                        if (signal.macAddressType.contains("Resolvable") || signal.macAddressType.contains("Random")) {
                            append("Rotates/randomizes MAC address to prevent passive third-party tracking. ")
                        } else {
                            append("Static/Public MAC stays persistent across scans. ")
                        }
                        append(if (connectable) "Accepts incoming BLE GATT connections." else "Read-only broadcast; rejects connections.")
                    }

                    val facts = buildList {
                        add("Advertised Name" to signal.name)
                        add("BLE MAC Address" to signal.bssidOrMac)
                        add("Manufacturer / Vendor" to vendorStr)
                        signal.blePayloadHint?.let { add("Decoded Payload" to it) }
                        if (signal.decodedAsciiStrings.isNotEmpty()) {
                            add("Decoded Blob ASCII" to signal.decodedAsciiStrings.joinToString(" | "))
                        }
                        if (signal.decodedBase64Payloads.isNotEmpty()) {
                            add("Base64 → ASCII" to signal.decodedBase64Payloads.joinToString(" | "))
                        }
                        signal.rawBlobBase64?.let {
                            add("Raw AD Blob (Base64)" to it.take(72) + if (it.length > 72) "…" else "")
                        }
                        add("Address Privacy Type" to signal.macAddressType)
                        add("Advertising Mode" to if (connectable) "Connectable (ADV_IND)" else "Broadcast Only (Beacon)")
                        if (signal.serviceLabels.isNotEmpty()) {
                            add("Service UUIDs" to signal.serviceLabels.joinToString(", "))
                        }
                        signal.txPowerDbm?.let { add("Advertised TX Power" to "$it dBm (0m ref)") }
                        signal.deviceClassLabel?.let { add("Device Class" to it) }
                        add("Packets Captured" to "${signal.observationCount} packet(s)")
                    }
                    SignalIntelligenceProfile(classification, hardwareId, intent, securityNote, accuracyPart, facts, modelDesc)
                }

                SignalType.CLASSIC_BT -> {
                    val vendorStr = signal.ouiVendor ?: "Hardware Vendor (${signal.bssidOrMac.take(8)})"
                    val classification = buildString {
                        append("Classic Bluetooth BR/EDR")
                        signal.deviceClassLabel?.let { append(" • $it") }
                    }
                    val hardwareId = "$vendorStr${signal.deviceClassLabel?.let { " • $it" } ?: ""}"
                    val intent = "Discoverable Classic Bluetooth Radio (${signal.detailLabel}): responding to inquiry pages for high-bandwidth streaming (A2DP audio, HFP voice, or RFCOMM serial) or active pairing."
                    val securityNote = "Bond State: ${signal.detailLabel}. Uses fixed hardware Bluetooth MAC (${signal.macAddressType})."
                    val facts = buildList {
                        add("Device Name" to signal.name)
                        add("Bluetooth MAC" to signal.bssidOrMac)
                        add("Hardware / OUI Vendor" to vendorStr)
                        add("MAC Type" to signal.macAddressType)
                        add("Bond State" to signal.detailLabel)
                        signal.deviceClassLabel?.let { add("Major Device Class" to it) }
                        add("Inquiry Hits" to "${signal.observationCount}")
                    }
                    SignalIntelligenceProfile(classification, hardwareId, intent, securityNote, accuracyPart, facts, modelDesc)
                }
            }
        }

        fun normalizeDegrees(deg: Float): Float {
            var res = deg % 360f
            if (res < 0f) res += 360f
            return res
        }

        fun compassCardinal(deg: Float): String {
            val dirs = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
            val index = ((normalizeDegrees(deg) + 22.5f) / 45f).toInt() % 8
            return dirs[index]
        }

        fun bodyRelativeCardinal(deg: Float): String {
            val dirs = listOf("FWD", "FWD-R", "RIGHT", "BACK-R", "BACK", "BACK-L", "LEFT", "FWD-L")
            val index = ((normalizeDegrees(deg) + 22.5f) / 45f).toInt() % 8
            return dirs[index]
        }

        fun directionLabel(deg: Float, mode: HeadingSourceMode): String {
            return if (mode == HeadingSourceMode.MAGNETIC_COMPASS) {
                compassCardinal(deg)
            } else {
                bodyRelativeCardinal(deg)
            }
        }
    }
}
