package com.example.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import com.example.engine.RssiNavigationEngine
import com.example.engine.SignalAwarenessTracker
import com.example.model.HeadingSourceMode
import com.example.model.ScannedSignal
import com.example.model.SignalMobilityStatus
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RadarCyan
import com.example.ui.theme.RadarSurface
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WeakCoral
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private data class PlottedBlip(
    val signal: ScannedSignal,
    val position: Offset,
    val screenAngleDeg: Float,
    val radiusPx: Float
)

@Composable
fun OverviewRadarCanvas(
    signals: List<ScannedSignal>,
    maxRangeMeters: Float,
    userAzimuthDeg: Float,
    isHeadingUp: Boolean,
    headingSourceMode: HeadingSourceMode,
    lockedSignalId: String?,
    selectedSignalId: String?,
    onSignalSelected: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "overview_radar_sweep")
    val sweepAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "overview_sweep_angle"
    )
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.7f,
        targetValue = 1.55f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "overview_pulse"
    )

    val ringPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textSize = 24f
            typeface = Typeface.MONOSPACE
            color = TextSecondary.toArgb()
        }
    }
    val cardinalPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textSize = 28f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            color = RadarCyan.toArgb()
        }
    }
    val labelPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textSize = 23f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            color = TextPrimary.toArgb()
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .pointerInput(signals, maxRangeMeters, userAzimuthDeg, isHeadingUp) {
                detectTapGestures { tapOffset ->
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val maxRadius = min(cx, cy) * 0.86f
                    val blips = computeBlips(
                        signals = signals,
                        cx = cx,
                        cy = cy,
                        maxRadius = maxRadius,
                        maxRangeMeters = maxRangeMeters,
                        userAzimuthDeg = userAzimuthDeg,
                        isHeadingUp = isHeadingUp
                    )
                    var closestId: String? = null
                    var bestDist = 64f
                    for (blip in blips) {
                        val d = hypot(
                            (tapOffset.x - blip.position.x).toDouble(),
                            (tapOffset.y - blip.position.y).toDouble()
                        ).toFloat()
                        if (d < bestDist) {
                            bestDist = d
                            closestId = blip.signal.id
                        }
                    }
                    if (closestId != null) {
                        onSignalSelected(closestId)
                    }
                }
            }
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxRadius = min(cx, cy) * 0.86f
        val center = Offset(cx, cy)

        // Radar glass backdrop
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(RadarSurface, ObsidianBg),
                center = center,
                radius = maxRadius * 1.12f
            ),
            radius = maxRadius * 1.05f,
            center = center
        )

        // Concentric range rings
        val ringFractions = listOf(0.25f, 0.50f, 0.75f, 1.0f)
        ringFractions.forEach { frac ->
            val r = maxRadius * frac
            drawCircle(
                color = RadarCyan.copy(alpha = if (frac == 1.0f) 0.42f else 0.16f),
                radius = r,
                center = center,
                style = Stroke(width = if (frac == 1.0f) 2.5f else 1.4f)
            )
            val rangeVal = (maxRangeMeters * frac).roundToInt()
            drawContext.canvas.nativeCanvas.drawText(
                "${rangeVal}m",
                cx + 6f,
                cy - r + 22f,
                ringPaint
            )
        }

        // Crosshair axes
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)
        drawLine(
            color = RadarCyan.copy(alpha = 0.16f),
            start = Offset(cx - maxRadius, cy),
            end = Offset(cx + maxRadius, cy),
            strokeWidth = 1.4f,
            pathEffect = dashEffect
        )
        drawLine(
            color = RadarCyan.copy(alpha = 0.16f),
            start = Offset(cx, cy - maxRadius),
            end = Offset(cx, cy + maxRadius),
            strokeWidth = 1.4f,
            pathEffect = dashEffect
        )

        // Compass / Relative degree ticks
        val compassRotationOffset = if (isHeadingUp) -userAzimuthDeg else 0f
        for (deg in 0 until 360 step 15) {
            val screenDeg = deg + compassRotationOffset
            val rad = (screenDeg - 90.0) * PI / 180.0
            val isMajor = deg % 90 == 0
            val innerR = maxRadius * (if (isMajor) 0.92f else 0.96f)
            drawLine(
                color = RadarCyan.copy(alpha = if (isMajor) 0.65f else 0.28f),
                start = Offset(cx + (cos(rad) * innerR).toFloat(), cy + (sin(rad) * innerR).toFloat()),
                end = Offset(cx + (cos(rad) * maxRadius).toFloat(), cy + (sin(rad) * maxRadius).toFloat()),
                strokeWidth = if (isMajor) 2.8f else 1.4f
            )
            if (isMajor) {
                val label = if (headingSourceMode == HeadingSourceMode.MAGNETIC_COMPASS) {
                    when (deg) {
                        0 -> "N"
                        90 -> "E"
                        180 -> "S"
                        else -> "W"
                    }
                } else {
                    when (deg) {
                        0 -> "FWD"
                        90 -> "R"
                        180 -> "BACK"
                        else -> "L"
                    }
                }
                val labelR = maxRadius * 1.09f
                cardinalPaint.color = if (deg == 0) SignalEmerald.toArgb() else RadarCyan.toArgb()
                drawContext.canvas.nativeCanvas.drawText(
                    label,
                    cx + (cos(rad) * labelR).toFloat(),
                    cy + (sin(rad) * labelR).toFloat() + 9f,
                    cardinalPaint
                )
            }
        }

        // Rotating sweep beam
        drawArc(
            brush = Brush.sweepGradient(
                0.0f to Color.Transparent,
                0.86f to Color.Transparent,
                0.96f to RadarCyan.copy(alpha = 0.12f),
                1.0f to RadarCyan.copy(alpha = 0.28f),
                center = center
            ),
            startAngle = sweepAngle - 90f,
            sweepAngle = 50f,
            useCenter = true,
            topLeft = Offset(cx - maxRadius, cy - maxRadius),
            size = Size(maxRadius * 2f, maxRadius * 2f)
        )

        val blips = computeBlips(
            signals = signals,
            cx = cx,
            cy = cy,
            maxRadius = maxRadius,
            maxRangeMeters = maxRangeMeters,
            userAzimuthDeg = userAzimuthDeg,
            isHeadingUp = isHeadingUp
        )

        // Draw uncertainty arcs first so markers render cleanly on top
        val arcDash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
        for (blip in blips) {
            val sig = blip.signal
            if (!sig.bearingResolved) {
                val arcAlpha = if (sig.isCurrentlyPresent) 0.30f else 0.16f
                val baseColor = mobilityColor(sig)
                drawArc(
                    color = baseColor.copy(alpha = arcAlpha),
                    startAngle = blip.screenAngleDeg - 90f - 16f,
                    sweepAngle = 32f,
                    useCenter = false,
                    topLeft = Offset(cx - blip.radiusPx, cy - blip.radiusPx),
                    size = Size(blip.radiusPx * 2f, blip.radiusPx * 2f),
                    style = Stroke(width = 1.6f, pathEffect = arcDash)
                )
            }
        }

        // Draw markers
        val dashedDiamondStroke = Stroke(width = 2.4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f), 0f))
        for (blip in blips) {
            val sig = blip.signal
            val isLocked = sig.id == lockedSignalId
            val isSelected = sig.id == selectedSignalId
            val baseColor = mobilityColor(sig)
            val markerAlpha = when {
                isLocked || isSelected -> 1f
                sig.isCurrentlyPresent -> 0.92f
                sig.isSavedFromPriorSession -> 0.68f
                else -> 0.45f
            }

            if (isLocked) {
                drawLine(
                    color = SignalEmerald.copy(alpha = 0.55f),
                    start = center,
                    end = blip.position,
                    strokeWidth = 2.4f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                )
                drawCircle(
                    color = SignalEmerald.copy(alpha = (1.55f - pulseScale).coerceIn(0.15f, 0.7f)),
                    radius = 15f * pulseScale,
                    center = blip.position,
                    style = Stroke(width = 2.6f)
                )
            }

            if (isSelected) {
                drawCircle(
                    color = RadarCyan.copy(alpha = 0.9f),
                    radius = 19f,
                    center = blip.position,
                    style = Stroke(width = 2.5f)
                )
            }

            // Directional tick when bearing is resolved
            if (sig.bearingResolved) {
                val rad = (blip.screenAngleDeg - 90.0) * PI / 180.0
                val inner = Offset(
                    blip.position.x - (cos(rad) * 14f).toFloat(),
                    blip.position.y - (sin(rad) * 14f).toFloat()
                )
                drawLine(
                    color = baseColor.copy(alpha = markerAlpha * 0.85f),
                    start = blip.position,
                    end = inner,
                    strokeWidth = 2.2f,
                    cap = StrokeCap.Round
                )
            }

            when (sig.mobilityStatus) {
                SignalMobilityStatus.STATIC -> {
                    val r = if (isLocked || isSelected) 11.5f else 9.5f
                    val diamond = Path().apply {
                        moveTo(blip.position.x, blip.position.y - r)
                        lineTo(blip.position.x + r, blip.position.y)
                        lineTo(blip.position.x, blip.position.y + r)
                        lineTo(blip.position.x - r, blip.position.y)
                        close()
                    }
                    if (sig.isSavedFromPriorSession && !sig.isCurrentlyPresent) {
                        drawPath(
                            path = diamond,
                            color = baseColor.copy(alpha = 0.18f)
                        )
                        drawPath(
                            path = diamond,
                            color = baseColor.copy(alpha = markerAlpha),
                            style = dashedDiamondStroke
                        )
                    } else {
                        drawPath(
                            path = diamond,
                            color = baseColor.copy(alpha = markerAlpha)
                        )
                        drawPath(
                            path = diamond,
                            color = ObsidianBg,
                            style = Stroke(width = 1.4f)
                        )
                    }
                }

                SignalMobilityStatus.TRANSIENT -> {
                    val r = if (isLocked || isSelected) 12f else 10f
                    val tri = Path().apply {
                        moveTo(blip.position.x, blip.position.y - r)
                        lineTo(blip.position.x + r * 0.92f, blip.position.y + r * 0.78f)
                        lineTo(blip.position.x - r * 0.92f, blip.position.y + r * 0.78f)
                        close()
                    }
                    drawPath(
                        path = tri,
                        color = baseColor.copy(alpha = markerAlpha)
                    )
                    drawPath(
                        path = tri,
                        color = ObsidianBg,
                        style = Stroke(width = 1.4f)
                    )
                }

                SignalMobilityStatus.OBSERVING -> {
                    val r = if (isLocked || isSelected) 9.5f else 7.5f
                    drawCircle(
                        color = baseColor.copy(alpha = markerAlpha),
                        radius = r,
                        center = blip.position
                    )
                    drawCircle(
                        color = ObsidianBg,
                        radius = 3f,
                        center = blip.position
                    )
                }
            }
        }

        // Smart prioritized non-overlapping labels
        val prioritized = buildList {
            blips.find { it.signal.id == lockedSignalId }?.let { add(it) }
            blips.find { it.signal.id == selectedSignalId && it.signal.id != lockedSignalId }?.let { add(it) }
            blips.filter { it.signal.id != lockedSignalId && it.signal.id != selectedSignalId }
                .take(6)
                .forEach { add(it) }
        }
        val placedLabels = mutableListOf<Offset>()
        for (blip in prioritized) {
            val sig = blip.signal
            val labelY = (blip.position.y + if (blip.position.y < cy) -18f else 28f)
                .coerceIn(cy - maxRadius * 0.88f, cy + maxRadius * 0.92f)
            val labelX = blip.position.x.coerceIn(cx - maxRadius * 0.72f, cx + maxRadius * 0.72f)
            val overlaps = placedLabels.any { prev ->
                abs(prev.x - labelX) < 115f && abs(prev.y - labelY) < 28f
            }
            if (overlaps && sig.id != lockedSignalId && sig.id != selectedSignalId) continue
            placedLabels += Offset(labelX, labelY)

            val shortName = sig.name.take(12)
            labelPaint.color = when {
                sig.id == lockedSignalId -> SignalEmerald.toArgb()
                sig.id == selectedSignalId -> RadarCyan.toArgb()
                sig.isCurrentlyPresent -> TextPrimary.toArgb()
                else -> TextSecondary.toArgb()
            }
            drawContext.canvas.nativeCanvas.drawText(
                shortName,
                labelX,
                labelY,
                labelPaint
            )
        }

        // User reticle at center
        val userFacingAngle = if (isHeadingUp) 0f else userAzimuthDeg
        drawArc(
            color = RadarCyan.copy(alpha = 0.25f),
            startAngle = userFacingAngle - 90f - 22f,
            sweepAngle = 44f,
            useCenter = true,
            topLeft = Offset(cx - 42f, cy - 42f),
            size = Size(84f, 84f)
        )
        drawCircle(
            color = RadarCyan.copy(alpha = 0.35f),
            radius = 18f,
            center = center,
            style = Stroke(width = 2.2f)
        )
        drawCircle(
            color = RadarCyan,
            radius = 8.5f,
            center = center
        )
        drawCircle(
            color = Color.White,
            radius = 3.5f,
            center = center
        )
    }
}

private fun computeBlips(
    signals: List<ScannedSignal>,
    cx: Float,
    cy: Float,
    maxRadius: Float,
    maxRangeMeters: Float,
    userAzimuthDeg: Float,
    isHeadingUp: Boolean
): List<PlottedBlip> {
    return signals.take(40).map { sig ->
        val normDist = (sig.estimatedDistanceMeters.toFloat() / maxRangeMeters).coerceIn(0.11f, 0.95f)
        val rPx = maxRadius * normDist
        val worldDeg = if (sig.bearingResolved && sig.estimatedBearingDeg != null) {
            sig.estimatedBearingDeg
        } else {
            SignalAwarenessTracker.deterministicRangeSlotDeg(sig.bssidOrMac)
        }
        val screenAngle = if (isHeadingUp) {
            RssiNavigationEngine.normalizeDegrees(worldDeg - userAzimuthDeg)
        } else {
            RssiNavigationEngine.normalizeDegrees(worldDeg)
        }
        val rad = (screenAngle - 90.0) * PI / 180.0
        val pos = Offset(
            cx + (cos(rad) * rPx).toFloat(),
            cy + (sin(rad) * rPx).toFloat()
        )
        PlottedBlip(
            signal = sig,
            position = pos,
            screenAngleDeg = screenAngle,
            radiusPx = rPx
        )
    }
}

private fun mobilityColor(signal: ScannedSignal): Color = when (signal.mobilityStatus) {
    SignalMobilityStatus.STATIC -> if (signal.isSavedFromPriorSession && !signal.isCurrentlyPresent) RadarCyan else SignalEmerald
    SignalMobilityStatus.TRANSIENT -> if (signal.rssiStdDevDb >= 5.0) WeakCoral else WarningAmber
    SignalMobilityStatus.OBSERVING -> RadarCyan.copy(alpha = 0.72f)
}
