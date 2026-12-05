package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.engine.RssiNavigationEngine
import com.example.model.HistoryCategory
import com.example.model.SignalSamplePoint
import com.example.model.TargetLockState
import com.example.model.TrackingHistoryEntry
import com.example.ui.theme.RadarCyan
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WeakCoral
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SignalDossierSection(
    lockState: TargetLockState,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SignalHistoryChartCard(lockState = lockState)
        SignalIntelligenceCard(lockState = lockState)
        ReasoningHistoryCard(lockState = lockState)
    }
}

@Composable
private fun SignalHistoryChartCard(lockState: TargetLockState) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("signal_history_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Analytics,
                        contentDescription = null,
                        tint = RadarCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "SIGNAL & RANGE HISTORY",
                        style = MaterialTheme.typography.labelLarge,
                        color = RadarCyan
                    )
                }
                Text(
                    text = "${lockState.sampleCount} samples",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            RssiTrendSparkline(
                samples = lockState.sampleHistory,
                baselineRssi = lockState.baselineRssiDbm,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MiniStatBox(
                    label = "MIN / MAX RSSI",
                    value = "${lockState.minRssiDbm} / ${lockState.maxRssiDbm} dBm",
                    modifier = Modifier.weight(1f)
                )
                MiniStatBox(
                    label = "AVG RSSI",
                    value = "${String.format("%.1f", lockState.avgRssiDbm)} dBm",
                    modifier = Modifier.weight(1f)
                )
                MiniStatBox(
                    label = "RANGE SPAN",
                    value = "${String.format("%.1f", lockState.minDistanceMeters)}–${String.format("%.1f", lockState.maxDistanceMeters)} m",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun RssiTrendSparkline(
    samples: List<SignalSamplePoint>,
    baselineRssi: Double,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.background
    ) {
        if (samples.size < 2) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "Collecting RSSI timeline samples…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp)
            ) {
                val minDb = -98f
                val maxDb = -32f
                val dbSpan = (maxDb - minDb)

                fun yForRssi(db: Double): Float {
                    val norm = ((db.toFloat() - minDb) / dbSpan).coerceIn(0f, 1f)
                    return size.height * (1f - norm)
                }

                // Baseline dashed reference line
                val baseY = yForRssi(baselineRssi)
                drawLine(
                    color = WarningAmber.copy(alpha = 0.5f),
                    start = Offset(0f, baseY),
                    end = Offset(size.width, baseY),
                    strokeWidth = 2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                )

                val linePath = Path()
                val fillPath = Path()
                val stepX = size.width / (samples.size - 1).coerceAtLeast(1)

                samples.forEachIndexed { index, point ->
                    val x = index * stepX
                    val y = yForRssi(point.smoothedRssiDbm)
                    if (index == 0) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, size.height)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    if (index == samples.lastIndex) {
                        fillPath.lineTo(x, size.height)
                        fillPath.close()
                    }
                }

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            RadarCyan.copy(alpha = 0.28f),
                            Color.Transparent
                        )
                    )
                )
                drawPath(
                    path = linePath,
                    color = RadarCyan,
                    style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                val lastX = (samples.size - 1) * stepX
                val lastY = yForRssi(samples.last().smoothedRssiDbm)
                drawCircle(
                    color = SignalEmerald,
                    radius = 6f,
                    center = Offset(lastX, lastY)
                )
            }
        }
    }
}

@Composable
private fun MiniStatBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SignalIntelligenceCard(lockState: TargetLockState) {
    val intel = remember(
        lockState.target,
        lockState.rangingMethodLabel,
        lockState.estimatedAccuracyRadiusMeters,
        lockState.spatialBaselineMeters,
        lockState.hasTurnDiversity,
        lockState.customTxPower1m,
        lockState.target.decodedAsciiStrings,
        lockState.target.decodedBase64Payloads,
        lockState.target.rawBlobBase64
    ) {
        RssiNavigationEngine.describeSignalIntel(lockState.target, lockState)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("signal_intel_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = SignalEmerald,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "EXECUTIVE SIGNAL SUMMARY & INTENT",
                    style = MaterialTheme.typography.labelLarge,
                    color = SignalEmerald
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = intel.primaryClassification,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = intel.hardwareIdentity,
                style = MaterialTheme.typography.labelMedium,
                color = RadarCyan
            )

            Spacer(modifier = Modifier.height(10.dp))

            SummaryCalloutBox(
                title = "SIGNAL INTENT & BEHAVIOR",
                body = intel.inferredIntent,
                accent = SignalEmerald
            )

            Spacer(modifier = Modifier.height(8.dp))

            SummaryCalloutBox(
                title = "LOCALIZATION PRECISION & NEXT STEP",
                body = intel.locationAccuracySummary,
                accent = RadarCyan
            )

            Spacer(modifier = Modifier.height(8.dp))

            SummaryCalloutBox(
                title = "SECURITY & PRIVACY POSTURE",
                body = intel.securityAndPrivacyNote,
                accent = WarningAmber
            )

            val sig = lockState.target
            if (sig.decodedAsciiStrings.isNotEmpty() || sig.decodedBase64Payloads.isNotEmpty() || sig.rawBlobBase64 != null) {
                Spacer(modifier = Modifier.height(8.dp))
                val blobBody = buildString {
                    if (sig.decodedAsciiStrings.isNotEmpty()) {
                        append("ASCII Strings: ${sig.decodedAsciiStrings.joinToString(" • ")}")
                    }
                    if (sig.decodedBase64Payloads.isNotEmpty()) {
                        if (isNotEmpty()) append("\n")
                        append("Base64 Decoded: ${sig.decodedBase64Payloads.joinToString(" • ")}")
                    }
                    sig.rawBlobBase64?.let { rawB64 ->
                        if (isNotEmpty()) append("\n")
                        append("Raw Payload (Base64): ${rawB64.take(96)}${if (rawB64.length > 96) "…" else ""}")
                    }
                }
                SummaryCalloutBox(
                    title = "RF BLOB ASCII & BASE64 DECODER",
                    body = blobBody,
                    accent = RadarCyan
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "OBSERVED RADIO TELEMETRY",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))

            intel.technicalFacts.forEachIndexed { idx, (key, value) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = key,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(0.38f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = value,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(0.62f)
                    )
                }
                if (idx < intel.technicalFacts.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = intel.pathLossModelDescription,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SummaryCalloutBox(
    title: String,
    body: String,
    accent: Color
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = accent.copy(alpha = 0.09f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.28f))
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = accent
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun ReasoningHistoryCard(lockState: TargetLockState) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("reasoning_history_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Psychology,
                    contentDescription = null,
                    tint = WarningAmber,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "ENGINE REASONING & DECISION LOG",
                    style = MaterialTheme.typography.labelLarge,
                    color = WarningAmber
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(
                        text = "CURRENT TRACKING REASONING",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarCyan
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = lockState.currentReasoningSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "TRACKED EVENT TIMELINE (${lockState.reasoningHistory.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            lockState.reasoningHistory.take(15).forEachIndexed { idx, entry ->
                HistoryTimelineRow(entry = entry)
                if (idx < minOf(lockState.reasoningHistory.size, 15) - 1) {
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun HistoryTimelineRow(entry: TrackingHistoryEntry) {
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val timeStr = remember(entry.timestampMs) { timeFormat.format(Date(entry.timestampMs)) }
    val (badgeLabel, badgeColor) = when (entry.category) {
        HistoryCategory.LOCK -> "LOCK" to RadarCyan
        HistoryCategory.RSSI_SHIFT -> "RSSI Δ" to WarningAmber
        HistoryCategory.SENSOR_EVIDENCE -> "SENSOR" to RadarCyan
        HistoryCategory.YN_CALIBRATION -> "Y/N CAL" to SignalEmerald
        HistoryCategory.HEADING_DECISION -> "HEADING" to SignalEmerald
        HistoryCategory.REF_CALIBRATION -> "REF CAL" to RadarCyan
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f))
            .padding(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 4.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(badgeColor)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = badgeColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
                Text(
                    text = "$timeStr • ${entry.confidenceAtEvent}% conf",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = entry.reasoning,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
