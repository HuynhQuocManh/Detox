package com.example

import com.example.admin.DeviceOwnerPackagePolicy
import com.example.admin.InstalledPackageSnapshot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceOwnerPackagePolicyTest {

    private val ownPkg = "com.aistudio.tinhdetox.mkrxvn"

    @Test
    fun miuiAndAndroidCorePackagesAreNeverSuspendedAndAlwaysHealed() {
        val launchable = listOf(
            InstalledPackageSnapshot("com.miui.home", isSystemApp = true),
            InstalledPackageSnapshot("com.miui.securitycenter", isSystemApp = true),
            InstalledPackageSnapshot("com.lbe.security.miui", isSystemApp = true),
            InstalledPackageSnapshot("com.android.settings", isSystemApp = true),
            InstalledPackageSnapshot("com.android.chrome", isSystemApp = true),
            InstalledPackageSnapshot("com.zing.zalo", isSystemApp = false),
            InstalledPackageSnapshot("com.zhiliaoapp.musically", isSystemApp = false),
            InstalledPackageSnapshot("com.google.android.youtube", isSystemApp = true)
        )
        val allInstalled = launchable + listOf(
            InstalledPackageSnapshot("android", isSystemApp = true),
            InstalledPackageSnapshot("com.android.systemui", isSystemApp = true),
            InstalledPackageSnapshot("com.miui.powerkeeper", isSystemApp = true),
            InstalledPackageSnapshot("com.xiaomi.finddevice", isSystemApp = true),
            InstalledPackageSnapshot("com.xiaomi.xmsf", isSystemApp = true),
            InstalledPackageSnapshot("com.android.permissioncontroller", isSystemApp = true),
            InstalledPackageSnapshot("com.android.vpndialogs", isSystemApp = true),
            InstalledPackageSnapshot("com.google.android.gms", isSystemApp = true),
            InstalledPackageSnapshot("com.google.android.webview", isSystemApp = true),
            InstalledPackageSnapshot("com.google.android.inputmethod.latin", isSystemApp = true)
        )

        val plan = DeviceOwnerPackagePolicy.buildEnforcementPlan(
            ownPackage = ownPkg,
            launchableApps = launchable,
            allInstalledSnapshots = allInstalled,
            previouslySuspendedPackages = setOf("com.miui.home", "com.zing.zalo"),
            previouslyHiddenPackages = setOf("com.miui.securitycenter", "com.android.settings"),
            cleanAllowedPackages = setOf("com.zing.zalo"),
            panelBypassPackages = emptySet(),
            homeLauncherPackages = setOf("com.miui.home", "com.mi.android.globallauncher"),
            activeImePackages = setOf("com.google.android.inputmethod.latin"),
            currentWebViewPackage = "com.google.android.webview",
            browserPackages = setOf("com.android.chrome")
        )

        // Critical OS, MIUI, launchers, IME, WebView must NEVER be suspended
        val neverSuspend = listOf(
            ownPkg,
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.miui.home",
            "com.mi.android.globallauncher",
            "com.miui.securitycenter",
            "com.lbe.security.miui",
            "com.miui.powerkeeper",
            "com.xiaomi.finddevice",
            "com.xiaomi.xmsf",
            "com.android.permissioncontroller",
            "com.android.vpndialogs",
            "com.google.android.gms",
            "com.google.android.webview",
            "com.google.android.inputmethod.latin",
            "com.zing.zalo"
        )
        for (pkg in neverSuspend) {
            assertFalse("$pkg must never be suspended", pkg in plan.packagesToSuspend)
        }

        // Unselected distracting apps & standalone browsers MUST still be suspended
        assertTrue("com.zhiliaoapp.musically" in plan.packagesToSuspend)
        assertTrue("com.google.android.youtube" in plan.packagesToSuspend)
        assertTrue("com.android.chrome" in plan.packagesToSuspend)

        // Previously broken / hidden / protected packages must be healed
        assertTrue("com.miui.home" in plan.packagesToUnsuspend)
        assertTrue("com.zing.zalo" in plan.packagesToUnsuspend)
        assertTrue("com.miui.securitycenter" in plan.packagesToAlwaysUnhide)
        assertTrue("com.android.settings" in plan.packagesToAlwaysUnhide)
        assertTrue("com.miui.home" in plan.packagesToAlwaysUnhide)
    }

    @Test
    fun webViewProviderBrowserIsExemptEvenIfInBrowserList() {
        val launchable = listOf(
            InstalledPackageSnapshot("com.android.chrome", isSystemApp = true),
            InstalledPackageSnapshot("org.mozilla.firefox", isSystemApp = false)
        )
        val plan = DeviceOwnerPackagePolicy.buildEnforcementPlan(
            ownPackage = ownPkg,
            launchableApps = launchable,
            allInstalledSnapshots = launchable,
            previouslySuspendedPackages = emptySet(),
            previouslyHiddenPackages = emptySet(),
            cleanAllowedPackages = emptySet(),
            panelBypassPackages = emptySet(),
            homeLauncherPackages = emptySet(),
            activeImePackages = emptySet(),
            currentWebViewPackage = "com.android.chrome",
            browserPackages = setOf("com.android.chrome", "org.mozilla.firefox")
        )

        assertFalse("com.android.chrome" in plan.packagesToSuspend)
        assertTrue("org.mozilla.firefox" in plan.packagesToSuspend)
    }
}
