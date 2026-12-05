package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompassCalibration
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.RssiNavigationEngine
import com.example.model.CalibrationPrompt
import com.example.model.HEADING_CONFIDENCE_THRESHOLD
import com.example.model.HeadingLockStatus
import com.example.model.HeadingSourceMode
import com.example.model.RssiCalibrationUiState
import com.example.model.SensorTelemetry
import com.example.model.TargetLockState
import com.example.ui.theme.RadarCyan
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WeakCoral
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun RadarScreen(
    lockState: TargetLockState,
    telemetry: SensorTelemetry,
    calibrationState: RssiCalibrationUiState,
    isHeadingUp: Boolean,
    onBackToSignals: () -> Unit,
    onUnlockTarget: () -> Unit,
    onToggleOrientation: () -> Unit,
    onAnswerQuestion: (Boolean) -> Unit,
    onRecenterBaseline: () -> Unit,
    onSetManualFacing: (Float) -> Unit,
    onSelectCalibrationDistance: (Double) -> Unit,
    onStartCalibration: () -> Unit,
    onCancelCalibration: () -> Unit,
    onClearCalibration: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showUnlockDialog by remember { mutableStateOf(false) }

    val effectiveAzimuth = if (telemetry.headingSourceMode == HeadingSourceMode.MANUAL_RELATIVE) {
        telemetry.manualFacingDeg
    } else {
        telemetry.azimuthDeg
    }
    val effectiveHeadingUp = if (telemetry.headingSourceMode == HeadingSourceMode.MAGNETIC_COMPASS) {
        isHeadingUp
    } else {
        true
    }

    if (showUnlockDialog) {
        AlertDialog(
            onDismissRequest = { showUnlockDialog = false },
            title = { Text("Unlock Target?") },
            text = {
                Text(
                    "Stop tracking ${lockState.target.name} and clear collected radar confidence & history? " +
                        "You can tap SIGNALS anytime to browse without losing your lock."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showUnlockDialog = false
                        onUnlockTarget()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WeakCoral,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_unlock_button")
                ) {
                    Text("Unlock")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showUnlockDialog = false },
                    modifier = Modifier.testTag("keep_lock_button")
                ) {
                    Text("Keep Lock")
                }
            }
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
        ) {
            RadarTopBar(
                lockState = lockState,
                headingSourceMode = telemetry.headingSourceMode,
                isHeadingUp = effectiveHeadingUp,
                onBackToSignals = onBackToSignals,
                onRequestUnlock = { showUnlockDialog = true },
                onToggleOrientation = onToggleOrientation
            )

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
            ) {
                val isWide = maxWidth >= 680.dp

                if (isWide) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            RadarCanvas(
                                lockState = lockState,
                                userAzimuthDeg = effectiveAzimuth,
                                isHeadingUp = effectiveHeadingUp,
                                headingSourceMode = telemetry.headingSourceMode,
                                modifier = Modifier
                                    .widthIn(max = 420.dp)
                                    .testTag("radar_canvas")
                            )
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (telemetry.headingSourceMode == HeadingSourceMode.MANUAL_RELATIVE) {
                                ManualFacingControlCard(
                                    selectedDeg = telemetry.manualFacingDeg,
                                    onSelectFacing = onSetManualFacing
                                )
                            }
                            RadarTelemetryPanel(
                                lockState = lockState,
                                telemetry = telemetry,
                                effectiveAzimuthDeg = effectiveAzimuth,
                                onRecenterBaseline = onRecenterBaseline
                            )
                            ReferenceCalibrationCard(
                                lockState = lockState,
                                calibrationState = calibrationState,
                                onSelectDistance = onSelectCalibrationDistance,
                                onStartCalibration = onStartCalibration,
                                onCancelCalibration = onCancelCalibration,
                                onClearCalibration = onClearCalibration
                            )
                            CalibrationPromptSection(
                                lockState = lockState,
                                onAnswerQuestion = onAnswerQuestion
                            )
                            SignalDossierSection(lockState = lockState)
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RadarCanvas(
                            lockState = lockState,
                            userAzimuthDeg = effectiveAzimuth,
                            isHeadingUp = effectiveHeadingUp,
                            headingSourceMode = telemetry.headingSourceMode,
                            modifier = Modifier
                                .widthIn(max = 360.dp)
                                .testTag("radar_canvas")
                        )

                        if (telemetry.headingSourceMode == HeadingSourceMode.MANUAL_RELATIVE) {
                            ManualFacingControlCard(
                                selectedDeg = telemetry.manualFacingDeg,
                                onSelectFacing = onSetManualFacing
                            )
                        }

                        RadarTelemetryPanel(
                            lockState = lockState,
                            telemetry = telemetry,
                            effectiveAzimuthDeg = effectiveAzimuth,
                            onRecenterBaseline = onRecenterBaseline
                        )

                        ReferenceCalibrationCard(
                            lockState = lockState,
                            calibrationState = calibrationState,
                            onSelectDistance = onSelectCalibrationDistance,
                            onStartCalibration = onStartCalibration,
                            onCancelCalibration = onCancelCalibration,
                            onClearCalibration = onClearCalibration
                        )

                        CalibrationPromptSection(
                            lockState = lockState,
                            onAnswerQuestion = onAnswerQuestion
                        )

                        SignalDossierSection(lockState = lockState)

                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RadarTopBar(
    lockState: TargetLockState,
    headingSourceMode: HeadingSourceMode,
    isHeadingUp: Boolean,
    onBackToSignals: () -> Unit,
    onRequestUnlock: () -> Unit,
    onToggleOrientation: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedButton(
            onClick = onBackToSignals,
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("back_to_signals_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Return to signals list while keeping lock",
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "SIGNALS",
                style = MaterialTheme.typography.labelMedium
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = lockState.target.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${lockState.target.bandLabel} • ${lockState.target.bssidOrMac}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        if (headingSourceMode == HeadingSourceMode.MAGNETIC_COMPASS) {
            OutlinedButton(
                onClick = onToggleOrientation,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("toggle_radar_mode_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Explore,
                    contentDescription = "Toggle radar orientation",
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (isHeadingUp) stringResource(R.string.heading_up) else stringResource(R.string.north_up),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        } else {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.testTag("relative_heading_badge")
            ) {
                Text(
                    text = if (headingSourceMode == HeadingSourceMode.GYRO_RELATIVE) "GYRO REL" else "MANUAL DIR",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarCyan,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(6.dp))

        OutlinedButton(
            onClick = onRequestUnlock,
            border = BorderStroke(1.dp, WeakCoral.copy(alpha = 0.65f)),
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("unlock_target_button")
        ) {
            Icon(
                imageVector = Icons.Default.LockOpen,
                contentDescription = "Unlock active target",
                tint = WeakCoral,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "UNLOCK",
                style = MaterialTheme.typography.labelSmall,
                color = WeakCoral
            )
        }
    }
}

@Composable
private fun ManualFacingControlCard(
    selectedDeg: Float,
    onSelectFacing: (Float) -> Unit
) {
    val directions = listOf(
        0f to "FWD 0°",
        90f to "R 90°",
        180f to "BACK 180°",
        270f to "L 270°"
    )
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("manual_facing_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, RadarCyan.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.RotateRight,
                    contentDescription = "Manual facing control",
                    tint = RadarCyan,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "NO COMPASS / GYRO — MANUAL FACING",
                    style = MaterialTheme.typography.labelLarge,
                    color = RadarCyan
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Turn your body physically and tap which way you are facing so real live RSSI packets are mapped to that sector:",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                directions.forEach { (deg, label) ->
                    val isSelected = abs(RssiNavigationEngine.normalizeDegrees(selectedDeg) - deg) < 1f
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectFacing(deg) },
                        label = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("manual_facing_${deg.roundToInt()}")
                    )
                }
            }
        }
    }
}

@Composable
private fun RadarTelemetryPanel(
    lockState: TargetLockState,
    telemetry: SensorTelemetry,
    effectiveAzimuthDeg: Float,
    onRecenterBaseline: () -> Unit
) {
    val isVerified = lockState.headingLockStatus == HeadingLockStatus.HEADING_VERIFIED
    val statusColor = if (isVerified) SignalEmerald else WarningAmber
    val bearingDeg = lockState.activeDisplayedBearingDeg.roundToInt()
    val bearingCardinal = RssiNavigationEngine.directionLabel(
        lockState.activeDisplayedBearingDeg,
        telemetry.headingSourceMode
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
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
                        imageVector = if (isVerified) Icons.Default.Verified else Icons.Default.Lock,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isVerified) {
                            stringResource(R.string.heading_calibrated)
                        } else {
                            stringResource(R.string.heading_locked_initial)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = statusColor
                    )
                }

                OutlinedButton(
                    onClick = onRecenterBaseline,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .testTag("recenter_lock_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.MyLocation,
                        contentDescription = "Re-center initial lock",
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.reset_lock),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    label = "EST. RANGE",
                    value = "${String.format("%.1f", lockState.estimatedDistanceMeters)} m",
                    subValue = "±${String.format("%.1f", lockState.estimatedAccuracyRadiusMeters)}m accuracy",
                    accent = RadarCyan,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "SIGNAL RSSI",
                    value = "${lockState.target.rssiDbm} dBm",
                    subValue = "${if (lockState.rssiDeltaFromBaseline >= 0) "+" else ""}${String.format("%.1f", lockState.rssiDeltaFromBaseline)} dB Δ",
                    accent = rssiColor(lockState.target.rssiDbm),
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = if (isVerified) "BEARING" else "LOCKED ANGLE",
                    value = "${bearingDeg}° $bearingCardinal",
                    subValue = if (isVerified) "Verified" else "Constant",
                    accent = statusColor,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "HEADING CONFIDENCE SCORE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${lockState.confidenceScore}% / $HEADING_CONFIDENCE_THRESHOLD% threshold",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = statusColor,
                    modifier = Modifier.testTag("confidence_score_text")
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            LinearProgressIndicator(
                progress = { lockState.confidenceScore / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = statusColor,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BreakdownBadge(
                    label = "Sensors ${lockState.sensorConfidencePart}/35",
                    modifier = Modifier.weight(1f)
                )
                BreakdownBadge(
                    label = "RSSI Δ ${lockState.rssiGradientConfidencePart}/35",
                    modifier = Modifier.weight(1f)
                )
                BreakdownBadge(
                    label = "Y/N Cal ${lockState.userYnConfidencePart}/30",
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Method: ${lockState.rangingMethodLabel} • Walked: ${String.format("%.1f", lockState.spatialBaselineMeters)}m (${lockState.anchorCount} anchors, L-turn: ${if (lockState.hasTurnDiversity) "Yes" else "Needed"})",
                style = MaterialTheme.typography.labelSmall,
                color = RadarCyan
            )
            Spacer(modifier = Modifier.height(3.dp))
            val sensorLabel = when (telemetry.headingSourceMode) {
                HeadingSourceMode.MAGNETIC_COMPASS -> "Compass: ${effectiveAzimuthDeg.roundToInt()}° (${RssiNavigationEngine.compassCardinal(effectiveAzimuthDeg)})"
                HeadingSourceMode.GYRO_RELATIVE -> "Gyro Relative (No Compass): ${effectiveAzimuthDeg.roundToInt()}° (${RssiNavigationEngine.bodyRelativeCardinal(effectiveAzimuthDeg)})"
                HeadingSourceMode.MANUAL_RELATIVE -> "Manual Facing (No Compass/Gyro): ${effectiveAzimuthDeg.roundToInt()}° (${RssiNavigationEngine.bodyRelativeCardinal(effectiveAzimuthDeg)})"
            }
            Text(
                text = "$sensorLabel • Sectors: ${lockState.coveredSectorCount}/12 • Spread: ${String.format("%.1f", lockState.sectorSpreadDb)} dB • Steps: ${telemetry.stepCountSession}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    subValue: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = accent,
                maxLines = 1
            )
            Text(
                text = subValue,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun BreakdownBadge(label: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun CalibrationPromptSection(
    lockState: TargetLockState,
    onAnswerQuestion: (Boolean) -> Unit
) {
    val prompt = lockState.activePrompt
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (prompt != null) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f)
            }
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (prompt != null) RadarCyan.copy(alpha = 0.45f) else SignalEmerald.copy(alpha = 0.5f)
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.CompassCalibration,
                    contentDescription = null,
                    tint = if (prompt != null) RadarCyan else SignalEmerald,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (prompt != null) {
                        stringResource(R.string.calibration_prompt_title)
                    } else {
                        "HEADING CALIBRATION LOCKED IN"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (prompt != null) RadarCyan else SignalEmerald
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (prompt != null) {
                CalibrationQuestionBody(
                    prompt = prompt,
                    onAnswerQuestion = onAnswerQuestion
                )
            } else {
                Text(
                    text = "Confidence threshold reached (${lockState.confidenceScore}%). Radar bearing now tracks the verified RF direction (${lockState.activeDisplayedBearingDeg.roundToInt()}°).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            AnimatedVisibility(visible = lockState.lastCalibrationNote.isNotBlank()) {
                Column {
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = lockState.lastCalibrationNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CalibrationQuestionBody(
    prompt: CalibrationPrompt,
    onAnswerQuestion: (Boolean) -> Unit
) {
    Text(
        text = prompt.questionText,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = prompt.detailHint,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(12.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Button(
            onClick = { onAnswerQuestion(true) },
            colors = ButtonDefaults.buttonColors(
                containerColor = SignalEmerald,
                contentColor = MaterialTheme.colorScheme.onSecondary
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("calibration_yes_button")
        ) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = "Answer Yes",
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.answer_yes),
                style = MaterialTheme.typography.labelLarge
            )
        }
        OutlinedButton(
            onClick = { onAnswerQuestion(false) },
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("calibration_no_button")
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Answer No",
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.answer_no),
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}
