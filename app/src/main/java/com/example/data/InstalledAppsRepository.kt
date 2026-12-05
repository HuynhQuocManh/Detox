package com.example.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.example.model.InstalledApp
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class InstalledAppsRepository(private val context: Context) {

    private val packageManager: PackageManager = context.packageManager

    suspend fun loadInstalledApps(): List<InstalledApp> = withContext(Dispatchers.IO) {
        val launcherIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, 0)
        }

        val ownPackage = context.packageName
        val seenPackages = HashSet<String>()
        val collator = Collator.getInstance(Locale("vi", "VN")).apply {
            strength = Collator.PRIMARY
        }

        resolveInfos
            .asSequence()
            .filter { info ->
                val pkg = info.activityInfo?.packageName
                pkg != null && pkg != ownPackage && seenPackages.add(pkg)
            }
            .map { info ->
                val label = info.loadLabel(packageManager)?.toString()?.trim()
                    .takeUnless { it.isNullOrEmpty() }
                    ?: info.activityInfo.packageName
                val icon = runCatching { info.loadIcon(packageManager) }.getOrNull()
                InstalledApp(
                    label = label,
                    packageName = info.activityInfo.packageName,
                    activityName = info.activityInfo.name,
                    icon = icon
                )
            }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
            .toList()
    }

    fun detectEssentialPackages(apps: List<InstalledApp>): Set<String> {
        val keywords = listOf(
            "dialer",
            "phone",
            "telecom",
            "messaging",
            "mms",
            "contacts",
            "deskclock",
            "clock",
            "calendar"
        )
        return apps
            .filter { app ->
                val pkgLower = app.packageName.lowercase(Locale.US)
                !isRestrictedSettingsPackage(app.packageName) &&
                    keywords.any { kw -> pkgLower.contains(kw) }
            }
            .take(5)
            .map { it.packageName }
            .toSet()
    }

    companion object {
        val RESTRICTED_SETTINGS_PACKAGES = setOf(
            "com.android.settings",
            "com.samsung.android.settings",
            "com.samsung.android.lool",
            "com.miui.securitycenter",
            "com.coloros.safecenter",
            "com.coloros.securitypermission",
            "com.oplus.safecenter",
            "com.vivo.permissionmanager",
            "com.iqoo.secure",
            "com.huawei.systemmanager",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.samsung.android.packageinstaller",
            "com.miui.packageinstaller",
            "com.coloros.packageinstaller",
            "com.oplus.packageinstaller"
        )

        val KNOWN_BROWSER_PACKAGES = setOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.chrome.canary",
            "com.sec.android.app.sbrowser",
            "com.sec.android.app.sbrowser.beta",
            "org.mozilla.firefox",
            "org.mozilla.fenix",
            "org.mozilla.focus",
            "com.opera.browser",
            "com.opera.mini.native",
            "com.opera.gx",
            "com.microsoft.emmx",
            "com.brave.browser",
            "com.duckduckgo.mobile.android",
            "com.coccoc.trinhduyet",
            "com.UCMobile.intl",
            "com.ucmobile.intl",
            "com.kiwibrowser.browser",
            "com.android.browser",
            "com.mi.globalbrowser",
            "com.vivo.browser",
            "com.heytap.browser",
            "com.coloros.browser",
            "com.huawei.browser",
            "com.yandex.browser",
            "com.vivaldi.browser",
            "mark.via.gp"
        )

        fun isRestrictedSettingsPackage(packageName: String): Boolean {
            val lower = packageName.lowercase(Locale.US)
            return lower in RESTRICTED_SETTINGS_PACKAGES ||
                lower == "com.android.settings.intelligence" ||
                lower.endsWith(".settings")
        }

        fun isKnownBrowserPackage(packageName: String): Boolean {
            return packageName in KNOWN_BROWSER_PACKAGES ||
                packageName.lowercase(Locale.US) in KNOWN_BROWSER_PACKAGES
        }

        fun resolveInstalledBrowserPackages(context: Context): Set<String> {
            val result = LinkedHashSet<String>(KNOWN_BROWSER_PACKAGES)
            val pm = context.packageManager
            val flags = PackageManager.MATCH_ALL or
                PackageManager.MATCH_DISABLED_COMPONENTS or
                PackageManager.MATCH_UNINSTALLED_PACKAGES

            val browserProbeIntents = listOf(
                Intent(Intent.ACTION_VIEW, Uri.parse("http://tinhdetox-probe.invalid")).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                },
                Intent(Intent.ACTION_VIEW, Uri.parse("https://tinhdetox-probe.invalid")).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                },
                Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_APP_BROWSER)
                }
            )

            browserProbeIntents.forEach { intent ->
                val resolved = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.queryIntentActivities(
                            intent,
                            PackageManager.ResolveInfoFlags.of(flags.toLong())
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        pm.queryIntentActivities(intent, flags)
                    }
                }.getOrDefault(emptyList())

                for (info in resolved) {
                    val pkg = info.activityInfo?.packageName
                    if (!pkg.isNullOrBlank() &&
                        pkg != context.packageName &&
                        pkg != "android" &&
                        pkg != "com.android.systemui"
                    ) {
                        result.add(pkg)
                    }
                }
            }
            result.remove(context.packageName)
            return result
        }
    }

    fun launchApp(app: InstalledApp): Boolean {
        return runCatching {
            val launchIntent = packageManager.getLaunchIntentForPackage(app.packageName)
                ?: Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    component = ComponentName(app.packageName, app.activityName)
                }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    fun isDefaultHomeLauncher(): Boolean {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
        }
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.resolveActivity(
                homeIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        return resolved?.activityInfo?.packageName == context.packageName
    }
}
