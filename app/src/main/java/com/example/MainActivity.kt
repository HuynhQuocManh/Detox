package com.example

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.admin.DeviceOwnerLockManager
import com.example.ui.LauncherViewModel
import com.example.ui.components.ControlCenterOverlay
import com.example.ui.screens.AllowedAppsScreen
import com.example.ui.screens.AppDrawerScreen
import com.example.ui.screens.DetoxStatsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsLockedDialog
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.TinhDetoxTheme

const val ROUTE_HOME = "home"
const val ROUTE_APP_DRAWER = "app_drawer"
const val ROUTE_SETTINGS = "settings"
const val ROUTE_ALLOWED_APPS = "allowed_apps"
const val ROUTE_STATS = "stats"

class MainActivity : ComponentActivity() {

    private val viewModel: LauncherViewModel by viewModels()

    private val timeChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            viewModel.onTimeTick()
        }
    }

    private val packageChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            viewModel.refreshInstalledApps()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DeviceOwnerLockManager.stopLockTaskIfActive(this)

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val isDark = uiState.preferences.isDarkMode

            // Keep system status bar & navigation bar icons crisp in both OLED dark and Paper light modes
            LaunchedEffect(isDark) {
                val barStyle = if (isDark) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }

            // Apply custom brightness ONLY when user explicitly adjusted the Control Center slider;
            // otherwise follow system/adaptive brightness (BRIGHTNESS_OVERRIDE_NONE).
            val hasCustomBrightness = uiState.controlState.hasCustomBrightness
            val brightness = uiState.controlState.appBrightness
            LaunchedEffect(hasCustomBrightness, brightness) {
                val targetBrightness = if (hasCustomBrightness) {
                    brightness.coerceIn(0.08f, 1.0f)
                } else {
                    WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
                val params = window.attributes
                if (params.screenBrightness != targetBrightness) {
                    params.screenBrightness = targetBrightness
                    window.attributes = params
                }
            }

            TinhDetoxTheme(darkTheme = isDark) {
                TinhDetoxApp(viewModel = viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val timeFilter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                timeChangeReceiver,
                timeFilter,
                ContextCompat.RECEIVER_EXPORTED
            )
        }

        val pkgFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                packageChangeReceiver,
                pkgFilter,
                ContextCompat.RECEIVER_EXPORTED
            )
        }
    }

    override fun onResume() {
        super.onResume()
        DeviceOwnerLockManager.stopLockTaskIfActive(this)
        viewModel.onResumeRefresh()
    }

    override fun onStop() {
        super.onStop()
        runCatching { unregisterReceiver(timeChangeReceiver) }
        runCatching { unregisterReceiver(packageChangeReceiver) }
    }
}

@Composable
private fun TinhDetoxApp(viewModel: LauncherViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = viewModel::onBluetoothPermissionResult
    )

    LaunchedEffect(uiState.feedbackMessage) {
        val message = uiState.feedbackMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            viewModel.clearFeedback()
        }
    }

    LaunchedEffect(uiState.blockedAppAlertName) {
        if (!uiState.blockedAppAlertName.isNullOrBlank()) {
            navController.popBackStack(ROUTE_HOME, inclusive = false)
        }
    }

    // Strict Lockdown: the instant Detox starts (by schedule or Test Detox),
    // immediately kick user out of Settings / AllowedApps back to Home!
    LaunchedEffect(uiState.scheduleStatus.isDetoxActive) {
        if (uiState.scheduleStatus.isDetoxActive) {
            val currentRoute = navController.currentBackStackEntry?.destination?.route
            if (currentRoute == ROUTE_SETTINGS || currentRoute == ROUTE_ALLOWED_APPS) {
                navController.popBackStack(ROUTE_HOME, inclusive = false)
            }
        }
    }

    val navigateToSettingsGuarded: () -> Unit = {
        viewModel.requestOpenSettings {
            navController.navigate(ROUTE_SETTINGS) {
                launchSingleTop = true
            }
        }
    }

    val navigateToAllowedAppsGuarded: () -> Unit = {
        viewModel.requestOpenSettings {
            navController.navigate(ROUTE_ALLOWED_APPS) {
                launchSingleTop = true
            }
        }
    }

    val navigateToStats: () -> Unit = {
        viewModel.refreshUsageStats()
        navController.navigate(ROUTE_STATS) {
            launchSingleTop = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = ROUTE_HOME,
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = { ExitTransition.None }
        ) {
            composable(ROUTE_HOME) {
                HomeScreen(
                    uiState = uiState,
                    onLaunchApp = viewModel::launchApp,
                    onOpenControlCenter = viewModel::openControlCenter,
                    onOpenAppDrawer = { navController.navigate(ROUTE_APP_DRAWER) },
                    onOpenSettings = navigateToSettingsGuarded,
                    onOpenStats = navigateToStats,
                    onOpenAllowedApps = navigateToAllowedAppsGuarded,
                    onOpenDialer = viewModel::openDialer,
                    onDismissBlockedAlert = viewModel::dismissBlockedAppAlert
                )
            }

            composable(ROUTE_APP_DRAWER) {
                AppDrawerScreen(
                    uiState = uiState,
                    onBack = { navController.popBackStack() },
                    onLaunchApp = viewModel::launchApp,
                    onOpenSettings = navigateToSettingsGuarded
                )
            }

            composable(ROUTE_SETTINGS) {
                SettingsScreen(
                    uiState = uiState,
                    onBack = { navController.popBackStack() },
                    onSelectTestDuration = viewModel::setTestDetoxDurationMinutes,
                    onStartTestDetox = viewModel::startStrictTestDetox,
                    onCopyAdbCommand = viewModel::copyAdbActivationCommand,
                    onRefreshDeviceOwner = viewModel::refreshDeviceOwnerStatus,
                    onClearDeviceOwner = viewModel::clearDeviceOwner,
                    onSetScheduleEnabled = viewModel::setScheduleEnabled,
                    onSetCategoryScheduleMode = viewModel::setCategoryScheduleMode,
                    onSetStartTime = viewModel::setStartTime,
                    onSetEndTime = viewModel::setEndTime,
                    onApplyPreset = viewModel::applySchedulePreset,
                    onOpenAllowedApps = navigateToAllowedAppsGuarded,
                    onOpenStats = navigateToStats,
                    onOpenHomeLauncherSettings = viewModel::openHomeLauncherSettings,
                    onToggleWebFilteredPackage = viewModel::toggleWebFilteredPackage,
                    onResetWebFilteredPackages = viewModel::resetWebFilteredPackagesToDefault,
                    onSetDarkMode = viewModel::setDarkMode,
                    onSetShowMonochromeIcons = viewModel::setShowMonochromeIcons,
                    onSetUse24HourClock = viewModel::setUse24HourClock
                )
            }

            composable(ROUTE_ALLOWED_APPS) {
                AllowedAppsScreen(
                    uiState = uiState,
                    onBack = { navController.popBackStack() },
                    onToggleAppInCategory = viewModel::toggleAppInCategory,
                    onSetAppCategories = viewModel::setAppCategories,
                    onUpdateCategorySchedule = viewModel::updateCategorySchedule,
                    onAddCategory = viewModel::addCategory,
                    onRenameCategory = viewModel::renameCategory,
                    onDeleteCategory = viewModel::deleteCategory,
                    onSelectEssentials = viewModel::selectEssentialApps,
                    onClearAll = viewModel::clearAllAllowedApps
                )
            }

            composable(ROUTE_STATS) {
                DetoxStatsScreen(
                    uiState = uiState,
                    onBack = { navController.popBackStack() },
                    onSelectDay = viewModel::selectStatsDay,
                    onRefresh = viewModel::refreshUsageStats,
                    onRequestUsagePermission = viewModel::requestUsageStatsPermission
                )
            }
        }

        // Custom Monochrome Control Center Overlay
        ControlCenterOverlay(
            visible = uiState.isControlCenterOpen,
            clockText = uiState.clockText,
            dateText = uiState.dateText,
            controlState = uiState.controlState,
            scheduleStatus = uiState.scheduleStatus,
            statsState = uiState.statsState,
            isDarkMode = uiState.preferences.isDarkMode,
            onDismiss = viewModel::closeControlCenter,
            onToggleWifi = viewModel::toggleWifi,
            onToggleMobileData = viewModel::toggleMobileData,
            onToggleBluetooth = {
                viewModel.toggleBluetooth(
                    onRequestBluetoothPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        }
                    }
                )
            },
            onToggleFlashlight = viewModel::toggleFlashlight,
            onCycleRingerMode = viewModel::cycleRingerMode,
            onToggleDarkMode = viewModel::toggleDarkMode,
            onStartTestDetox = viewModel::startStrictTestDetox,
            onBrightnessChange = viewModel::setAppBrightness,
            onOpenDisplaySettings = viewModel::openDisplaySettings,
            onMediaVolumeChange = viewModel::setMediaVolume,
            onOpenCamera = viewModel::openCamera,
            onOpenAlarms = viewModel::openAlarms,
            onOpenStats = navigateToStats,
            onOpenDetoxSettings = navigateToSettingsGuarded,
            onOpenSystemSettings = viewModel::openSystemSettings
        )

        if (uiState.showSettingsLockedDialog) {
            SettingsLockedDialog(
                uiState = uiState,
                onDismiss = viewModel::dismissSettingsLockedDialog
            )
        }

        // Monochrome Snackbar feedback host
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 72.dp)
        ) { data ->
            Snackbar(
                snackbarData = data,
                shape = RoundedCornerShape(14.dp),
                containerColor = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface
            )
        }
    }
}
