package com.example

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ui.OverviewRadarScreen
import com.example.ui.RadarScreen
import com.example.ui.ScannerScreen
import com.example.ui.theme.SignalLockTheme
import com.example.viewmodel.SignalLockViewModel

const val ROUTE_SCANNER = "scanner"
const val ROUTE_RADAR = "radar"

class MainActivity : ComponentActivity() {

    private var activeViewModel: SignalLockViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            SignalLockTheme(darkTheme = true) {
                val viewModel: SignalLockViewModel = viewModel()
                activeViewModel = viewModel
                SignalLockApp(
                    viewModel = viewModel,
                    onRequestEnableBluetooth = { launcher ->
                        launcher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        activeViewModel?.onResumeSensors()
    }

    override fun onPause() {
        super.onPause()
        activeViewModel?.onPauseSensors()
    }
}

@Composable
fun SignalLockApp(
    viewModel: SignalLockViewModel,
    onRequestEnableBluetooth: (androidx.activity.result.ActivityResultLauncher<Intent>) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    var selectedHubTab by rememberSaveable { mutableIntStateOf(0) }

    val requiredPermissions = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
    }.toTypedArray()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.onPermissionsUpdated()
    }

    val btEnableLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.triggerManualScan()
    }

    LaunchedEffect(Unit) {
        if (!uiState.hasPermissions) {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    NavHost(
        navController = navController,
        startDestination = ROUTE_SCANNER,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        composable(ROUTE_SCANNER) {
            BackHandler(enabled = selectedHubTab != 0) {
                selectedHubTab = 0
            }
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                containerColor = MaterialTheme.colorScheme.background,
                bottomBar = {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ) {
                        NavigationBarItem(
                            selected = selectedHubTab == 0,
                            onClick = { selectedHubTab = 0 },
                            icon = {
                                Icon(
                                    imageVector = if (selectedHubTab == 0) Icons.Filled.Sensors else Icons.Outlined.Sensors,
                                    contentDescription = stringResource(R.string.nav_signals)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_signals)) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            modifier = Modifier.testTag("nav_tab_signals")
                        )
                        NavigationBarItem(
                            selected = selectedHubTab == 1,
                            onClick = { selectedHubTab = 1 },
                            icon = {
                                Icon(
                                    imageVector = if (selectedHubTab == 1) Icons.Filled.Radar else Icons.Outlined.Radar,
                                    contentDescription = stringResource(R.string.nav_overview_map)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_overview_map)) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            modifier = Modifier.testTag("nav_tab_overview_map")
                        )
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (selectedHubTab == 0) {
                        ScannerScreen(
                            uiState = uiState,
                            onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                            onRequestEnableBluetooth = { onRequestEnableBluetooth(btEnableLauncher) },
                            onFilterSelected = viewModel::setFilter,
                            onSearchQueryChanged = viewModel::setSearchQuery,
                            onManualScan = viewModel::triggerManualScan,
                            onLockSignal = { signal ->
                                viewModel.lockOnTarget(signal)
                                navController.navigate(ROUTE_RADAR) {
                                    launchSingleTop = true
                                }
                            },
                            onResumeLockedRadar = {
                                if (uiState.targetLockState != null) {
                                    navController.navigate(ROUTE_RADAR) {
                                        launchSingleTop = true
                                    }
                                }
                            },
                            onUnlockActiveTarget = viewModel::unlockTarget
                        )
                    } else {
                        OverviewRadarScreen(
                            uiState = uiState,
                            onRangeSelected = viewModel::setOverviewRangeMeters,
                            onToggleOrientation = viewModel::toggleRadarOrientation,
                            onSignalSelected = viewModel::selectOverviewSignal,
                            onFilterSelected = viewModel::setFilter,
                            onManualScan = viewModel::triggerManualScan,
                            onLockSignal = { signal ->
                                viewModel.lockOnTarget(signal)
                                navController.navigate(ROUTE_RADAR) {
                                    launchSingleTop = true
                                }
                            },
                            onResumeLockedRadar = {
                                if (uiState.targetLockState != null) {
                                    navController.navigate(ROUTE_RADAR) {
                                        launchSingleTop = true
                                    }
                                }
                            },
                            onClearSavedStatics = viewModel::clearPersistedStaticSignals,
                            onRemoveSavedStatic = viewModel::removePersistedStaticSignal
                        )
                    }
                }
            }
        }

        composable(ROUTE_RADAR) {
            BackHandler {
                navController.popBackStack()
            }
            val lockState = uiState.targetLockState
            if (lockState != null) {
                RadarScreen(
                    lockState = lockState,
                    telemetry = uiState.telemetry,
                    calibrationState = uiState.calibrationUiState,
                    isHeadingUp = uiState.isHeadingUpRadar,
                    onBackToSignals = {
                        navController.popBackStack()
                    },
                    onUnlockTarget = {
                        viewModel.unlockTarget()
                        navController.popBackStack()
                    },
                    onToggleOrientation = viewModel::toggleRadarOrientation,
                    onAnswerQuestion = viewModel::answerCalibrationQuestion,
                    onRecenterBaseline = viewModel::recenterInitialLock,
                    onSetManualFacing = viewModel::setManualFacing,
                    onSelectCalibrationDistance = viewModel::selectCalibrationDistance,
                    onStartCalibration = viewModel::startReferenceCalibration,
                    onCancelCalibration = viewModel::cancelReferenceCalibration,
                    onClearCalibration = viewModel::clearSavedCalibration
                )
            } else {
                LaunchedEffect(Unit) {
                    navController.popBackStack()
                }
            }
        }
    }
}
