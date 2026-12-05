package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.HeadingSourceMode
import com.example.model.ScannedSignal
import com.example.model.SignalFilter
import com.example.model.SignalMobilityStatus
import com.example.model.SignalType
import com.example.model.TargetLockState
import com.example.ui.theme.RadarCyan
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WeakCoral
import com.example.viewmodel.SignalLockUiState

@Composable
fun ScannerScreen(
    uiState: SignalLockUiState,
    onRequestPermissions: () -> Unit,
    onRequestEnableBluetooth: () -> Unit,
    onFilterSelected: (SignalFilter) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onManualScan: () -> Unit,
    onLockSignal: (ScannedSignal) -> Unit,
    onResumeLockedRadar: () -> Unit,
    onUnlockActiveTarget: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showUnlockDialog by remember { mutableStateOf(false) }
    val activeLock = uiState.targetLockState

    if (showUnlockDialog && activeLock != null) {
        AlertDialog(
            onDismissRequest = { showUnlockDialog = false },
            title = { Text("Unlock Active Target?") },
            text = {
                Text(
                    "Clear tracking history and confidence for ${activeLock.target.name}? " +
                        "Tap OPEN RADAR to keep tracking instead."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showUnlockDialog = false
                        onUnlockActiveTarget()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WeakCoral,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Unlock")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUnlockDialog = false }) {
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp)
                    .padding(horizontal = 16.dp)
            ) {
                Spacer(modifier = Modifier.height(12.dp))

                // Tactical Header
                ScannerHeader(
                    uiState = uiState,
                    onManualScan = onManualScan
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Active Target Lock Resume Banner (preserves tracking when returning from Radar)
                AnimatedVisibility(visible = activeLock != null) {
                    if (activeLock != null) {
                        ActiveLockBanner(
                            lockState = activeLock,
                            onResumeRadar = onResumeLockedRadar,
                            onRequestUnlock = { showUnlockDialog = true },
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                    }
                }

                // Permission Gate Banner if needed
                AnimatedVisibility(visible = !uiState.hasPermissions) {
                    PermissionBannerCard(
                        onGrantClick = onRequestPermissions,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                }

                // Bluetooth Off Banner if permissions granted & BT supported but disabled
                AnimatedVisibility(
                    visible = uiState.hasPermissions &&
                        uiState.scanSnapshot.isBluetoothSupported &&
                        !uiState.scanSnapshot.isBluetoothEnabled
                ) {
                    BluetoothEnableBanner(
                        onEnableClick = onRequestEnableBluetooth,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                }

                // Search & Filter Controls
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = onSearchQueryChanged,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("signal_search_input"),
                    placeholder = {
                        Text(
                            text = "Filter SSID, device name, or MAC / BSSID",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search signals"
                        )
                    },
                    trailingIcon = {
                        if (uiState.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchQueryChanged("") }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear search"
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface
                    )
                )

                Spacer(modifier = Modifier.height(10.dp))

                FilterRow(
                    selectedFilter = uiState.selectedFilter,
                    totalCount = uiState.scanSnapshot.signals.size,
                    staticCount = uiState.scanSnapshot.staticCount,
                    transientCount = uiState.scanSnapshot.transientCount,
                    wifiCount = uiState.scanSnapshot.signals.count { it.type == SignalType.WIFI },
                    btCount = uiState.scanSnapshot.signals.count { it.type != SignalType.WIFI },
                    onFilterSelected = onFilterSelected
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Signal List
                if (uiState.filteredSignals.isEmpty()) {
                    EmptySignalState(
                        hasPermissions = uiState.hasPermissions,
                        statusMessage = uiState.scanSnapshot.statusMessage,
                        onManualScan = onManualScan,
                        onRequestPermissions = onRequestPermissions,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("signals_lazy_column"),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(
                            items = uiState.filteredSignals,
                            key = { it.id }
                        ) { signal ->
                            val isCurrentlyLocked = activeLock?.target?.id == signal.id
                            SignalDeviceCard(
                                signal = signal,
                                isCurrentlyLocked = isCurrentlyLocked,
                                onLockClick = {
                                    if (isCurrentlyLocked) {
                                        onResumeLockedRadar()
                                    } else {
                                        onLockSignal(signal)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScannerHeader(
    uiState: SignalLockUiState,
    onManualScan: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Radar,
                    contentDescription = "SignalLock radar emblem",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = stringResource(R.string.scanner_subtitle),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Button(
            onClick = onManualScan,
            enabled = uiState.hasPermissions,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("scan_now_button")
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Scan RF spectrum now",
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.scan_now),
                style = MaterialTheme.typography.labelMedium
            )
        }
    }

    Spacer(modifier = Modifier.height(10.dp))

    // Radio Status Strip
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioStatusPill(
            icon = if (uiState.scanSnapshot.isWifiEnabled) Icons.Default.Wifi else Icons.Default.WifiOff,
            label = if (uiState.scanSnapshot.isWifiEnabled) "WI-FI ON" else "WI-FI OFF",
            active = uiState.scanSnapshot.isWifiEnabled
        )
        RadioStatusPill(
            icon = if (uiState.scanSnapshot.isBluetoothEnabled) Icons.Default.Bluetooth else Icons.Default.BluetoothDisabled,
            label = when {
                !uiState.scanSnapshot.isBluetoothSupported -> "BT N/A"
                uiState.scanSnapshot.isBluetoothEnabled -> "BT ON"
                else -> "BT OFF"
            },
            active = uiState.scanSnapshot.isBluetoothEnabled
        )
        val sensorLabel = when (uiState.telemetry.headingSourceMode) {
            HeadingSourceMode.MAGNETIC_COMPASS -> "COMPASS OK"
            HeadingSourceMode.GYRO_RELATIVE -> "GYRO REL"
            HeadingSourceMode.MANUAL_RELATIVE -> "MANUAL DIR"
        }
        RadioStatusPill(
            icon = Icons.Default.Sensors,
            label = sensorLabel,
            active = uiState.telemetry.headingSourceMode != HeadingSourceMode.MANUAL_RELATIVE
        )
    }

    Spacer(modifier = Modifier.height(6.dp))

    val snap = uiState.scanSnapshot
    val savedNote = if (snap.savedStaticCount > 0) " (${snap.savedStaticCount} Saved)" else ""
    Text(
        text = "Awareness: ${snap.staticCount} Static$savedNote • ${snap.transientCount} Transient • ${snap.observingCount} Observing",
        style = MaterialTheme.typography.labelSmall,
        color = RadarCyan,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag("scanner_awareness_summary")
    )
}

@Composable
private fun RadioStatusPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean
) {
    val tint = if (active) SignalEmerald else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (active) SignalEmerald.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outline
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = tint
            )
        }
    }
}

@Composable
private fun PermissionBannerCard(
    onGrantClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
        ),
        border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.permissions_required_title),
                style = MaterialTheme.typography.titleMedium,
                color = WarningAmber
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.permissions_required_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = onGrantClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = WarningAmber,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("grant_permissions_button")
            ) {
                Text(
                    text = stringResource(R.string.grant_permissions),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun BluetoothEnableBanner(
    onEnableClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, RadarCyan.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Bluetooth radio is turned off",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Turn on Bluetooth to detect nearby BLE & Classic BT MACs.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            OutlinedButton(
                onClick = onEnableClick,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("enable_bt_button")
            ) {
                Text(
                    text = stringResource(R.string.enable_bluetooth),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@Composable
private fun FilterRow(
    selectedFilter: SignalFilter,
    totalCount: Int,
    staticCount: Int,
    transientCount: Int,
    wifiCount: Int,
    btCount: Int,
    onFilterSelected: (SignalFilter) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selectedFilter == SignalFilter.ALL,
            onClick = { onFilterSelected(SignalFilter.ALL) },
            label = { Text("ALL ($totalCount)", style = MaterialTheme.typography.labelMedium) },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
            ),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("filter_all_chip")
        )
        FilterChip(
            selected = selectedFilter == SignalFilter.STATIC,
            onClick = { onFilterSelected(SignalFilter.STATIC) },
            label = { Text("STATIC ($staticCount)", style = MaterialTheme.typography.labelMedium) },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = SignalEmerald.copy(alpha = 0.24f),
                selectedLabelColor = SignalEmerald
            ),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("filter_static_chip")
        )
        FilterChip(
            selected = selectedFilter == SignalFilter.TRANSIENT,
            onClick = { onFilterSelected(SignalFilter.TRANSIENT) },
            label = { Text("TRANSIENT ($transientCount)", style = MaterialTheme.typography.labelMedium) },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = WarningAmber.copy(alpha = 0.24f),
                selectedLabelColor = WarningAmber
            ),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("filter_transient_chip")
        )
        FilterChip(
            selected = selectedFilter == SignalFilter.WIFI,
            onClick = { onFilterSelected(SignalFilter.WIFI) },
            label = { Text("WI-FI ($wifiCount)", style = MaterialTheme.typography.labelMedium) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Wifi,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
            ),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("filter_wifi_chip")
        )
        FilterChip(
            selected = selectedFilter == SignalFilter.BLUETOOTH,
            onClick = { onFilterSelected(SignalFilter.BLUETOOTH) },
            label = { Text("BT ($btCount)", style = MaterialTheme.typography.labelMedium) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Bluetooth,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
            ),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("filter_bt_chip")
        )
    }
}

@Composable
private fun ActiveLockBanner(
    lockState: TargetLockState,
    onResumeRadar: () -> Unit,
    onRequestUnlock: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("active_lock_banner"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.22f)
        ),
        border = BorderStroke(1.dp, SignalEmerald.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Radar,
                        contentDescription = "Active radar target lock",
                        tint = SignalEmerald,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "LOCKED: ${lockState.target.name}",
                        style = MaterialTheme.typography.titleSmall,
                        color = SignalEmerald,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "${lockState.confidenceScore}% conf",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarCyan
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${lockState.target.bssidOrMac} • ${lockState.target.rssiDbm} dBm • ~${String.format("%.1f", lockState.estimatedDistanceMeters)} m",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onResumeRadar,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SignalEmerald,
                        contentColor = MaterialTheme.colorScheme.onSecondary
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("resume_radar_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Radar,
                        contentDescription = "Open locked radar",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("OPEN RADAR", style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    onClick = onRequestUnlock,
                    border = BorderStroke(1.dp, WeakCoral.copy(alpha = 0.65f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("banner_unlock_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.LockOpen,
                        contentDescription = "Unlock target",
                        tint = WeakCoral,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("UNLOCK", style = MaterialTheme.typography.labelLarge, color = WeakCoral)
                }
            }
        }
    }
}

@Composable
private fun SignalDeviceCard(
    signal: ScannedSignal,
    isCurrentlyLocked: Boolean,
    onLockClick: () -> Unit
) {
    val signalColor = rssiColor(signal.rssiDbm)
    val addressPrefix = if (signal.isWifi) "BSSID / MAC" else "MAC"
    val mobilityColor = when (signal.mobilityStatus) {
        SignalMobilityStatus.STATIC -> if (signal.isSavedFromPriorSession && !signal.isCurrentlyPresent) RadarCyan else SignalEmerald
        SignalMobilityStatus.TRANSIENT -> WarningAmber
        SignalMobilityStatus.OBSERVING -> RadarCyan
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (signal.isCurrentlyPresent || isCurrentlyLocked) 1f else 0.78f)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onLockClick)
            .testTag("signal_card_${signal.bssidOrMac}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (isCurrentlyLocked) SignalEmerald.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outline
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Protocol Icon Badge
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(signalColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (signal.isWifi) Icons.Default.Wifi else Icons.Default.Bluetooth,
                    contentDescription = if (signal.isWifi) "Wi-Fi Access Point" else "Bluetooth Device",
                    tint = signalColor,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Primary Identity: SSID/Name, BSSID/MAC, Band, Mobility & Security
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = signal.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "$addressPrefix: ${signal.bssidOrMac}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MobilityChip(
                        text = signal.mobilityStatus.name,
                        accent = mobilityColor
                    )
                    if (signal.isSavedFromPriorSession && !signal.isCurrentlyPresent) {
                        MobilityChip(text = "SAVED", accent = RadarCyan)
                    }
                    BadgeChip(text = signal.bandLabel)
                    BadgeChip(text = signal.detailLabel)
                    BadgeChip(text = "~${String.format("%.1f", signal.estimatedDistanceMeters)}m")
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = signal.mobilityReason,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            // Right Telemetry: RSSI + Signal Bars + Lock Affordance
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.Center
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    RssiBars(rssiDbm = signal.rssiDbm, color = signalColor)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${signal.rssiDbm}",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = signalColor
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = "dBm",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isCurrentlyLocked) SignalEmerald.copy(alpha = 0.2f) else MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isCurrentlyLocked) Icons.Default.Radar else Icons.Default.CenterFocusStrong,
                            contentDescription = if (isCurrentlyLocked) "Open radar for ${signal.name}" else "Lock onto ${signal.name}",
                            tint = if (isCurrentlyLocked) SignalEmerald else MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isCurrentlyLocked) "TRACKING" else "LOCK",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isCurrentlyLocked) SignalEmerald else MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgeChip(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun MobilityChip(text: String, accent: Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = accent.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = accent,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun RssiBars(rssiDbm: Int, color: Color) {
    val activeBars = when {
        rssiDbm >= -55 -> 4
        rssiDbm >= -68 -> 3
        rssiDbm >= -80 -> 2
        else -> 1
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        for (i in 1..4) {
            val barHeight = (6 + i * 4).dp
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(barHeight)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        if (i <= activeBars) color else MaterialTheme.colorScheme.outline
                    )
            )
        }
    }
}

@Composable
private fun EmptySignalState(
    hasPermissions: Boolean,
    statusMessage: String,
    onManualScan: () -> Unit,
    onRequestPermissions: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Radar,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(38.dp)
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = if (hasPermissions) stringResource(R.string.no_signals_yet) else stringResource(R.string.permissions_required_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = statusMessage.ifBlank { stringResource(R.string.no_signals_hint) },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(16.dp))
        if (hasPermissions) {
            OutlinedButton(
                onClick = onManualScan,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = stringResource(R.string.scan_now),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        } else {
            Button(
                onClick = onRequestPermissions,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = stringResource(R.string.grant_permissions),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

fun rssiColor(rssiDbm: Int): Color = when {
    rssiDbm >= -60 -> SignalEmerald
    rssiDbm >= -75 -> RadarCyan
    rssiDbm >= -85 -> WarningAmber
    else -> WeakCoral
}
