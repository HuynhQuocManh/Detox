package com.example.admin

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import com.example.MainActivity
import com.example.WebLinkBlockedActivity
import com.example.data.DetoxPreferencesRepository
import com.example.data.InstalledAppsRepository
import com.example.model.DetoxPreferences
import com.example.model.DetoxScheduleCalculator
import com.example.model.DetoxScheduleStatus
import com.example.vpn.DetoxWebFilterVpnService
import com.example.vpn.WebDomainPolicy
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object DeviceOwnerLockManager {

    private const val ALARM_REQUEST_CODE = 7019
    private const val PANEL_BYPASS_TIMEOUT_MS = 20_000L
    private const val PACKAGE_BATCH_SIZE = 80

    private val panelScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    @Volatile
    private var temporaryConnectivityPackages: Set<String> = emptySet()

    @Volatile
    private var temporaryConnectivityOpenedAtMs: Long = 0L

    @Volatile
    private var temporaryConnectivityExpiresAtMs: Long = 0L

    private var panelRelockJob: Job? = null

    private val DETOX_USER_RESTRICTIONS = buildList {
        add(UserManager.DISALLOW_CONFIG_DATE_TIME)
        add(UserManager.DISALLOW_APPS_CONTROL)
        add(UserManager.DISALLOW_UNINSTALL_APPS)
        add(UserManager.DISALLOW_CONFIG_VPN)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            add(UserManager.DISALLOW_CONFIG_PRIVATE_DNS)
        }
    }

    private val RESTRICTIONS_TO_CLEAR = DETOX_USER_RESTRICTIONS + listOf(
        UserManager.DISALLOW_SAFE_BOOT,
        UserManager.DISALLOW_INSTALL_APPS
    )

    fun isDeviceOwner(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return false
        return runCatching { dpm.isDeviceOwnerApp(context.packageName) }.getOrDefault(false)
    }

    fun ensureBluetoothPermissionGrantedIfOwner(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (!isDeviceOwner(context)) return
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return
        val admin = DetoxDeviceAdminReceiver.getComponentName(context)
        runCatching {
            dpm.setPermissionGrantState(
                admin,
                context.packageName,
                Manifest.permission.BLUETOOTH_CONNECT,
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
            )
        }
    }

    /**
     * Exits any lingering LockTask / Kiosk pinning from older app versions so Xiaomi MIUI/HyperOS
     * and Android navigation gestures never hit a black-screen LockTask deadlock.
     */
    fun stopLockTaskIfActive(activity: Activity) {
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return
        runCatching {
            if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
                activity.stopLockTask()
            }
        }
        if (isDeviceOwner(activity)) {
            val dpm = activity.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            val admin = DetoxDeviceAdminReceiver.getComponentName(activity)
            runCatching { dpm?.setLockTaskPackages(admin, emptyArray()) }
        }
    }

    /**
     * Immediately heals any core OS / MIUI / OEM Launcher / Settings / Security packages that may
     * have been hidden or suspended by an older version before reboot or app upgrade.
     */
    suspend fun healSystemPackagesIfOwner(context: Context) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (!isDeviceOwner(appContext)) return@withContext
        val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return@withContext
        val admin = DetoxDeviceAdminReceiver.getComponentName(appContext)
        val prefsRepo = DetoxPreferencesRepository(appContext)
        val prefs = runCatching { prefsRepo.preferencesFlow.first() }.getOrNull()

        val allSnapshots = resolveAllPackageSnapshots(appContext)
        val homeLaunchers = resolveHomeLauncherPackages(appContext)
        val activeImes = getActiveImePackages(appContext)
        val browsers = InstalledAppsRepository.resolveInstalledBrowserPackages(appContext)
        val currentWebViewPkg = getCurrentWebViewPackageName()

        val protectedToRestore = LinkedHashSet<String>().apply {
            addAll(DeviceOwnerPackagePolicy.CORE_OS_EXEMPT_PACKAGES)
            addAll(homeLaunchers)
            addAll(activeImes)
            if (!currentWebViewPkg.isNullOrBlank()) add(currentWebViewPkg)
            for (snap in allSnapshots) {
                if (DeviceOwnerPackagePolicy.isProtectedFromSuspension(
                        packageName = snap.packageName,
                        ownPackage = appContext.packageName,
                        isSystemApp = snap.isSystemApp,
                        homeLauncherPackages = homeLaunchers,
                        activeImePackages = activeImes,
                        currentWebViewPackage = currentWebViewPkg,
                        browserPackages = browsers
                    )
                ) {
                    add(snap.packageName)
                }
            }
            remove(appContext.packageName)
        }

        val packagesToUnhide = LinkedHashSet<String>().apply {
            addAll(protectedToRestore)
            addAll(prefs?.hiddenPackages.orEmpty())
            addAll(allSnapshots.map { it.packageName })
            remove(appContext.packageName)
        }

        for (pkg in packagesToUnhide) {
            runCatching {
                if (dpm.isApplicationHidden(admin, pkg)) {
                    dpm.setApplicationHidden(admin, pkg, false)
                }
            }
        }
        unsuspendInBatches(dpm, admin, protectedToRestore)
        runCatching { dpm.setLockTaskPackages(admin, emptyArray()) }
        runCatching { dpm.clearUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT) }
        if (prefs?.hiddenPackages?.isNotEmpty() == true) {
            prefsRepo.setHiddenPackages(emptySet())
        }
    }

    suspend fun prepareConnectivityPanelForDetox(context: Context) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (!isDeviceOwner(appContext)) return@withContext
        val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return@withContext
        val admin = DetoxDeviceAdminReceiver.getComponentName(appContext)
        val panelPackages = resolveConnectivityPanelPackages(appContext) + "com.android.systemui"
        val now = System.currentTimeMillis()
        temporaryConnectivityPackages = panelPackages
        temporaryConnectivityOpenedAtMs = now
        temporaryConnectivityExpiresAtMs = now + PANEL_BYPASS_TIMEOUT_MS

        syncMutex.withLock {
            for (pkg in panelPackages) {
                runCatching { dpm.setApplicationHidden(admin, pkg, false) }
            }
            unsuspendInBatches(dpm, admin, panelPackages)
            // Temporarily re-enable status bar/panel interaction if needed for system panel
            runCatching { dpm.setStatusBarDisabled(admin, false) }
        }

        panelRelockJob?.cancel()
        panelRelockJob = panelScope.launch {
            delay(PANEL_BYPASS_TIMEOUT_MS)
            clearTemporaryConnectivityPanel()
            syncLockStateAndScheduleNext(appContext)
        }
    }

    fun clearTemporaryConnectivityPanelIfReturned() {
        val expiresAt = temporaryConnectivityExpiresAtMs
        if (expiresAt > 0L && System.currentTimeMillis() - temporaryConnectivityOpenedAtMs > 750L) {
            clearTemporaryConnectivityPanel()
        }
    }

    fun clearTemporaryConnectivityPanel() {
        panelRelockJob?.cancel()
        panelRelockJob = null
        temporaryConnectivityPackages = emptySet()
        temporaryConnectivityOpenedAtMs = 0L
        temporaryConnectivityExpiresAtMs = 0L
    }

    private fun activeConnectivityPanelBypass(): Set<String> {
        return if (System.currentTimeMillis() < temporaryConnectivityExpiresAtMs) {
            temporaryConnectivityPackages
        } else {
            emptySet()
        }
    }

    private fun resolveConnectivityPanelPackages(context: Context): Set<String> {
        val intents = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
            }
            add(Intent(Settings.ACTION_DATA_ROAMING_SETTINGS))
            add(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        }
        val flags = PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.MATCH_DISABLED_COMPONENTS
        val result = LinkedHashSet<String>()
        for (intent in intents) {
            val resolved = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.queryIntentActivities(
                        intent,
                        PackageManager.ResolveInfoFlags.of(flags.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.queryIntentActivities(intent, flags)
                }
            }.getOrDefault(emptyList())
            for (info in resolved) {
                val pkg = info.activityInfo?.packageName
                if (!pkg.isNullOrBlank() && pkg != context.packageName) {
                    result.add(pkg)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                intent.action == Settings.Panel.ACTION_INTERNET_CONNECTIVITY &&
                result.isNotEmpty()
            ) {
                break
            }
        }
        return result
    }

    private fun effectiveAllowedForEnforcement(
        prefs: DetoxPreferences,
        status: DetoxScheduleStatus,
        nowHour: Int,
        nowMinute: Int
    ): Set<String> {
        return prefs.effectiveAllowedPackages(status, nowHour, nowMinute)
    }

    suspend fun clearDeviceOwner(context: Context): Boolean = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val appContext = context.applicationContext
            val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                ?: return@withLock false
            if (!isDeviceOwner(appContext)) return@withLock false
            val admin = DetoxDeviceAdminReceiver.getComponentName(appContext)
            val prefsRepo = DetoxPreferencesRepository(appContext)
            val appsRepo = InstalledAppsRepository(appContext)
            val prefs = prefsRepo.preferencesFlow.first()
            runCatching {
                releaseDetoxLock(appContext, dpm, admin, prefs, prefsRepo, appsRepo)
                @Suppress("DEPRECATION")
                dpm.clearDeviceOwnerApp(appContext.packageName)
                true
            }.getOrDefault(false)
        }
    }

    /**
     * Synchronizes Android OS-level Device Owner lock state with current Detox schedule & timer
     * safely under [syncMutex]:
     * - Suspends ONLY non-protected user-facing apps & standalone browsers via setPackagesSuspended.
     * - NEVER calls setApplicationHidden(true) on any package (prevents MIUI/HyperOS boot hangs).
     * - Disables system Status Bar / Quick Settings shade via setStatusBarDisabled(true) instead of
     *   LockTask Kiosk pinning (prevents MIUI/HyperOS gesture/dialog black screens).
     * - Locks Tĩnh Detox as persistent default Home Launcher AND default http/https Web Link Blocker.
     * - Enforces Local DNS Firewall Always-On VPN ONLY for configured web-link apps (Zalo, MXH...).
     */
    suspend fun syncLockStateAndScheduleNext(context: Context): Boolean =
        withContext(Dispatchers.IO) {
            syncMutex.withLock {
                val appContext = context.applicationContext
                val prefsRepo = DetoxPreferencesRepository(appContext)
                val appsRepo = InstalledAppsRepository(appContext)

                val nowMs = System.currentTimeMillis()
                prefsRepo.clearExpiredTestDetox(nowMs)
                val prefs = prefsRepo.preferencesFlow.first()

                val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
                val status = DetoxScheduleCalculator.computeStatus(
                    prefs = prefs,
                    nowHour = cal.get(Calendar.HOUR_OF_DAY),
                    nowMinute = cal.get(Calendar.MINUTE),
                    nowEpochMs = nowMs
                )

                if (isDeviceOwner(appContext)) {
                    ensureBluetoothPermissionGrantedIfOwner(appContext)
                    val dpm =
                        appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                    val admin = DetoxDeviceAdminReceiver.getComponentName(appContext)
                    if (dpm != null) {
                        if (status.isDetoxActive) {
                            applyDetoxLock(
                                context = appContext,
                                dpm = dpm,
                                admin = admin,
                                prefs = prefs,
                                prefsRepo = prefsRepo,
                                appsRepo = appsRepo,
                                status = status,
                                nowHour = cal.get(Calendar.HOUR_OF_DAY),
                                nowMinute = cal.get(Calendar.MINUTE)
                            )
                        } else {
                            releaseDetoxLock(appContext, dpm, admin, prefs, prefsRepo, appsRepo)
                        }
                    }
                } else if (!status.isDetoxActive) {
                    setWebLinkBlockerEnabled(appContext, false)
                }

                scheduleNextTransitionAlarm(appContext, prefs, nowMs)
                status.isDetoxActive
            }
        }

    private suspend fun applyDetoxLock(
        context: Context,
        dpm: DevicePolicyManager,
        admin: ComponentName,
        prefs: DetoxPreferences,
        prefsRepo: DetoxPreferencesRepository,
        appsRepo: InstalledAppsRepository,
        status: DetoxScheduleStatus,
        nowHour: Int,
        nowMinute: Int
    ) {
        val activeImes = getActiveImePackages(context)
        val homeLaunchers = resolveHomeLauncherPackages(context)
        val allSnapshots = resolveAllPackageSnapshots(context)
        val systemFlagByPkg = allSnapshots.associate { it.packageName to it.isSystemApp }
        val installedApps = appsRepo.loadInstalledApps()
        val launchableSnapshots = installedApps.map { app ->
            InstalledPackageSnapshot(
                packageName = app.packageName,
                isSystemApp = systemFlagByPkg[app.packageName] ?: false
            )
        }
        val settingsPackages = resolveAllSettingsPackages(context)
        val browserPackages = InstalledAppsRepository.resolveInstalledBrowserPackages(context)
        val currentWebViewPkg = getCurrentWebViewPackageName()

        val activeCategoryAllowed = effectiveAllowedForEnforcement(prefs, status, nowHour, nowMinute)
        val cleanAllowedPackages = activeCategoryAllowed
            .filterNot { pkg ->
                pkg in settingsPackages ||
                    pkg in browserPackages ||
                    InstalledAppsRepository.isRestrictedSettingsPackage(pkg) ||
                    InstalledAppsRepository.isKnownBrowserPackage(pkg)
            }
            .toSet()
        val panelBypass = activeConnectivityPanelBypass()

        val plan = DeviceOwnerPackagePolicy.buildEnforcementPlan(
            ownPackage = context.packageName,
            launchableApps = launchableSnapshots,
            allInstalledSnapshots = allSnapshots,
            previouslySuspendedPackages = prefs.suspendedPackages,
            previouslyHiddenPackages = prefs.hiddenPackages,
            cleanAllowedPackages = cleanAllowedPackages,
            panelBypassPackages = panelBypass,
            homeLauncherPackages = homeLaunchers,
            activeImePackages = activeImes,
            currentWebViewPackage = currentWebViewPkg,
            browserPackages = browserPackages
        )

        // 1. Always unhide any previously hidden packages (including Settings/MIUI/browsers) so
        //    reboot never hangs at Mi logo or breaks OS dialogs!
        val unhideTargets = plan.packagesToAlwaysUnhide + settingsPackages
        for (pkg in unhideTargets) {
            runCatching {
                if (dpm.isApplicationHidden(admin, pkg)) {
                    dpm.setApplicationHidden(admin, pkg, false)
                }
            }
        }
        if (prefs.hiddenPackages.isNotEmpty()) {
            prefsRepo.setHiddenPackages(emptySet())
        }

        // 2. Unsuspend newly allowed, panel-bypassed, and protected OS/MIUI/launcher packages
        unsuspendInBatches(dpm, admin, plan.packagesToUnsuspend)

        // 3. Suspend ONLY non-protected distracting apps & standalone browsers (never hide failed ones!)
        val failedToSuspend = suspendInBatches(dpm, admin, plan.packagesToSuspend)
        val actuallySuspended = (plan.packagesToSuspend - failedToSuspend)
        prefsRepo.setSuspendedPackages(actuallySuspended)

        // 4. Clear any legacy LockTask pinning (prevents MIUI black screen) and instead disable
        //    system status bar / quick-settings shade safely during active Detox!
        runCatching { dpm.setLockTaskPackages(admin, emptyArray()) }
        if (panelBypass.isEmpty()) {
            runCatching { dpm.setStatusBarDisabled(admin, true) }
        }

        // 5. OS-level Anti-Tamper Restrictions (keep Safe Boot available for emergency recovery)
        runCatching { dpm.clearUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT) }
        runCatching { dpm.setUninstallBlocked(admin, context.packageName, true) }
        for (restriction in DETOX_USER_RESTRICTIONS) {
            runCatching { dpm.addUserRestriction(admin, restriction) }
        }

        // 6. Lock Tĩnh Detox as persistent default Home Launcher AND default http/https Web Link Blocker
        setWebLinkBlockerEnabled(context, true)
        runCatching {
            val homeFilter = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addPersistentPreferredActivity(
                admin,
                homeFilter,
                ComponentName(context, MainActivity::class.java)
            )
        }
        registerPersistentWebBlocker(context, dpm, admin)

        // 7. Enforce Local DNS Firewall Always-On VPN ONLY for configured web-link apps
        //    (Zalo, Messenger, browsers...) so all other apps keep normal network access.
        val allInstalledPkgNames = allSnapshots.mapTo(LinkedHashSet()) { it.packageName } +
            installedApps.map { it.packageName }
        val vpnTargets = WebDomainPolicy.resolveVpnTargetPackages(
            ownPackage = context.packageName,
            configuredWebFilterPackages = prefs.webFilteredPackages,
            installedPackages = allInstalledPkgNames,
            browserPackages = browserPackages
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { dpm.setGlobalPrivateDnsModeOpportunistic(admin) }
        }
        if (vpnTargets.isNotEmpty()) {
            val alreadyAlwaysOn = runCatching {
                dpm.getAlwaysOnVpnPackage(admin) == context.packageName
            }.getOrDefault(false)
            if (!alreadyAlwaysOn) {
                runCatching {
                    dpm.setAlwaysOnVpnPackage(admin, context.packageName, false)
                }
            }
            startWebFilterVpn(context, prefs.webFilteredPackages)
        } else {
            runCatching { dpm.setAlwaysOnVpnPackage(admin, null, false) }
            stopWebFilterVpn(context)
        }
    }

    private suspend fun releaseDetoxLock(
        context: Context,
        dpm: DevicePolicyManager,
        admin: ComponentName,
        prefs: DetoxPreferences,
        prefsRepo: DetoxPreferencesRepository,
        appsRepo: InstalledAppsRepository
    ) {
        val installedPackages = appsRepo.loadInstalledApps().map { it.packageName }
        val allKnownPackages = resolveAllPackageSnapshots(context).map { it.packageName }
        val allSettings = resolveAllSettingsPackages(context)
        val allBrowsers = InstalledAppsRepository.resolveInstalledBrowserPackages(context)

        val toUnsuspend = LinkedHashSet<String>().apply {
            addAll(prefs.suspendedPackages)
            addAll(installedPackages)
            addAll(allKnownPackages)
            addAll(allSettings)
            addAll(allBrowsers)
            add("com.android.vending")
            remove(context.packageName)
        }

        val toUnhide = LinkedHashSet<String>().apply {
            addAll(prefs.hiddenPackages)
            addAll(allKnownPackages)
            addAll(allSettings)
            addAll(allBrowsers)
            addAll(InstalledAppsRepository.RESTRICTED_SETTINGS_PACKAGES)
            addAll(DeviceOwnerPackagePolicy.CORE_OS_EXEMPT_PACKAGES)
            remove(context.packageName)
        }

        releaseOsRestrictions(
            context = context,
            dpm = dpm,
            admin = admin,
            packagesToUnsuspend = toUnsuspend,
            packagesToUnhide = toUnhide
        )

        if (prefs.suspendedPackages.isNotEmpty()) {
            prefsRepo.setSuspendedPackages(emptySet())
        }
        if (prefs.hiddenPackages.isNotEmpty()) {
            prefsRepo.setHiddenPackages(emptySet())
        }
    }

    private fun releaseOsRestrictions(
        context: Context,
        dpm: DevicePolicyManager,
        admin: ComponentName,
        packagesToUnsuspend: Set<String>,
        packagesToUnhide: Set<String>
    ) {
        // 1. Restore Status Bar / Quick Settings & clear Lock Task whitelist
        runCatching { dpm.setLockTaskPackages(admin, emptyArray()) }
        runCatching { dpm.setStatusBarDisabled(admin, false) }

        // 2. Unhide any hidden packages FIRST so OS & apps are 100% restored
        for (pkg in packagesToUnhide) {
            runCatching {
                if (dpm.isApplicationHidden(admin, pkg)) {
                    dpm.setApplicationHidden(admin, pkg, false)
                }
            }
        }

        // 3. Unsuspend all suspended apps & browsers in safe IPC batches
        unsuspendInBatches(dpm, admin, packagesToUnsuspend)

        // 4. Stop Always-On Web Filter VPN & restore user restrictions & persistent handlers
        runCatching { dpm.setAlwaysOnVpnPackage(admin, null, false) }
        stopWebFilterVpn(context)

        for (restriction in RESTRICTIONS_TO_CLEAR) {
            runCatching { dpm.clearUserRestriction(admin, restriction) }
        }
        runCatching { dpm.setUninstallBlocked(admin, context.packageName, false) }
        runCatching { dpm.clearPackagePersistentPreferredActivities(admin, context.packageName) }
        setWebLinkBlockerEnabled(context, false)
    }

    private fun suspendInBatches(
        dpm: DevicePolicyManager,
        admin: ComponentName,
        packages: Set<String>
    ): Set<String> {
        if (packages.isEmpty()) return emptySet()
        val failed = LinkedHashSet<String>()
        for (chunk in packages.chunked(PACKAGE_BATCH_SIZE)) {
            runCatching {
                val rejected = dpm.setPackagesSuspended(admin, chunk.toTypedArray(), true)
                rejected?.let { failed.addAll(it) }
            }.onFailure {
                failed.addAll(chunk)
            }
        }
        return failed
    }

    private fun unsuspendInBatches(
        dpm: DevicePolicyManager,
        admin: ComponentName,
        packages: Set<String>
    ) {
        if (packages.isEmpty()) return
        for (chunk in packages.chunked(PACKAGE_BATCH_SIZE)) {
            runCatching {
                dpm.setPackagesSuspended(admin, chunk.toTypedArray(), false)
            }
        }
    }

    private fun resolveAllPackageSnapshots(context: Context): List<InstalledPackageSnapshot> {
        val flags = PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.MATCH_DISABLED_COMPONENTS
        val packages: List<PackageInfo> = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getInstalledPackages(
                    PackageManager.PackageInfoFlags.of(flags.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getInstalledPackages(flags)
            }
        }.getOrDefault(emptyList())

        return packages.mapNotNull { info ->
            val pkg = info.packageName ?: return@mapNotNull null
            val appFlags = info.applicationInfo?.flags ?: 0
            val isSys = (appFlags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (appFlags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            InstalledPackageSnapshot(packageName = pkg, isSystemApp = isSys)
        }
    }

    private fun resolveHomeLauncherPackages(context: Context): Set<String> {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
        }
        val flags = PackageManager.MATCH_ALL or
            PackageManager.MATCH_DISABLED_COMPONENTS or
            PackageManager.MATCH_UNINSTALLED_PACKAGES
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.queryIntentActivities(
                    homeIntent,
                    PackageManager.ResolveInfoFlags.of(flags.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.queryIntentActivities(homeIntent, flags)
            }
        }.getOrDefault(emptyList())

        return resolved
            .mapNotNull { it.activityInfo?.packageName }
            .filter { it.isNotBlank() && it != context.packageName }
            .toSet()
    }

    private fun getCurrentWebViewPackageName(): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { WebView.getCurrentWebViewPackage()?.packageName }.getOrNull()
        } else {
            null
        }
    }

    private fun startWebFilterVpn(context: Context, configuredTargets: Set<String>) {
        if (runCatching { VpnService.prepare(context) == null }.getOrDefault(false)) {
            val vpnIntent = Intent(context, DetoxWebFilterVpnService::class.java).apply {
                action = DetoxWebFilterVpnService.ACTION_START
                putStringArrayListExtra(
                    DetoxWebFilterVpnService.EXTRA_TARGET_PACKAGES,
                    ArrayList(configuredTargets)
                )
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(vpnIntent)
                } else {
                    context.startService(vpnIntent)
                }
            }
        }
    }

    private fun stopWebFilterVpn(context: Context) {
        val vpnIntent = Intent(context, DetoxWebFilterVpnService::class.java)
        runCatching { context.stopService(vpnIntent) }
    }

    private fun setWebLinkBlockerEnabled(context: Context, enabled: Boolean) {
        val component = ComponentName(context, WebLinkBlockedActivity::class.java)
        val newState = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        runCatching {
            val currentState = context.packageManager.getComponentEnabledSetting(component)
            if (currentState != newState) {
                context.packageManager.setComponentEnabledSetting(
                    component,
                    newState,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }

    private fun registerPersistentWebBlocker(
        context: Context,
        dpm: DevicePolicyManager,
        admin: ComponentName
    ) {
        val blockerComponent = ComponentName(context, WebLinkBlockedActivity::class.java)
        listOf("http", "https").forEach { scheme ->
            runCatching {
                val filter = IntentFilter(Intent.ACTION_VIEW).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addDataScheme(scheme)
                }
                dpm.addPersistentPreferredActivity(admin, filter, blockerComponent)
            }
        }
    }

    private fun resolveAllSettingsPackages(context: Context): Set<String> {
        val result = LinkedHashSet<String>()
        result.addAll(InstalledAppsRepository.RESTRICTED_SETTINGS_PACKAGES)

        val settingsIntent = Intent(Settings.ACTION_SETTINGS)
        val flags = PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.MATCH_DISABLED_COMPONENTS
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.queryIntentActivities(
                    settingsIntent,
                    PackageManager.ResolveInfoFlags.of(flags.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.queryIntentActivities(settingsIntent, flags)
            }
        }.getOrDefault(emptyList())

        for (info in resolved) {
            val pkg = info.activityInfo?.packageName
            if (!pkg.isNullOrBlank() && pkg != context.packageName) {
                result.add(pkg)
            }
        }
        return result
    }

    fun scheduleNextTransitionAlarm(
        context: Context,
        prefs: DetoxPreferences,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, DetoxScheduleReceiver::class.java).apply {
            action = DetoxScheduleReceiver.ACTION_SYNC_DETOX
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nextTriggerMs = computeNextTriggerEpochMs(prefs, nowMs)
        if (nextTriggerMs == null) {
            alarmManager.cancel(pendingIntent)
            return
        }

        runCatching {
            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alarmManager.canScheduleExactAlarms()
            } else {
                true
            }
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    nextTriggerMs,
                    pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    nextTriggerMs,
                    pendingIntent
                )
            }
        }
    }

    private fun computeNextTriggerEpochMs(prefs: DetoxPreferences, nowMs: Long): Long? {
        val candidates = mutableListOf<Long>()

        if (prefs.testDetoxEndTimeMs > nowMs) {
            candidates.add(prefs.testDetoxEndTimeMs + 500L)
        }

        if (prefs.scheduleEnabled) {
            val startMin = DetoxScheduleCalculator.toMinutesOfDay(prefs.startHour, prefs.startMinute)
            val endMin = DetoxScheduleCalculator.toMinutesOfDay(prefs.endHour, prefs.endMinute)
            if (startMin != endMin) {
                candidates.add(nextOccurrenceEpochMs(prefs.startHour, prefs.startMinute, nowMs))
                candidates.add(nextOccurrenceEpochMs(prefs.endHour, prefs.endMinute, nowMs))
            }
        }

        // Also schedule transitions for each enabled category with a custom time window
        for (category in prefs.appCategories) {
            if (category.enabled && !category.allDay) {
                val catStart = DetoxScheduleCalculator.toMinutesOfDay(category.startHour, category.startMinute)
                val catEnd = DetoxScheduleCalculator.toMinutesOfDay(category.endHour, category.endMinute)
                if (catStart != catEnd) {
                    candidates.add(nextOccurrenceEpochMs(category.startHour, category.startMinute, nowMs))
                    candidates.add(nextOccurrenceEpochMs(category.endHour, category.endMinute, nowMs))
                }
            }
        }

        return candidates.minOrNull()
    }

    private fun nextOccurrenceEpochMs(hour: Int, minute: Int, nowMs: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 1)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMs) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return cal.timeInMillis
    }

    private fun getActiveImePackages(context: Context): Set<String> {
        return runCatching {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.enabledInputMethodList
                ?.mapNotNull { it.packageName }
                ?.toSet()
                ?: emptySet()
        }.getOrDefault(emptySet())
    }
}
