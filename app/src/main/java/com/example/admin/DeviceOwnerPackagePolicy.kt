package com.example.admin

import java.util.Locale

data class InstalledPackageSnapshot(
    val packageName: String,
    val isSystemApp: Boolean
)

data class EnforcementPackagePlan(
    val packagesToSuspend: Set<String>,
    val packagesToUnsuspend: Set<String>,
    val packagesToAlwaysUnhide: Set<String>
)

/**
 * Pure-Kotlin safety policy controlling which packages Device Owner may suspend during active Detox.
 *
 * CRITICAL SAFETY GUARANTEES (prevents Xiaomi MIUI/HyperOS boot hangs & black screens):
 * 1. NEVER calls setApplicationHidden(true) on any package — failed suspensions must NEVER fall
 *    back to hiding OS/OEM packages, because hiding MIUI/Android core packages corrupts
 *    package-restrictions.xml and causes permanent Mi-logo boot hangs.
 * 2. ALWAYS exempts core Android OS, OEM launchers (com.miui.home, etc.), MIUI/HyperOS security &
 *    permission daemons (com.miui.securitycenter, com.lbe.security.miui, com.miui.powerkeeper),
 *    SystemUI, VpnDialogs, PermissionController, PackageInstaller, GmsCore, IMEs, Telecom/Phone,
 *    and the active WebView provider from suspension.
 * 3. Protects system infrastructure packages (isSystemApp && infra prefix) from being suspended.
 */
object DeviceOwnerPackagePolicy {

    val CORE_OS_EXEMPT_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.shell",
        "com.android.settings",
        "com.samsung.android.settings",
        "com.android.settings.intelligence",
        "com.android.server.telecom",
        "com.android.phone",
        "com.android.incallui",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.contacts",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.miui.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.coloros.packageinstaller",
        "com.oplus.packageinstaller",
        "com.android.vpndialogs",
        "com.android.documentsui",
        "com.google.android.documentsui",
        "com.android.externalstorage",
        "com.android.providers.downloads",
        "com.android.providers.media",
        "com.android.providers.media.module",
        "com.android.providers.telephony",
        "com.android.providers.contacts",
        "com.android.providers.settings",
        "com.android.webview",
        "com.google.android.webview",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.google.android.ext.services",
        "com.google.android.ext.shared",
        // Xiaomi MIUI / HyperOS critical packages
        "com.miui.home",
        "com.mi.android.globallauncher",
        "com.miui.securitycenter",
        "com.lbe.security.miui",
        "com.miui.securitycore",
        "com.miui.securityadd",
        "com.miui.powerkeeper",
        "com.miui.core",
        "com.miui.rom",
        "com.miui.notification",
        "com.miui.aod",
        "com.miui.face",
        "com.miui.daemon",
        "com.miui.freeform",
        "com.miui.guardprovider",
        "com.miui.systemAdSolution",
        "com.xiaomi.xmsf",
        "com.xiaomi.finddevice",
        "com.xiaomi.account",
        "com.xiaomi.mi_connect_service",
        "com.xiaomi.joyose",
        "com.xiaomi.barrage",
        // Samsung / OPPO / ColorOS / Vivo / Huawei / Pixel launchers & security daemons
        "com.sec.android.app.launcher",
        "com.sec.android.app.sdhms",
        "com.samsung.android.lool",
        "com.oppo.launcher",
        "com.coloros.safecenter",
        "com.coloros.securitypermission",
        "com.oplus.safecenter",
        "com.vivo.permissionmanager",
        "com.iqoo.secure",
        "com.bbk.launcher2",
        "com.huawei.systemmanager",
        "com.huawei.android.launcher",
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher",
        "com.android.launcher3"
    )

    private val SYSTEM_INFRA_PREFIXES = listOf(
        "com.android.providers.",
        "com.android.internal.",
        "com.android.bluetooth",
        "com.android.nfc",
        "com.android.keychain",
        "com.android.certinstaller",
        "com.android.captiveportallogin",
        "com.android.networkstack",
        "com.google.android.networkstack",
        "com.qualcomm.",
        "com.qti.",
        "com.mediatek.",
        "com.xiaomi.bluetooth",
        "com.xiaomi.misettings",
        "com.miui.system",
        "com.miui.hybrid",
        "com.miui.cloud"
    )

    // Pre-installed user-facing apps explicitly safe to suspend during Detox if not in allowlist
    private val SAFE_SUSPENDABLE_PREINSTALLED_APPS = setOf(
        "com.android.vending",
        "com.google.android.youtube",
        "com.google.android.apps.youtube.music",
        "com.google.android.gm",
        "com.google.android.apps.photos",
        "com.google.android.googlequicksearchbox",
        "com.miui.videoplayer",
        "com.miui.player",
        "com.xiaomi.mipicks",
        "com.facebook.katana",
        "com.facebook.orca",
        "com.facebook.lite",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill"
    )

    fun isProtectedFromSuspension(
        packageName: String,
        ownPackage: String,
        isSystemApp: Boolean,
        homeLauncherPackages: Set<String>,
        activeImePackages: Set<String>,
        currentWebViewPackage: String?,
        browserPackages: Set<String>
    ): Boolean {
        if (packageName.isBlank()) return true
        if (packageName == ownPackage) return true

        val lower = packageName.lowercase(Locale.US)
        if (lower in CORE_OS_EXEMPT_PACKAGES) return true
        if (packageName in homeLauncherPackages) return true
        if (packageName in activeImePackages) return true
        if (!currentWebViewPackage.isNullOrBlank() && packageName == currentWebViewPackage) return true
        if (lower.endsWith(".settings") || lower.endsWith(".launcher")) return true
        if (SYSTEM_INFRA_PREFIXES.any { lower.startsWith(it) }) return true

        if (isSystemApp) {
            // Never suspend OEM system daemons; only allow suspending explicit standalone
            // user-facing apps (Play Store, YouTube, standalone browsers, etc.)
            val isExplicitSafeUserApp = lower in SAFE_SUSPENDABLE_PREINSTALLED_APPS ||
                packageName in browserPackages
            if (!isExplicitSafeUserApp) {
                return true
            }
        }
        return false
    }

    fun buildEnforcementPlan(
        ownPackage: String,
        launchableApps: List<InstalledPackageSnapshot>,
        allInstalledSnapshots: List<InstalledPackageSnapshot>,
        previouslySuspendedPackages: Set<String>,
        previouslyHiddenPackages: Set<String>,
        cleanAllowedPackages: Set<String>,
        panelBypassPackages: Set<String>,
        homeLauncherPackages: Set<String>,
        activeImePackages: Set<String>,
        currentWebViewPackage: String?,
        browserPackages: Set<String>
    ): EnforcementPackagePlan {
        val systemFlagByPackage = HashMap<String, Boolean>(allInstalledSnapshots.size + launchableApps.size)
        for (snap in allInstalledSnapshots) {
            systemFlagByPackage[snap.packageName] = snap.isSystemApp
        }
        for (snap in launchableApps) {
            systemFlagByPackage.putIfAbsent(snap.packageName, snap.isSystemApp)
        }

        val protectedPackages = LinkedHashSet<String>()
        for ((pkg, isSys) in systemFlagByPackage) {
            if (isProtectedFromSuspension(
                    packageName = pkg,
                    ownPackage = ownPackage,
                    isSystemApp = isSys,
                    homeLauncherPackages = homeLauncherPackages,
                    activeImePackages = activeImePackages,
                    currentWebViewPackage = currentWebViewPackage,
                    browserPackages = browserPackages
                )
            ) {
                protectedPackages.add(pkg)
            }
        }
        protectedPackages.add(ownPackage)
        protectedPackages.addAll(CORE_OS_EXEMPT_PACKAGES)
        protectedPackages.addAll(homeLauncherPackages)
        protectedPackages.addAll(activeImePackages)
        if (!currentWebViewPackage.isNullOrBlank()) {
            protectedPackages.add(currentWebViewPackage)
        }

        val toSuspend = LinkedHashSet<String>()
        for (app in launchableApps) {
            val pkg = app.packageName
            if (pkg in protectedPackages) continue
            if (pkg in cleanAllowedPackages) continue
            if (pkg in panelBypassPackages) continue
            toSuspend.add(pkg)
        }
        for (browserPkg in browserPackages) {
            if (browserPkg !in protectedPackages && browserPkg !in panelBypassPackages) {
                toSuspend.add(browserPkg)
            }
        }
        if ("com.android.vending" !in cleanAllowedPackages && "com.android.vending" !in panelBypassPackages) {
            toSuspend.add("com.android.vending")
        }
        toSuspend.removeAll(protectedPackages)
        toSuspend.removeAll(cleanAllowedPackages)
        toSuspend.removeAll(panelBypassPackages)

        // Ensure previously suspended packages that are now allowed, panel-bypassed, or system-protected
        // are actively unsuspended so nothing stays broken across updates or category switches.
        val toUnsuspend = LinkedHashSet<String>().apply {
            for (pkg in previouslySuspendedPackages) {
                if (pkg in cleanAllowedPackages || pkg in panelBypassPackages || pkg in protectedPackages) {
                    add(pkg)
                }
            }
            addAll(protectedPackages)
            addAll(cleanAllowedPackages)
            addAll(panelBypassPackages)
            removeAll(toSuspend)
        }

        // Heal ANY package previously hidden via setApplicationHidden (including settings/MIUI/browsers).
        val toAlwaysUnhide = LinkedHashSet<String>().apply {
            addAll(previouslyHiddenPackages)
            addAll(protectedPackages)
            addAll(browserPackages)
            addAll(systemFlagByPackage.keys)
            remove(ownPackage)
        }

        return EnforcementPackagePlan(
            packagesToSuspend = toSuspend,
            packagesToUnsuspend = toUnsuspend,
            packagesToAlwaysUnhide = toAlwaysUnhide
        )
    }
}
