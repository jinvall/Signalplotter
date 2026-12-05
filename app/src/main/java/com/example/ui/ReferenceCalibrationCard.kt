package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.RssiCalibrationUiState
import com.example.model.TargetLockState
import com.example.ui.theme.RadarCyan
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.WarningAmber
import kotlin.math.abs

@Composable
fun ReferenceCalibrationCard(
    lockState: TargetLockState,
    calibrationState: RssiCalibrationUiState,
    onSelectDistance: (Double) -> Unit,
    onStartCalibration: () -> Unit,
    onCancelCalibration: () -> Unit,
    onClearCalibration: () -> Unit,
    modifier: Modifier = Modifier
) {
    val distances = listOf(0.5, 1.0, 2.0)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("reference_calibration_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (lockState.customTxPower1m != null) SignalEmerald.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Reference RSSI distance calibration",
                        tint = RadarCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "REFERENCE RSSI CALIBRATION",
                        style = MaterialTheme.typography.labelLarge,
                        color = RadarCyan
                    )
                }

                if (lockState.customTxPower1m != null) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = SignalEmerald.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = "Tx@1m ${String.format("%.1f", lockState.customTxPower1m)} dBm",
                            style = MaterialTheme.typography.labelSmall,
                            color = SignalEmerald,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Hold phone at a known distance from the transmitter to calibrate Tx@1m from real live packets. Avoid touching the antenna (< 0.2m) to prevent receiver saturation.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "KNOWN CALIBRATION DISTANCE",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                distances.forEach { dist ->
                    val selected = abs(calibrationState.selectedDistanceMeters - dist) < 0.05
                    val tagSuffix = dist.toString().replace(".", "_")
                    FilterChip(
                        selected = selected,
                        enabled = !calibrationState.isSampling,
                        onClick = { onSelectDistance(dist) },
                        label = {
                            Text(
                                text = "${String.format("%.1f", dist)} m",
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("cal_dist_${tagSuffix}m")
                    )
                }
            }

            if (calibrationState.isSampling) {
                Spacer(modifier = Modifier.height(10.dp))
                val progress = (calibrationState.elapsedSeconds.toFloat() / calibrationState.targetDurationSeconds.coerceAtLeast(1)).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = RadarCyan,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Sampling live packets: ${calibrationState.elapsedSeconds}s / ${calibrationState.targetDurationSeconds}s • ${calibrationState.collectedSampleCount} live packet(s)" +
                        (calibrationState.latestSampleRssi?.let { " (latest $it dBm)" } ?: ""),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = RadarCyan
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (calibrationState.isSampling) {
                    OutlinedButton(
                        onClick = onCancelCalibration,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("cancel_rssi_calibration_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cancel calibration",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("CANCEL SAMPLING", style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    Button(
                        onClick = onStartCalibration,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("start_rssi_calibration_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = "Start 5-second live RSSI calibration",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("CALIBRATE (5s)", style = MaterialTheme.typography.labelLarge)
                    }

                    if (lockState.customTxPower1m != null || calibrationState.savedCalibration != null) {
                        OutlinedButton(
                            onClick = onClearCalibration,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("clear_rssi_calibration_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.RestartAlt,
                                contentDescription = "Reset calibration to default",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("RESET", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }

            AnimatedVisibility(visible = calibrationState.feedbackMessage.isNotBlank()) {
                Column {
                    Spacer(modifier = Modifier.height(8.dp))
                    val isWarning = calibrationState.feedbackMessage.contains("No live RF packets", ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (isWarning) WarningAmber.copy(alpha = 0.14f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                            )
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = calibrationState.feedbackMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isWarning) WarningAmber else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
