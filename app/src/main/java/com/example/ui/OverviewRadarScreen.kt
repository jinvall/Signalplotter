package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.RssiNavigationEngine
import com.example.model.HeadingSourceMode
import com.example.model.ScannedSignal
import com.example.model.SignalFilter
import com.example.model.SignalMobilityStatus
import com.example.ui.theme.RadarCyan
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WeakCoral
import com.example.viewmodel.SignalLockUiState
import kotlin.math.roundToInt

@Composable
fun OverviewRadarScreen(
    uiState: SignalLockUiState,
    onRangeSelected: (Float) -> Unit,
    onToggleOrientation: () -> Unit,
    onSignalSelected: (String?) -> Unit,
    onFilterSelected: (SignalFilter) -> Unit,
    onManualScan: () -> Unit,
    onLockSignal: (ScannedSignal) -> Unit,
    onResumeLockedRadar: () -> Unit,
    onClearSavedStatics: () -> Unit,
    onRemoveSavedStatic: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showClearDialog by remember { mutableStateOf(false) }

    val effectiveAzimuth = if (uiState.telemetry.headingSourceMode == HeadingSourceMode.MANUAL_RELATIVE) {
        uiState.telemetry.manualFacingDeg
    } else {
        uiState.telemetry.azimuthDeg
    }
    val effectiveHeadingUp = if (uiState.telemetry.headingSourceMode == HeadingSourceMode.MAGNETIC_COMPASS) {
        uiState.isHeadingUpRadar
    } else {
        true
    }

    val visibleSignals = uiState.filteredSignals
    val selectedSignal = remember(visibleSignals, uiState.selectedOverviewSignalId, uiState.targetLockState) {
        visibleSignals.find { it.id == uiState.selectedOverviewSignalId }
            ?: uiState.targetLockState?.target?.let { locked -> visibleSignals.find { it.id == locked.id } }
            ?: visibleSignals.firstOrNull()
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear Saved Static Map?") },
            text = {
                Text(
                    "Remove all cross-session saved static emitters from local storage? " +
                        "Currently active routers will be re-learned automatically once observed again."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearDialog = false
                        onClearSavedStatics()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WeakCoral,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Clear Saved")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text("Cancel")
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
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            OverviewHeaderRow(
                uiState = uiState,
                isHeadingUp = effectiveHeadingUp,
                onToggleOrientation = onToggleOrientation,
                onManualScan = onManualScan,
                onRequestClearSaved = { showClearDialog = true }
            )

            Spacer(modifier = Modifier.height(8.dp))

            AwarenessSummaryStrip(
                staticCount = uiState.scanSnapshot.staticCount,
                savedStaticCount = uiState.scanSnapshot.savedStaticCount,
                transientCount = uiState.scanSnapshot.transientCount,
                observingCount = uiState.scanSnapshot.observingCount
            )

            Spacer(modifier = Modifier.height(8.dp))

            OverviewControlsRow(
                selectedRangeMeters = uiState.overviewRangeMeters,
                selectedFilter = uiState.selectedFilter,
                onRangeSelected = onRangeSelected,
                onFilterSelected = onFilterSelected
            )

            Spacer(modifier = Modifier.height(8.dp))

            BoxWithConstraints(modifier = Modifier.weight(1f)) {
                val isWide = maxWidth >= 680.dp
                if (isWide) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            OverviewRadarCanvas(
                                signals = visibleSignals,
                                maxRangeMeters = uiState.overviewRangeMeters,
                                userAzimuthDeg = effectiveAzimuth,
                                isHeadingUp = effectiveHeadingUp,
                                headingSourceMode = uiState.telemetry.headingSourceMode,
                                lockedSignalId = uiState.targetLockState?.target?.id,
                                selectedSignalId = selectedSignal?.id,
                                onSignalSelected = { onSignalSelected(it) },
                                modifier = Modifier
                                    .widthIn(max = 420.dp)
                                    .testTag("overview_radar_canvas")
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OverviewLegendBar()
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OverviewInspectionHud(
                                signal = selectedSignal,
                                isLocked = selectedSignal != null && uiState.targetLockState?.target?.id == selectedSignal.id,
                                headingSourceMode = uiState.telemetry.headingSourceMode,
                                onLockSignal = onLockSignal,
                                onResumeLockedRadar = onResumeLockedRadar,
                                onRemoveSavedStatic = onRemoveSavedStatic
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OverviewRadarCanvas(
                            signals = visibleSignals,
                            maxRangeMeters = uiState.overviewRangeMeters,
                            userAzimuthDeg = effectiveAzimuth,
                            isHeadingUp = effectiveHeadingUp,
                            headingSourceMode = uiState.telemetry.headingSourceMode,
                            lockedSignalId = uiState.targetLockState?.target?.id,
                            selectedSignalId = selectedSignal?.id,
                            onSignalSelected = { onSignalSelected(it) },
                            modifier = Modifier
                                .widthIn(max = 360.dp)
                                .testTag("overview_radar_canvas")
                        )
                        OverviewLegendBar()
                        OverviewInspectionHud(
                            signal = selectedSignal,
                            isLocked = selectedSignal != null && uiState.targetLockState?.target?.id == selectedSignal.id,
                            headingSourceMode = uiState.telemetry.headingSourceMode,
                            onLockSignal = onLockSignal,
                            onResumeLockedRadar = onResumeLockedRadar,
                            onRemoveSavedStatic = onRemoveSavedStatic
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun OverviewHeaderRow(
    uiState: SignalLockUiState,
    isHeadingUp: Boolean,
    onToggleOrientation: () -> Unit,
    onManualScan: () -> Unit,
    onRequestClearSaved: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.overview_radar_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${uiState.filteredSignals.size} emitter(s) plotted • Tap any blip to inspect",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (uiState.telemetry.headingSourceMode == HeadingSourceMode.MAGNETIC_COMPASS) {
                OutlinedButton(
                    onClick = onToggleOrientation,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("overview_orientation_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Explore,
                        contentDescription = "Toggle overview orientation",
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
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = if (uiState.telemetry.headingSourceMode == HeadingSourceMode.GYRO_RELATIVE) "GYRO REL" else "MANUAL DIR",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarCyan,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }

            IconButton(
                onClick = onManualScan,
                enabled = uiState.hasPermissions,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("overview_scan_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Scan RF spectrum",
                    tint = MaterialTheme.colorScheme.primary
                )
            }

            if (uiState.scanSnapshot.savedStaticCount > 0 || uiState.scanSnapshot.staticCount > 0) {
                IconButton(
                    onClick = onRequestClearSaved,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("overview_clear_saved_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Clear saved static baselines",
                        tint = WeakCoral
                    )
                }
            }
        }
    }
}

@Composable
private fun AwarenessSummaryStrip(
    staticCount: Int,
    savedStaticCount: Int,
    transientCount: Int,
    observingCount: Int
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AwarenessPill(
            label = "STATIC $staticCount" + if (savedStaticCount > 0) " ($savedStaticCount SAVED)" else "",
            color = SignalEmerald
        )
        AwarenessPill(
            label = "TRANSIENT $transientCount",
            color = WarningAmber
        )
        AwarenessPill(
            label = "OBSERVING $observingCount",
            color = RadarCyan
        )
    }
}

@Composable
private fun AwarenessPill(label: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun OverviewControlsRow(
    selectedRangeMeters: Float,
    selectedFilter: SignalFilter,
    onRangeSelected: (Float) -> Unit,
    onFilterSelected: (SignalFilter) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf(15f, 35f, 80f).forEach { range ->
            val selected = selectedRangeMeters == range
            FilterChip(
                selected = selected,
                onClick = { onRangeSelected(range) },
                label = {
                    Text(
                        text = "${range.roundToInt()}m",
                        style = MaterialTheme.typography.labelSmall
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = RadarCyan.copy(alpha = 0.24f),
                    selectedLabelColor = RadarCyan
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("overview_range_${range.roundToInt()}m")
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        listOf(
            SignalFilter.ALL to "ALL",
            SignalFilter.STATIC to "STATIC",
            SignalFilter.TRANSIENT to "TRANSIENT",
            SignalFilter.WIFI to "WI-FI",
            SignalFilter.BLUETOOTH to "BT"
        ).forEach { (filter, label) ->
            FilterChip(
                selected = selectedFilter == filter,
                onClick = { onFilterSelected(filter) },
                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("overview_filter_${filter.name.lowercase()}")
            )
        }
    }
}

@Composable
private fun OverviewLegendBar() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
    ) {
        LegendTag(symbol = "◆", label = "Static (Dashed=Saved)", color = SignalEmerald)
        LegendTag(symbol = "▲", label = "Transient", color = WarningAmber)
        LegendTag(symbol = "●", label = "Observing", color = RadarCyan)
        LegendTag(symbol = "◌", label = "Dashed Arc = Range-Only", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LegendTag(symbol: String, label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = symbol, style = MaterialTheme.typography.labelMedium, color = color)
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun OverviewInspectionHud(
    signal: ScannedSignal?,
    isLocked: Boolean,
    headingSourceMode: HeadingSourceMode,
    onLockSignal: (ScannedSignal) -> Unit,
    onResumeLockedRadar: () -> Unit,
    onRemoveSavedStatic: (String) -> Unit
) {
    if (signal == null) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "No signals match the active filter",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Switch filters or tap Scan to discover nearby Wi-Fi APs and Bluetooth devices.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    val statusColor = when (signal.mobilityStatus) {
        SignalMobilityStatus.STATIC -> if (signal.isSavedFromPriorSession && !signal.isCurrentlyPresent) RadarCyan else SignalEmerald
        SignalMobilityStatus.TRANSIENT -> WarningAmber
        SignalMobilityStatus.OBSERVING -> RadarCyan
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("overview_inspection_hud"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = signal.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${signal.bandLabel} • ${signal.bssidOrMac}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = signal.mobilityStatus.name,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (signal.isSavedFromPriorSession && !signal.isCurrentlyPresent) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Save,
                        contentDescription = null,
                        tint = RadarCyan,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Restored from prior session (awaiting live packets)",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarCyan
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = signal.mobilityReason,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(8.dp))
            val bearingSummary = if (signal.bearingResolved && signal.estimatedBearingDeg != null) {
                val card = RssiNavigationEngine.directionLabel(signal.estimatedBearingDeg, headingSourceMode)
                "Resolved ${signal.estimatedBearingDeg.roundToInt()}° $card"
            } else {
                "Range-only (turn phone to resolve angle)"
            }
            Text(
                text = "${signal.rssiDbm} dBm • ~${String.format("%.1f", signal.estimatedDistanceMeters)} m • $bearingSummary",
                style = MaterialTheme.typography.labelMedium,
                color = rssiColor(signal.rssiDbm)
            )

            val vendorInfo = listOfNotNull(
                signal.ouiVendor,
                signal.manufacturerLabel,
                signal.decodedApOrDeviceNameHint?.let { "Payload name: $it" }
            ).distinct().joinToString(" • ")
            if (vendorInfo.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = vendorInfo,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (signal.decodedAsciiStrings.isNotEmpty() || signal.decodedBase64Payloads.isNotEmpty()) {
                val hint = (signal.decodedBase64Payloads + signal.decodedAsciiStrings).take(2).joinToString(" | ")
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Decoded blob: $hint",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        if (isLocked) onResumeLockedRadar() else onLockSignal(signal)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLocked) SignalEmerald else MaterialTheme.colorScheme.primary,
                        contentColor = if (isLocked) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onPrimary
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("overview_lock_signal_button")
                ) {
                    Icon(
                        imageVector = if (isLocked) Icons.Default.Radar else Icons.Default.CenterFocusStrong,
                        contentDescription = if (isLocked) "Open precision radar" else "Lock onto selected signal",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isLocked) "OPEN TARGET RADAR" else stringResource(R.string.lock_target),
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                if (signal.isSavedFromPriorSession) {
                    OutlinedButton(
                        onClick = { onRemoveSavedStatic(signal.id) },
                        border = BorderStroke(1.dp, WeakCoral.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("overview_remove_saved_button")
                    ) {
                        Text("FORGET", style = MaterialTheme.typography.labelMedium, color = WeakCoral)
                    }
                }
            }
        }
    }
}
