package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.admin.DetoxDeviceAdminReceiver
import com.example.admin.DeviceOwnerLockManager
import com.example.data.DetoxPreferencesRepository
import com.example.data.DeviceControlRepository
import com.example.data.DeviceControlState
import com.example.data.InstalledAppsRepository
import com.example.data.ToggleResult
import com.example.data.UsageStatsRepository
import com.example.model.DefaultAppCategories
import com.example.model.DetoxPreferences
import com.example.model.DetoxScheduleCalculator
import com.example.model.DetoxScheduleStatus
import com.example.model.DetoxStatsUiState
import com.example.model.InstalledApp
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class ClockSnapshot(
    val hour24: Int,
    val minute: Int,
    val dayOfWeek: Int,
    val dayOfMonth: Int,
    val monthZeroBased: Int,
    val epochMs: Long
) {
    fun formatClock(use24Hour: Boolean): String {
        return if (use24Hour) {
            String.format(Locale.US, "%02d:%02d", hour24, minute)
        } else {
            val h12 = when {
                hour24 == 0 -> 12
                hour24 > 12 -> hour24 - 12
                else -> hour24
            }
            val suffix = if (hour24 < 12) "SA" else "CH"
            String.format(Locale.US, "%d:%02d %s", h12, minute, suffix)
        }
    }

    fun formatVietnameseDate(): String {
        val dayName = when (dayOfWeek) {
            Calendar.MONDAY -> "Thứ Hai"
            Calendar.TUESDAY -> "Thứ Ba"
            Calendar.WEDNESDAY -> "Thứ Tư"
            Calendar.THURSDAY -> "Thứ Năm"
            Calendar.FRIDAY -> "Thứ Sáu"
            Calendar.SATURDAY -> "Thứ Bảy"
            else -> "Chủ Nhật"
        }
        val month = monthZeroBased + 1
        return "$dayName, $dayOfMonth Thg $month"
    }

    companion object {
        fun now(): ClockSnapshot {
            val cal = Calendar.getInstance()
            return ClockSnapshot(
                hour24 = cal.get(Calendar.HOUR_OF_DAY),
                minute = cal.get(Calendar.MINUTE),
                dayOfWeek = cal.get(Calendar.DAY_OF_WEEK),
                dayOfMonth = cal.get(Calendar.DAY_OF_MONTH),
                monthZeroBased = cal.get(Calendar.MONTH),
                epochMs = cal.timeInMillis
            )
        }
    }
}

data class LauncherUiState(
    val isLoadingApps: Boolean = true,
    val clockText: String = "00:00",
    val dateText: String = "",
    val preferences: DetoxPreferences = DetoxPreferences(),
    val scheduleStatus: DetoxScheduleStatus = DetoxScheduleCalculator.computeStatus(
        DetoxPreferences(), 12, 0
    ),
    val allInstalledApps: List<InstalledApp> = emptyList(),
    val visibleApps: List<InstalledApp> = emptyList(),
    val homeApps: List<InstalledApp> = emptyList(),
    val activeAllowedPackages: Set<String> = emptySet(),
    val activeCategoryNames: List<String> = emptyList(),
    val hiddenAppsCount: Int = 0,
    val isDefaultLauncher: Boolean = false,
    val isDeviceOwnerActive: Boolean = false,
    val adbActivationCommand: String = "",
    val blockedAppAlertName: String? = null,
    val showSettingsLockedDialog: Boolean = false,
    val controlState: DeviceControlState = DeviceControlState(),
    val isControlCenterOpen: Boolean = false,
    val statsState: DetoxStatsUiState = DetoxStatsUiState(),
    val restrictedBrowserPackages: Set<String> = emptySet(),
    val feedbackMessage: String? = null
)

class LauncherViewModel(application: Application) : AndroidViewModel(application) {

    private val prefsRepo = DetoxPreferencesRepository(application)
    private val appsRepo = InstalledAppsRepository(application)
    private val controlRepo = DeviceControlRepository(application)
    private val usageStatsRepo = UsageStatsRepository(application)

    private val adbCommand: String = DetoxDeviceAdminReceiver.getAdbActivationCommand(application)

    private val _installedApps = MutableStateFlow<List<InstalledApp>>(emptyList())
    private val _browserPackages = MutableStateFlow(
        InstalledAppsRepository.resolveInstalledBrowserPackages(application)
    )
    private val _isLoadingApps = MutableStateFlow(true)
    private val _clock = MutableStateFlow(ClockSnapshot.now())
    private val _isDefaultLauncher = MutableStateFlow(appsRepo.isDefaultHomeLauncher())
    private val _isDeviceOwnerActive = MutableStateFlow(
        DeviceOwnerLockManager.isDeviceOwner(application)
    )
    private val _blockedAppAlertName = MutableStateFlow<String?>(null)
    private val _showSettingsLockedDialog = MutableStateFlow(false)
    private val _isControlCenterOpen = MutableStateFlow(false)
    private val _statsState = MutableStateFlow(
        DetoxStatsUiState(hasUsagePermission = usageStatsRepo.hasUsageStatsPermission())
    )
    private val _feedbackMessage = MutableStateFlow<String?>(null)

    private val coreDataFlow = combine(
        prefsRepo.preferencesFlow,
        _installedApps,
        _clock,
        _isLoadingApps
    ) { prefs, apps, clock, loading ->
        Quadruple(prefs, apps, clock, loading)
    }

    private val lockUiStateFlow = combine(
        _isDefaultLauncher,
        _isDeviceOwnerActive,
        _blockedAppAlertName,
        _showSettingsLockedDialog
    ) { isDefault, deviceOwnerActive, blockedAlert, showSettingsLocked ->
        Quadruple(isDefault, deviceOwnerActive, blockedAlert, showSettingsLocked)
    }

    private val statsAndMessageFlow = combine(
        _statsState,
        _feedbackMessage
    ) { stats, message ->
        stats to message
    }

    private val auxStateFlow = combine(
        lockUiStateFlow,
        controlRepo.state,
        _isControlCenterOpen,
        statsAndMessageFlow
    ) { lockInfo, control, ccOpen, statsAndMessage ->
        Quadruple(lockInfo, control, ccOpen, statsAndMessage)
    }

    val uiState: StateFlow<LauncherUiState> = combine(coreDataFlow, auxStateFlow) { core, aux ->
        val (prefs, apps, clock, loading) = core
        val (lockInfo, control, ccOpen, statsAndMessage) = aux
        val (stats, message) = statsAndMessage
        val (isDefault, deviceOwnerActive, blockedAlert, showSettingsLocked) = lockInfo

        val status = DetoxScheduleCalculator.computeStatus(
            prefs = prefs,
            nowHour = clock.hour24,
            nowMinute = clock.minute,
            nowEpochMs = clock.epochMs
        )

        // Core Strict Detox Filtering Rule (Category & Time-Window Aware):
        // - System Settings & Web Browsers are NEVER allowed during active Detox.
        // - When Detox is active, ONLY apps belonging to categories whose schedule covers
        //   the current clock time are visible & unlocked.
        // - Outside Detox hours, ALL installed apps are shown.
        val knownBrowsers = _browserPackages.value
        val mainCategory = prefs.appCategories
            .firstOrNull { it.id == DefaultAppCategories.ID_MAIN }
        val mainCategoryPackages = mainCategory?.packages.orEmpty()
        val effectiveCategoryPackages = prefs.effectiveAllowedPackages(
            status = status,
            hour24 = clock.hour24,
            minute = clock.minute
        )
        val activeCategories = prefs.activeCategoriesAt(clock.hour24, clock.minute)
        val resolvedActiveCategoryNames = if (status.isTestDetoxActive) {
            listOf(mainCategory?.name ?: "Chính")
        } else {
            activeCategories.filter { it.packages.isNotEmpty() }.map { it.name }
        }
        val activeAllowedClean = effectiveCategoryPackages.filterTo(LinkedHashSet()) { pkg ->
            !InstalledAppsRepository.isRestrictedSettingsPackage(pkg) &&
                pkg !in knownBrowsers &&
                !InstalledAppsRepository.isKnownBrowserPackage(pkg)
        }

        val activeAllowedApps = apps.filter { it.packageName in activeAllowedClean }
        val allConfiguredPackages = prefs.allConfiguredAllowedPackages()
        val pinnedHomeCandidates = apps.filter { app ->
            val pkg = app.packageName
            !InstalledAppsRepository.isRestrictedSettingsPackage(pkg) &&
                pkg !in knownBrowsers &&
                !InstalledAppsRepository.isKnownBrowserPackage(pkg) &&
                (pkg in mainCategoryPackages || (mainCategoryPackages.isEmpty() && pkg in allConfiguredPackages))
        }

        val visibleApps = if (status.isDetoxActive) activeAllowedApps else apps
        val hiddenCount = (apps.size - activeAllowedApps.size).coerceAtLeast(0)

        val homeApps = when {
            status.isDetoxActive -> activeAllowedApps
            pinnedHomeCandidates.isNotEmpty() -> pinnedHomeCandidates.take(8)
            else -> apps.take(7)
        }

        LauncherUiState(
            isLoadingApps = loading,
            clockText = clock.formatClock(prefs.use24HourClock),
            dateText = clock.formatVietnameseDate(),
            preferences = prefs,
            scheduleStatus = status,
            allInstalledApps = apps,
            visibleApps = visibleApps,
            homeApps = homeApps,
            activeAllowedPackages = activeAllowedClean,
            activeCategoryNames = resolvedActiveCategoryNames,
            hiddenAppsCount = hiddenCount,
            isDefaultLauncher = isDefault,
            isDeviceOwnerActive = deviceOwnerActive,
            adbActivationCommand = adbCommand,
            blockedAppAlertName = blockedAlert,
            showSettingsLockedDialog = showSettingsLocked && status.isDetoxActive,
            controlState = control,
            isControlCenterOpen = ccOpen,
            statsState = stats,
            restrictedBrowserPackages = knownBrowsers,
            feedbackMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LauncherUiState(adbActivationCommand = adbCommand)
    )

    init {
        refreshInstalledApps()
        startClockTicker()
        viewModelScope.launch {
            DeviceOwnerLockManager.healSystemPackagesIfOwner(getApplication())
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
        }
        refreshUsageStats()
    }

    private fun startClockTicker() {
        viewModelScope.launch {
            var lastDetoxActive: Boolean? = null
            var lastActiveAllowed: Set<String>? = null
            while (isActive) {
                val now = ClockSnapshot.now()
                _clock.value = now
                val currentPrefs = prefsRepo.preferencesFlow.first()
                if (currentPrefs.testDetoxEndTimeMs in 1..now.epochMs) {
                    prefsRepo.clearExpiredTestDetox(now.epochMs)
                    _blockedAppAlertName.value = null
                    _showSettingsLockedDialog.value = false
                    DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
                    showFeedback("Hết thời gian Test Detox · Đã mở khóa tất cả ứng dụng")
                } else {
                    val statusNow = DetoxScheduleCalculator.computeStatus(
                        prefs = currentPrefs,
                        nowHour = now.hour24,
                        nowMinute = now.minute,
                        nowEpochMs = now.epochMs
                    )
                    val activeNow = statusNow.isDetoxActive
                    val allowedNow = currentPrefs.effectiveAllowedPackages(statusNow, now.hour24, now.minute)
                    val changedDetox = lastDetoxActive != null && lastDetoxActive != activeNow
                    val changedCategoryWindow = activeNow &&
                        lastActiveAllowed != null &&
                        lastActiveAllowed != allowedNow
                    if (changedDetox || changedCategoryWindow) {
                        DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
                    }
                    lastDetoxActive = activeNow
                    lastActiveAllowed = allowedNow
                }
                val tickDelay = if (currentPrefs.testDetoxEndTimeMs > now.epochMs) 1_000L else 5_000L
                delay(tickDelay)
            }
        }
    }

    private fun syncOsLockState() {
        viewModelScope.launch {
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
        }
    }

    fun onTimeTick() {
        _clock.value = ClockSnapshot.now()
        syncOsLockState()
    }

    fun onResumeRefresh() {
        DeviceOwnerLockManager.clearTemporaryConnectivityPanelIfReturned()
        _clock.value = ClockSnapshot.now()
        _isDefaultLauncher.value = appsRepo.isDefaultHomeLauncher()
        _isDeviceOwnerActive.value = DeviceOwnerLockManager.isDeviceOwner(getApplication())
        controlRepo.refresh()
        refreshInstalledApps()
        syncOsLockState()
        refreshUsageStats()
    }

    fun refreshUsageStats() {
        viewModelScope.launch {
            val hasPerm = usageStatsRepo.hasUsageStatsPermission()
            _statsState.update { it.copy(hasUsagePermission = hasPerm, isLoading = true) }
            val prefs = prefsRepo.preferencesFlow.first()
            val apps = _installedApps.value.ifEmpty { appsRepo.loadInstalledApps() }
            val reports = usageStatsRepo.loadRecentDaysReports(
                days = 7,
                prefs = prefs,
                installedApps = apps
            )
            _statsState.update { current ->
                val defaultIndex = (reports.size - 1).coerceAtLeast(0)
                val nextIndex = if (current.reports.isEmpty()) {
                    defaultIndex
                } else {
                    current.selectedDayIndex.coerceIn(0, defaultIndex)
                }
                current.copy(
                    hasUsagePermission = hasPerm,
                    isLoading = false,
                    selectedDayIndex = nextIndex,
                    reports = reports,
                    lastUpdatedEpochMs = System.currentTimeMillis()
                )
            }
        }
    }

    fun selectStatsDay(index: Int) {
        _statsState.update { current ->
            val maxIdx = (current.reports.size - 1).coerceAtLeast(0)
            current.copy(selectedDayIndex = index.coerceIn(0, maxIdx))
        }
    }

    fun requestUsageStatsPermission() {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        if (!usageStatsRepo.openUsageAccessSettings()) {
            showFeedback("Mở Cài đặt > Quyền truy cập sử dụng để cấp quyền cho Tĩnh Detox")
        }
    }

    fun onBlockedAppIntercepted(appLabel: String) {
        _blockedAppAlertName.value = appLabel
    }

    fun dismissBlockedAppAlert() {
        _blockedAppAlertName.value = null
    }

    fun requestOpenSettings(onAllowed: () -> Unit) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
        } else {
            onAllowed()
        }
    }

    fun dismissSettingsLockedDialog() {
        _showSettingsLockedDialog.value = false
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            _browserPackages.value = InstalledAppsRepository.resolveInstalledBrowserPackages(getApplication())
            val apps = appsRepo.loadInstalledApps()
            _installedApps.value = apps
            _isLoadingApps.value = false

            val currentPrefs = prefsRepo.preferencesFlow.first()
            if (!currentPrefs.hasSeededInitialAllowlist && apps.isNotEmpty()) {
                val essentials = appsRepo.detectEssentialPackages(apps)
                prefsRepo.seedInitialAllowedPackagesIfNeeded(essentials)
            }
        }
    }

    fun launchApp(app: InstalledApp) {
        val current = uiState.value
        val isRestrictedSettings =
            InstalledAppsRepository.isRestrictedSettingsPackage(app.packageName)
        val isRestrictedBrowser =
            app.packageName in _browserPackages.value ||
                InstalledAppsRepository.isKnownBrowserPackage(app.packageName)
        if (current.scheduleStatus.isDetoxActive &&
            (isRestrictedSettings || isRestrictedBrowser || app.packageName !in current.activeAllowedPackages)
        ) {
            _blockedAppAlertName.value = when {
                isRestrictedSettings -> "Cài đặt hệ thống"
                isRestrictedBrowser -> "Trình duyệt web (${app.label})"
                else -> app.label
            }
            return
        }
        val launched = appsRepo.launchApp(app)
        if (!launched) {
            showFeedback("Không thể mở ${app.label}")
        }
    }

    // --- Control Center Actions (Strictly Guarded during Detox) ---

    fun openControlCenter() {
        controlRepo.refresh()
        _clock.value = ClockSnapshot.now()
        _isControlCenterOpen.value = true
    }

    fun closeControlCenter() {
        _isControlCenterOpen.value = false
    }

    fun toggleFlashlight() {
        val error = controlRepo.toggleFlashlight()
        if (error != null) showFeedback(error)
    }

    fun cycleRingerMode() {
        val message = controlRepo.cycleRingerMode()
        if (message != null) showFeedback(message)
    }

    fun setMediaVolume(volume: Int) {
        controlRepo.setMediaVolume(volume)
    }

    fun setAppBrightness(brightness: Float) {
        controlRepo.setAppBrightness(brightness)
    }

    fun toggleWifi() {
        val isDetoxActive = uiState.value.scheduleStatus.isDetoxActive
        when (val result = controlRepo.toggleWifi(isDetoxActive)) {
            is ToggleResult.Success -> {
                viewModelScope.launch {
                    delay(400L)
                    controlRepo.refresh()
                }
            }
            is ToggleResult.FallbackOpened -> Unit
            is ToggleResult.NeedsBluetoothPermission -> Unit
            is ToggleResult.NeedsConnectivityPanel -> Unit
            is ToggleResult.Failed -> showFeedback(result.message)
        }
    }

    fun toggleMobileData() {
        val isDetoxActive = uiState.value.scheduleStatus.isDetoxActive
        when (val result = controlRepo.toggleMobileData(isDetoxActive)) {
            is ToggleResult.Success -> {
                viewModelScope.launch {
                    delay(400L)
                    controlRepo.refresh()
                }
            }
            is ToggleResult.NeedsConnectivityPanel -> {
                viewModelScope.launch {
                    DeviceOwnerLockManager.prepareConnectivityPanelForDetox(getApplication())
                    if (!controlRepo.openMobileDataPanel()) {
                        DeviceOwnerLockManager.clearTemporaryConnectivityPanel()
                        DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
                        showFeedback("Không thể mở bảng Dữ liệu di động lúc này")
                    }
                }
            }
            is ToggleResult.FallbackOpened -> Unit
            is ToggleResult.NeedsBluetoothPermission -> Unit
            is ToggleResult.Failed -> showFeedback(result.message)
        }
    }

    fun toggleBluetooth(onRequestBluetoothPermission: () -> Unit) {
        val isDetoxActive = uiState.value.scheduleStatus.isDetoxActive
        when (val result = controlRepo.toggleBluetooth(isDetoxActive)) {
            is ToggleResult.Success -> {
                viewModelScope.launch {
                    delay(400L)
                    controlRepo.refresh()
                }
            }
            is ToggleResult.NeedsBluetoothPermission -> onRequestBluetoothPermission()
            is ToggleResult.FallbackOpened -> Unit
            is ToggleResult.NeedsConnectivityPanel -> Unit
            is ToggleResult.Failed -> showFeedback(result.message)
        }
    }

    fun onBluetoothPermissionResult(granted: Boolean) {
        if (granted) {
            toggleBluetooth(onRequestBluetoothPermission = {
                showFeedback("Cần quyền Thiết bị ở gần để bật/tắt Bluetooth")
            })
        } else {
            showFeedback("Cần cấp quyền Thiết bị ở gần để bật/tắt Bluetooth")
        }
    }

    fun openDisplaySettings() {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            showFeedback("Cài đặt hệ thống bị khóa trong thời gian Detox")
            return
        }
        controlRepo.openDisplaySettings()
    }

    fun openSystemSettings() {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        controlRepo.openSystemSettings()
    }

    fun openHomeLauncherSettings() {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        if (!controlRepo.openHomeLauncherSettings()) {
            showFeedback("Mở Cài đặt > Ứng dụng mặc định để chọn Tĩnh Detox")
        }
    }

    fun copyAdbActivationCommand() {
        if (controlRepo.copyToClipboard("Lệnh kích hoạt Device Owner Tĩnh Detox", adbCommand)) {
            showFeedback("Đã sao chép lệnh ADB kích hoạt Device Owner")
        } else {
            showFeedback("Không thể sao chép vào bộ nhớ tạm")
        }
    }

    fun refreshDeviceOwnerStatus() {
        val active = DeviceOwnerLockManager.isDeviceOwner(getApplication())
        _isDeviceOwnerActive.value = active
        syncOsLockState()
        showFeedback(
            if (active) "Device Owner đã kích hoạt thành công"
            else "Chưa kích hoạt Device Owner · Hãy chạy lệnh ADB trên máy tính"
        )
    }

    fun clearDeviceOwner() {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        viewModelScope.launch {
            val cleared = DeviceOwnerLockManager.clearDeviceOwner(getApplication())
            _isDeviceOwnerActive.value = DeviceOwnerLockManager.isDeviceOwner(getApplication())
            showFeedback(
                if (cleared) "Đã gỡ quyền Device Owner · Có thể gỡ cài đặt app bình thường"
                else "Không thể gỡ quyền Device Owner lúc này"
            )
        }
    }

    fun openDialer() {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            val dialerAllowed = hasAllowedPackageMatching("dialer", "phone", "telecom")
            if (!dialerAllowed) {
                _blockedAppAlertName.value = "Điện thoại"
                return
            }
        }
        if (!controlRepo.openDialer()) {
            showFeedback("Không tìm thấy ứng dụng Điện thoại")
        }
    }

    fun openCamera() {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            val cameraAllowed = hasAllowedPackageMatching("camera")
            if (!cameraAllowed) {
                _blockedAppAlertName.value = "Máy ảnh"
                return
            }
        }
        if (!controlRepo.openCamera()) {
            showFeedback("Không tìm thấy ứng dụng Máy ảnh")
        }
    }

    fun openAlarms() {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            val clockAllowed = hasAllowedPackageMatching("clock", "alarm", "deskclock")
            if (!clockAllowed) {
                _blockedAppAlertName.value = "Đồng hồ"
                return
            }
        }
        if (!controlRepo.openAlarms()) {
            showFeedback("Không tìm thấy ứng dụng Đồng hồ")
        }
    }

    private fun hasAllowedPackageMatching(vararg keywords: String): Boolean {
        val allowed = uiState.value.activeAllowedPackages
        return allowed.any { pkg ->
            val lower = pkg.lowercase(Locale.US)
            keywords.any { kw -> lower.contains(kw) }
        }
    }

    // --- Detox Schedule & Preferences (Guarded against edits during active Detox) ---

    fun setScheduleEnabled(enabled: Boolean) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        viewModelScope.launch {
            prefsRepo.setScheduleEnabled(enabled)
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
        }
    }

    fun setCategoryScheduleMode(enabled: Boolean) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        viewModelScope.launch {
            prefsRepo.setCategoryScheduleMode(enabled)
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
        }
    }

    fun setStartTime(hour: Int, minute: Int) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        viewModelScope.launch {
            prefsRepo.setStartTime(hour, minute)
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
        }
    }

    fun setEndTime(hour: Int, minute: Int) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        viewModelScope.launch {
            prefsRepo.setEndTime(hour, minute)
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
        }
    }

    fun applySchedulePreset(startHour: Int, startMinute: Int, endHour: Int, endMinute: Int) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        viewModelScope.launch {
            prefsRepo.setScheduleRange(startHour, startMinute, endHour, endMinute)
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
            showFeedback(
                "Đã đặt lịch ${DetoxScheduleCalculator.formatTime(startHour, startMinute)} – " +
                    DetoxScheduleCalculator.formatTime(endHour, endMinute)
            )
        }
    }

    fun setTestDetoxDurationMinutes(minutes: Int) {
        if (uiState.value.scheduleStatus.isDetoxActive) return
        viewModelScope.launch {
            prefsRepo.setTestDetoxDurationMinutes(minutes)
        }
    }

    fun startStrictTestDetox() {
        val current = uiState.value
        if (current.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        val durationMin = current.preferences.testDetoxDurationMinutes
        viewModelScope.launch {
            prefsRepo.startTestDetox(durationMin)
            _clock.value = ClockSnapshot.now()
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
            showFeedback("Đã kích hoạt khóa nghiêm ngặt Test Detox ($durationMin phút)")
        }
    }

    fun toggleAppInCategory(categoryId: String, packageName: String) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        if (InstalledAppsRepository.isRestrictedSettingsPackage(packageName)) {
            showFeedback("Cài đặt hệ thống luôn bị khóa nghiêm ngặt trong thời gian Detox")
            return
        }
        if (packageName in _browserPackages.value ||
            InstalledAppsRepository.isKnownBrowserPackage(packageName)
        ) {
            showFeedback("Trình duyệt web luôn bị khóa trong giờ Detox để chặn mở link web")
            return
        }
        viewModelScope.launch {
            prefsRepo.togglePackageInCategory(categoryId, packageName)
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
        }
    }

    fun setAppCategories(packageName: String, categoryIds: Set<String>) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        if (InstalledAppsRepository.isRestrictedSettingsPackage(packageName)) {
            showFeedback("Cài đặt hệ thống luôn bị khóa nghiêm ngặt trong thời gian Detox")
            return
        }
        if (packageName in _browserPackages.value ||
            InstalledAppsRepository.isKnownBrowserPackage(packageName)
        ) {
            showFeedback("Trình duyệt web luôn bị khóa trong giờ Detox để chặn mở link web")
            return
        }
        viewModelScope.launch {
            prefsRepo.setPackageCategories(packageName, categoryIds)
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
        }
    }

    fun updateCategorySchedule(
        categoryId: String,
        enabled: Boolean? = null,
        allDay: Boolean? = null,
        startHour: Int? = null,
        startMinute: Int? = null,
        endHour: Int? = null,
        endMinute: Int? = null
    ) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        viewModelScope.launch {
            prefsRepo.updateCategorySchedule(
                categoryId = categoryId,
                enabled = enabled,
                allDay = allDay,
                startHour = startHour,
                startMinute = startMinute,
                endHour = endHour,
                endMinute = endMinute
            )
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
        }
    }

    fun addCategory(name: String, onCreated: (String) -> Unit = {}) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        val clean = name.trim()
        if (clean.isEmpty()) {
            showFeedback("Vui lòng nhập tên mục ứng dụng")
            return
        }
        viewModelScope.launch {
            val created = prefsRepo.addCategory(clean)
            if (created != null) {
                DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
                onCreated(created.id)
                showFeedback("Đã thêm mục \"${created.name}\"")
            }
        }
    }

    fun renameCategory(categoryId: String, newName: String) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        val clean = newName.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            prefsRepo.renameCategory(categoryId, clean)
            showFeedback("Đã đổi tên thành \"$clean\"")
        }
    }

    fun deleteCategory(categoryId: String, onDeleted: () -> Unit = {}) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        if (categoryId == DefaultAppCategories.ID_MAIN) {
            showFeedback("Không thể xóa mục Chính (dùng mặc định cho Test Detox)")
            return
        }
        viewModelScope.launch {
            prefsRepo.deleteCategory(categoryId)
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
            onDeleted()
            showFeedback("Đã xóa mục ứng dụng")
        }
    }

    fun selectEssentialApps(categoryId: String = DefaultAppCategories.ID_MAIN) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        viewModelScope.launch {
            val essentials = appsRepo.detectEssentialPackages(_installedApps.value)
            prefsRepo.addPackagesToCategory(categoryId, essentials)
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
            val targetName = uiState.value.preferences.appCategories
                .firstOrNull { it.id == categoryId }?.name ?: "Chính"
            showFeedback("Đã thêm ${essentials.size} ứng dụng cơ bản vào mục $targetName")
        }
    }

    fun clearAllAllowedApps(categoryId: String? = null) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        viewModelScope.launch {
            prefsRepo.clearCategoryPackages(categoryId)
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
            showFeedback(
                if (categoryId == null) "Đã bỏ chọn tất cả ứng dụng"
                else "Đã bỏ chọn các ứng dụng trong mục này"
            )
        }
    }

    fun toggleWebFilteredPackage(packageName: String) {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        if (com.example.vpn.WebDomainPolicy.shouldBypassVpnForPackage(packageName)) {
            showFeedback("Ứng dụng ngân hàng/bản đồ/hệ thống luôn đi thẳng mạng để tránh lỗi")
            return
        }
        viewModelScope.launch {
            prefsRepo.toggleWebFilteredPackage(packageName)
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
        }
    }

    fun resetWebFilteredPackagesToDefault() {
        if (uiState.value.scheduleStatus.isDetoxActive) {
            _showSettingsLockedDialog.value = true
            return
        }
        viewModelScope.launch {
            prefsRepo.resetWebFilteredPackagesToDefault()
            DeviceOwnerLockManager.syncLockStateAndScheduleNext(getApplication())
            showFeedback("Đã khôi phục danh sách lọc link mặc định (Zalo, MXH)")
        }
    }

    fun setDarkMode(dark: Boolean) {
        viewModelScope.launch { prefsRepo.setDarkMode(dark) }
    }

    fun toggleDarkMode() {
        setDarkMode(!uiState.value.preferences.isDarkMode)
    }

    fun setShowMonochromeIcons(show: Boolean) {
        viewModelScope.launch { prefsRepo.setShowMonochromeIcons(show) }
    }

    fun setUse24HourClock(use24Hour: Boolean) {
        viewModelScope.launch { prefsRepo.setUse24HourClock(use24Hour) }
    }

    fun clearFeedback() {
        _feedbackMessage.value = null
    }

    private fun showFeedback(msg: String) {
        _feedbackMessage.value = msg
    }

    override fun onCleared() {
        super.onCleared()
        controlRepo.cleanup()
    }

    private data class Quadruple<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D
    )
}
