package com.example.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.example.engine.RssiNavigationEngine
import com.example.model.HeadingLockStatus
import com.example.model.HeadingSourceMode
import com.example.model.TargetLockState
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RadarCyan
import com.example.ui.theme.RadarSurface
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun RadarCanvas(
    lockState: TargetLockState,
    userAzimuthDeg: Float,
    isHeadingUp: Boolean,
    headingSourceMode: HeadingSourceMode = HeadingSourceMode.MAGNETIC_COMPASS,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "radar_sweep")
    val sweepAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweep_angle"
    )

    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "blip_pulse"
    )

    val maxRangeMeters = remember(lockState.estimatedDistanceMeters) {
        when {
            lockState.estimatedDistanceMeters <= 8.0 -> 10f
            lockState.estimatedDistanceMeters <= 18.0 -> 20f
            lockState.estimatedDistanceMeters <= 36.0 -> 40f
            else -> 80f
        }
    }

    val normalizedDistance by animateFloatAsState(
        targetValue = (lockState.estimatedDistanceMeters.toFloat() / maxRangeMeters).coerceIn(0.12f, 0.92f),
        animationSpec = spring(stiffness = 220f),
        label = "target_distance"
    )

    // Relative screen angle for target: 0° = straight UP on canvas
    val rawScreenBearing = if (isHeadingUp) {
        RssiNavigationEngine.normalizeDegrees(lockState.activeDisplayedBearingDeg - userAzimuthDeg)
    } else {
        RssiNavigationEngine.normalizeDegrees(lockState.activeDisplayedBearingDeg)
    }

    val animatedScreenBearing by animateFloatAsState(
        targetValue = rawScreenBearing,
        animationSpec = spring(stiffness = 180f),
        label = "screen_bearing"
    )

    val isVerified = lockState.headingLockStatus == HeadingLockStatus.HEADING_VERIFIED
    val targetColor = if (isVerified) SignalEmerald else WarningAmber

    val ringPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textSize = 26f
            typeface = Typeface.MONOSPACE
            color = TextSecondary.toArgb()
        }
    }
    val cardinalPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textSize = 30f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            color = RadarCyan.toArgb()
        }
    }
    val labelPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxRadius = min(cx, cy) * 0.86f
        val center = Offset(cx, cy)

        // Deep radar glass backing
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(RadarSurface, ObsidianBg),
                center = center,
                radius = maxRadius * 1.12f
            ),
            radius = maxRadius * 1.05f,
            center = center
        )

        // Concentric distance rings (4 rings)
        val ringFractions = listOf(0.25f, 0.50f, 0.75f, 1.0f)
        ringFractions.forEach { frac ->
            val r = maxRadius * frac
            drawCircle(
                color = RadarCyan.copy(alpha = if (frac == 1.0f) 0.45f else 0.18f),
                radius = r,
                center = center,
                style = Stroke(width = if (frac == 1.0f) 2.5f else 1.5f)
            )
            val rangeVal = (maxRangeMeters * frac).roundToInt()
            drawContext.canvas.nativeCanvas.drawText(
                "${rangeVal}m",
                cx + 8f,
                cy - r + 24f,
                ringPaint
            )
        }

        // Crosshair axes
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)
        drawLine(
            color = RadarCyan.copy(alpha = 0.18f),
            start = Offset(cx - maxRadius, cy),
            end = Offset(cx + maxRadius, cy),
            strokeWidth = 1.5f,
            pathEffect = dashEffect
        )
        drawLine(
            color = RadarCyan.copy(alpha = 0.18f),
            start = Offset(cx, cy - maxRadius),
            end = Offset(cx, cy + maxRadius),
            strokeWidth = 1.5f,
            pathEffect = dashEffect
        )

        // Rotating degree ticks & N/E/S/W compass rose
        val compassRotationOffset = if (isHeadingUp) -userAzimuthDeg else 0f
        for (deg in 0 until 360 step 15) {
            val screenDeg = deg + compassRotationOffset
            val rad = (screenDeg - 90.0) * PI / 180.0
            val isMajor = deg % 90 == 0
            val innerR = maxRadius * (if (isMajor) 0.92f else 0.96f)
            val outerR = maxRadius * 1.0f
            drawLine(
                color = RadarCyan.copy(alpha = if (isMajor) 0.7f else 0.3f),
                start = Offset(
                    cx + (cos(rad) * innerR).toFloat(),
                    cy + (sin(rad) * innerR).toFloat()
                ),
                end = Offset(
                    cx + (cos(rad) * outerR).toFloat(),
                    cy + (sin(rad) * outerR).toFloat()
                ),
                strokeWidth = if (isMajor) 3f else 1.5f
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
                    cy + (sin(rad) * labelR).toFloat() + 10f,
                    cardinalPaint
                )
            }
        }

        // Radar Sweep Beam
        drawArc(
            brush = Brush.sweepGradient(
                0.0f to Color.Transparent,
                0.85f to Color.Transparent,
                0.96f to RadarCyan.copy(alpha = 0.14f),
                1.0f to RadarCyan.copy(alpha = 0.32f),
                center = center
            ),
            startAngle = sweepAngle - 90f,
            sweepAngle = 55f,
            useCenter = true,
            topLeft = Offset(cx - maxRadius, cy - maxRadius),
            size = Size(maxRadius * 2f, maxRadius * 2f)
        )

        // User's walked 2D PDR breadcrumb trail relative to current user position (center)
        if (lockState.userTrailPoints.size >= 2) {
            val (curX, curY) = lockState.currentUserRelXY
            val trailPointsScreen = lockState.userTrailPoints.map { (px, py) ->
                val dx = px - curX
                val dy = py - curY
                val worldDist = kotlin.math.hypot(dx, dy).toFloat()
                val worldAngle = RssiNavigationEngine.normalizeDegrees(
                    Math.toDegrees(atan2(dx, dy)).toFloat()
                )
                val screenAngle = if (isHeadingUp) {
                    RssiNavigationEngine.normalizeDegrees(worldAngle - userAzimuthDeg)
                } else {
                    worldAngle
                }
                val rad = (screenAngle - 90.0) * PI / 180.0
                val rPx = (worldDist / maxRangeMeters) * maxRadius
                Offset(
                    cx + (cos(rad) * rPx).toFloat(),
                    cy + (sin(rad) * rPx).toFloat()
                )
            }
            for (i in 0 until trailPointsScreen.lastIndex) {
                drawLine(
                    color = RadarCyan.copy(alpha = 0.45f),
                    start = trailPointsScreen[i],
                    end = trailPointsScreen[i + 1],
                    strokeWidth = 3f,
                    cap = StrokeCap.Round
                )
            }
            trailPointsScreen.forEach { pt ->
                drawCircle(
                    color = RadarCyan.copy(alpha = 0.6f),
                    radius = 3.5f,
                    center = pt
                )
            }
        }

        // Emerging candidate bearing ghost vector (only shown when calibrating and distinct from locked angle)
        val candidate = lockState.candidateBearingDeg
        if (!isVerified && candidate != null) {
            val candidateScreenDeg = if (isHeadingUp) {
                RssiNavigationEngine.normalizeDegrees(candidate - userAzimuthDeg)
            } else {
                candidate
            }
            val candRad = (candidateScreenDeg - 90.0) * PI / 180.0
            val candR = maxRadius * normalizedDistance
            val candPos = Offset(
                cx + (cos(candRad) * candR).toFloat(),
                cy + (sin(candRad) * candR).toFloat()
            )
            drawLine(
                color = RadarCyan.copy(alpha = 0.45f),
                start = center,
                end = candPos,
                strokeWidth = 2.5f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
            )
            drawCircle(
                color = RadarCyan.copy(alpha = 0.55f),
                radius = 9f,
                center = candPos,
                style = Stroke(width = 2.5f)
            )
        }

        // Active Target Uncertainty Sector Arc (wide when initial-locked, tight when verified)
        val arcHalfWidth = if (isVerified) 14f else 55f
        val targetRadius = maxRadius * normalizedDistance
        val targetScreenAngle = animatedScreenBearing
        drawArc(
            color = targetColor.copy(alpha = if (isVerified) 0.16f else 0.13f),
            startAngle = targetScreenAngle - 90f - arcHalfWidth,
            sweepAngle = arcHalfWidth * 2f,
            useCenter = true,
            topLeft = Offset(cx - targetRadius, cy - targetRadius),
            size = Size(targetRadius * 2f, targetRadius * 2f)
        )
        drawArc(
            color = targetColor.copy(alpha = if (isVerified) 0.55f else 0.45f),
            startAngle = targetScreenAngle - 90f - arcHalfWidth,
            sweepAngle = arcHalfWidth * 2f,
            useCenter = false,
            topLeft = Offset(cx - targetRadius, cy - targetRadius),
            size = Size(targetRadius * 2f, targetRadius * 2f),
            style = Stroke(width = 2.5f, cap = StrokeCap.Round)
        )

        // Target Blip Position
        val targetRad = (targetScreenAngle - 90.0) * PI / 180.0
        val targetPos = Offset(
            cx + (cos(targetRad) * targetRadius).toFloat(),
            cy + (sin(targetRad) * targetRadius).toFloat()
        )

        // Vector Line from User (Center) to Target
        drawLine(
            color = targetColor.copy(alpha = 0.72f),
            start = center,
            end = targetPos,
            strokeWidth = 3f,
            pathEffect = if (isVerified) null else PathEffect.dashPathEffect(floatArrayOf(14f, 8f), 0f)
        )

        // Accuracy uncertainty circle around target blip
        val accuracyPx = ((lockState.estimatedAccuracyRadiusMeters.toFloat() / maxRangeMeters) * maxRadius)
            .coerceIn(14f, maxRadius * 0.48f)
        drawCircle(
            color = targetColor.copy(alpha = 0.12f),
            radius = accuracyPx,
            center = targetPos
        )
        drawCircle(
            color = targetColor.copy(alpha = 0.38f),
            radius = accuracyPx,
            center = targetPos,
            style = Stroke(
                width = 2f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
            )
        )

        // Pulsing Target Ring + Core Blip
        drawCircle(
            color = targetColor.copy(alpha = (1.6f - pulseScale).coerceIn(0f, 0.7f)),
            radius = 16f * pulseScale,
            center = targetPos,
            style = Stroke(width = 3f)
        )
        drawCircle(
            color = targetColor,
            radius = 12f,
            center = targetPos
        )
        drawCircle(
            color = ObsidianBg,
            radius = 4.5f,
            center = targetPos
        )

        // Target Blip Label
        labelPaint.color = targetColor.toArgb()
        val blipTag = "${String.format("%.1f", lockState.estimatedDistanceMeters)}m • ${lockState.activeDisplayedBearingDeg.roundToInt()}°"
        val labelOffsetY = if (targetPos.y < cy) -26f else 38f
        drawContext.canvas.nativeCanvas.drawText(
            blipTag,
            targetPos.x.coerceIn(cx - maxRadius * 0.72f, cx + maxRadius * 0.72f),
            (targetPos.y + labelOffsetY).coerceIn(cy - maxRadius * 0.88f, cy + maxRadius * 0.92f),
            labelPaint
        )

        // User Reticle at Center (always anchored at center of radar)
        val userFacingAngle = if (isHeadingUp) 0f else userAzimuthDeg
        drawArc(
            color = RadarCyan.copy(alpha = 0.28f),
            startAngle = userFacingAngle - 90f - 22f,
            sweepAngle = 44f,
            useCenter = true,
            topLeft = Offset(cx - 46f, cy - 46f),
            size = Size(92f, 92f)
        )
        drawCircle(
            color = RadarCyan.copy(alpha = 0.35f),
            radius = 22f,
            center = center,
            style = Stroke(width = 2.5f)
        )
        drawCircle(
            color = RadarCyan,
            radius = 10f,
            center = center
        )
        drawCircle(
            color = Color.White,
            radius = 4f,
            center = center
        )
    }
}
