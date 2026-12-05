package com.example.data

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import com.example.model.AppUsageItem
import com.example.model.DailyUsageSummary
import com.example.model.DayDetoxReport
import com.example.model.DetoxPreferences
import com.example.model.DetoxScheduleCalculator
import com.example.model.DetoxScoreCalculator
import com.example.model.HourlyUsageBucket
import com.example.model.InstalledApp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class UsageStatsRepository(private val context: Context) {

    private val packageManager: PackageManager = context.packageManager
    private val usageStatsManager: UsageStatsManager? =
        context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager

    private val excludedPackages = setOf(
        context.packageName,
        "com.android.systemui",
        "android"
    )

    fun hasUsageStatsPermission(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return false
        val mode = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
        }.getOrDefault(AppOpsManager.MODE_ERRORED)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun openUsageAccessSettings(): Boolean {
        val packageSpecific = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val fallback = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(packageSpecific)
            true
        }.getOrElse {
            runCatching {
                context.startActivity(fallback)
                true
            }.getOrDefault(false)
        }
    }

    suspend fun loadRecentDaysReports(
        days: Int = 7,
        prefs: DetoxPreferences,
        installedApps: List<InstalledApp>,
        nowMs: Long = System.currentTimeMillis()
    ): List<DayDetoxReport> = withContext(Dispatchers.IO) {
        val safeDays = days.coerceIn(1, 14)
        val appLookup = installedApps.associateBy { it.packageName }
        val dayBuckets = buildDayBuckets(safeDays, nowMs)

        if (usageStatsManager != null && hasUsageStatsPermission()) {
            populateFromUsageEvents(
                manager = usageStatsManager,
                dayBuckets = dayBuckets,
                prefs = prefs,
                nowMs = nowMs
            )
            // Fallback for OEMs where Today's UsageEvents is sparse right after permission grant
            val todayBucket = dayBuckets.lastOrNull()
            if (todayBucket != null && todayBucket.totalMs == 0L) {
                populateTodayFallbackFromQueryUsageStats(
                    manager = usageStatsManager,
                    todayBucket = todayBucket,
                    prefs = prefs,
                    nowMs = nowMs
                )
            }
        }

        val startMin = DetoxScheduleCalculator.toMinutesOfDay(prefs.startHour, prefs.startMinute)
        val endMin = DetoxScheduleCalculator.toMinutesOfDay(prefs.endHour, prefs.endMinute)
        val iconCache = HashMap<String, Pair<String, Drawable?>>()

        val summaries = dayBuckets.map { bucket ->
            val hourlyList = (0 until 24).map { hour ->
                val inWindow = prefs.scheduleEnabled &&
                    DetoxScheduleCalculator.isWithinSchedule(hour * 60 + 30, startMin, endMin)
                HourlyUsageBucket(
                    hour = hour,
                    totalMinutes = (bucket.hourlyMs[hour] / 60_000L).toInt(),
                    inDetoxWindow = inWindow
                )
            }

            val configuredAllowed = prefs.allConfiguredAllowedPackages()
            val topApps = bucket.appTotalsMs.entries
                .filter { it.value >= 1_000L }
                .sortedByDescending { it.value }
                .map { (pkg, totalMs) ->
                    val (label, icon) = resolveAppInfo(pkg, appLookup, iconCache)
                    val isAllowed = pkg in configuredAllowed &&
                        !InstalledAppsRepository.isRestrictedSettingsPackage(pkg)
                    AppUsageItem(
                        packageName = pkg,
                        label = label,
                        totalTimeMs = totalMs,
                        detoxWindowTimeMs = bucket.appDetoxMs[pkg] ?: 0L,
                        isAllowedApp = isAllowed,
                        icon = icon
                    )
                }

            val allowedMs = topApps.filter { it.isAllowedApp }.sumOf { it.totalTimeMs }
            val nonAllowedMs = topApps.filterNot { it.isAllowedApp }.sumOf { it.totalTimeMs }
            val unlocks = if (bucket.screenInteractiveCount > 0) {
                bucket.screenInteractiveCount
            } else {
                bucket.appSessionStarts
            }

            DailyUsageSummary(
                dateKey = bucket.dateKey,
                dayLabel = bucket.dayLabel,
                shortDayLabel = bucket.shortDayLabel,
                epochStartMs = bucket.startMs,
                totalScreenTimeMs = bucket.totalMs,
                allowedAppsTimeMs = allowedMs,
                nonAllowedAppsTimeMs = nonAllowedMs,
                detoxWindowTotalMs = bucket.detoxWindowTotalMs,
                detoxWindowViolationMs = bucket.detoxWindowViolationMs,
                unlockCount = unlocks,
                hourlyBuckets = hourlyList,
                topApps = topApps
            )
        }

        summaries.mapIndexed { index, summary ->
            val prev = summaries.getOrNull(index - 1)
            val evaluation = DetoxScoreCalculator.evaluateDay(
                summary = summary,
                prefs = prefs,
                previousDaySummary = prev
            )
            DayDetoxReport(summary = summary, evaluation = evaluation)
        }
    }

    private fun buildDayBuckets(days: Int, nowMs: Long): List<MutableDayBucket> {
        val dateKeyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val fullDateFmt = SimpleDateFormat("dd/MM", Locale.US)
        val list = ArrayList<MutableDayBucket>(days)

        for (offset in (days - 1) downTo 0) {
            val cal = Calendar.getInstance().apply {
                timeInMillis = nowMs
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                add(Calendar.DAY_OF_YEAR, -offset)
            }
            val startMs = cal.timeInMillis
            val endMs = if (offset == 0) {
                nowMs.coerceAtLeast(startMs)
            } else {
                (startMs + DAY_MS).coerceAtMost(nowMs)
            }
            val dowShort = vietnameseShortDayOfWeek(cal.get(Calendar.DAY_OF_WEEK))
            val dayLabel = when (offset) {
                0 -> "Hôm nay · ${fullDateFmt.format(cal.time)}"
                1 -> "Hôm qua · ${fullDateFmt.format(cal.time)}"
                else -> "$dowShort · ${fullDateFmt.format(cal.time)}"
            }
            val shortLabel = when (offset) {
                0 -> "Nay"
                1 -> "Qua"
                else -> dowShort
            }
            list.add(
                MutableDayBucket(
                    dateKey = dateKeyFmt.format(cal.time),
                    dayLabel = dayLabel,
                    shortDayLabel = shortLabel,
                    startMs = startMs,
                    endMs = endMs
                )
            )
        }
        return list
    }

    private fun populateFromUsageEvents(
        manager: UsageStatsManager,
        dayBuckets: List<MutableDayBucket>,
        prefs: DetoxPreferences,
        nowMs: Long
    ) {
        val firstStartMs = dayBuckets.firstOrNull()?.startMs ?: return
        val queryStartMs = (firstStartMs - 2 * HOUR_MS).coerceAtLeast(0L)
        val events = runCatching { manager.queryEvents(queryStartMs, nowMs) }.getOrNull() ?: return

        val startMin = DetoxScheduleCalculator.toMinutesOfDay(prefs.startHour, prefs.startMinute)
        val endMin = DetoxScheduleCalculator.toMinutesOfDay(prefs.endHour, prefs.endMinute)
        val allowedSet = prefs.allConfiguredAllowedPackages()

        var activePackage: String? = null
        var activeStartMs = 0L
        val event = UsageEvents.Event()

        while (events.hasNextEvent()) {
            if (!events.getNextEvent(event)) break
            val ts = event.timeStamp
            val pkg = event.packageName

            when (event.eventType) {
                EVENT_ACTIVITY_RESUMED -> {
                    if (activePackage != null && activePackage != pkg) {
                        recordSession(
                            pkg = activePackage,
                            startMs = activeStartMs,
                            endMs = ts,
                            dayBuckets = dayBuckets,
                            prefs = prefs,
                            startMin = startMin,
                            endMin = endMin,
                            allowedSet = allowedSet
                        )
                        activePackage = null
                    }
                    if (activePackage == null && pkg != null) {
                        activePackage = pkg
                        activeStartMs = ts
                        if (pkg !in excludedPackages) {
                            findBucketForTimestamp(dayBuckets, ts)?.let { it.appSessionStarts++ }
                        }
                    }
                }

                EVENT_ACTIVITY_PAUSED, EVENT_ACTIVITY_STOPPED -> {
                    if (activePackage != null && activePackage == pkg) {
                        recordSession(
                            pkg = activePackage,
                            startMs = activeStartMs,
                            endMs = ts,
                            dayBuckets = dayBuckets,
                            prefs = prefs,
                            startMin = startMin,
                            endMin = endMin,
                            allowedSet = allowedSet
                        )
                        activePackage = null
                    }
                }

                EVENT_SCREEN_NON_INTERACTIVE, EVENT_KEYGUARD_SHOWN -> {
                    if (activePackage != null) {
                        recordSession(
                            pkg = activePackage,
                            startMs = activeStartMs,
                            endMs = ts,
                            dayBuckets = dayBuckets,
                            prefs = prefs,
                            startMin = startMin,
                            endMin = endMin,
                            allowedSet = allowedSet
                        )
                        activePackage = null
                    }
                }

                EVENT_SCREEN_INTERACTIVE -> {
                    findBucketForTimestamp(dayBuckets, ts)?.let { it.screenInteractiveCount++ }
                }
            }
        }

        // Close still-open foreground session (if reasonably recent)
        if (activePackage != null && nowMs > activeStartMs && (nowMs - activeStartMs) <= 4 * HOUR_MS) {
            recordSession(
                pkg = activePackage,
                startMs = activeStartMs,
                endMs = nowMs,
                dayBuckets = dayBuckets,
                prefs = prefs,
                startMin = startMin,
                endMin = endMin,
                allowedSet = allowedSet
            )
        }
    }

    private fun recordSession(
        pkg: String,
        startMs: Long,
        endMs: Long,
        dayBuckets: List<MutableDayBucket>,
        prefs: DetoxPreferences,
        startMin: Int,
        endMin: Int,
        allowedSet: Set<String>
    ) {
        if (pkg in excludedPackages) return
        val rawDuration = endMs - startMs
        if (rawDuration < 1_000L || rawDuration > 12 * HOUR_MS) return

        val firstDayStart = dayBuckets.firstOrNull()?.startMs ?: return
        val lastDayEnd = dayBuckets.lastOrNull()?.endMs ?: return
        var cursor = startMs.coerceAtLeast(firstDayStart)
        val cappedEnd = endMs.coerceAtMost(lastDayEnd)
        if (cursor >= cappedEnd) return

        val isAllowed = pkg in allowedSet && !InstalledAppsRepository.isRestrictedSettingsPackage(pkg)
        val cal = Calendar.getInstance()

        while (cursor < cappedEnd) {
            val bucket = findBucketForTimestamp(dayBuckets, cursor)
            if (bucket == null) {
                cursor += MINUTE_MS
                continue
            }

            cal.timeInMillis = cursor
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            val minute = cal.get(Calendar.MINUTE)
            val sec = cal.get(Calendar.SECOND)
            val ms = cal.get(Calendar.MILLISECOND)
            val nextHourMs = cursor + (HOUR_MS - ((minute * 60_000L) + (sec * 1_000L) + ms))
            val sliceEnd = minOf(cappedEnd, bucket.endMs, nextHourMs)
            val sliceDuration = (sliceEnd - cursor).coerceAtLeast(0L)

            if (sliceDuration > 0L) {
                bucket.totalMs += sliceDuration
                bucket.hourlyMs[hour] += sliceDuration
                bucket.appTotalsMs[pkg] = (bucket.appTotalsMs[pkg] ?: 0L) + sliceDuration

                if (prefs.scheduleEnabled) {
                    val midMin = hour * 60 + minute + (((sliceDuration / 2L) / 60_000L).toInt())
                    val normalizedMin = ((midMin % 1440) + 1440) % 1440
                    if (DetoxScheduleCalculator.isWithinSchedule(normalizedMin, startMin, endMin)) {
                        val activeAllowedAtSlice = prefs.allowedPackagesAt(normalizedMin / 60, normalizedMin % 60)
                        val isAllowedInSlice = (pkg in activeAllowedAtSlice || pkg in allowedSet && prefs.appCategories.isEmpty()) &&
                            !InstalledAppsRepository.isRestrictedSettingsPackage(pkg)
                        bucket.detoxWindowTotalMs += sliceDuration
                        bucket.appDetoxMs[pkg] = (bucket.appDetoxMs[pkg] ?: 0L) + sliceDuration
                        if (!isAllowedInSlice) {
                            bucket.detoxWindowViolationMs += sliceDuration
                        }
                    }
                }
            }
            cursor = if (sliceEnd > cursor) sliceEnd else cursor + 1_000L
        }
    }

    private fun populateTodayFallbackFromQueryUsageStats(
        manager: UsageStatsManager,
        todayBucket: MutableDayBucket,
        prefs: DetoxPreferences,
        nowMs: Long
    ) {
        val stats = runCatching {
            manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, todayBucket.startMs, nowMs)
        }.getOrNull().orEmpty()

        for (stat in stats) {
            val pkg = stat.packageName ?: continue
            if (pkg in excludedPackages) continue
            val fgMs = stat.totalTimeInForeground
            if (fgMs >= 1_000L && stat.lastTimeUsed >= todayBucket.startMs) {
                val capped = fgMs.coerceAtMost(nowMs - todayBucket.startMs)
                todayBucket.appTotalsMs[pkg] = (todayBucket.appTotalsMs[pkg] ?: 0L) + capped
                todayBucket.totalMs += capped
            }
        }
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        if (todayBucket.totalMs > 0L) {
            todayBucket.hourlyMs[hour] = todayBucket.totalMs
        }
    }

    private fun findBucketForTimestamp(
        buckets: List<MutableDayBucket>,
        ts: Long
    ): MutableDayBucket? {
        return buckets.firstOrNull { ts >= it.startMs && ts < it.endMs }
    }

    private fun resolveAppInfo(
        packageName: String,
        appLookup: Map<String, InstalledApp>,
        cache: MutableMap<String, Pair<String, Drawable?>>
    ): Pair<String, Drawable?> {
        appLookup[packageName]?.let { return it.label to it.icon }
        cache[packageName]?.let { return it }

        val resolved = runCatching {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getApplicationInfo(
                    packageName,
                    PackageManager.ApplicationInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(packageName, 0)
            }
            val label = packageManager.getApplicationLabel(appInfo)?.toString()?.trim()
                .takeUnless { it.isNullOrEmpty() } ?: packageName
            val icon = runCatching { packageManager.getApplicationIcon(appInfo) }.getOrNull()
            label to icon
        }.getOrElse {
            packageName.substringAfterLast('.') to null
        }
        cache[packageName] = resolved
        return resolved
    }

    private fun vietnameseShortDayOfWeek(dayOfWeek: Int): String = when (dayOfWeek) {
        Calendar.MONDAY -> "T2"
        Calendar.TUESDAY -> "T3"
        Calendar.WEDNESDAY -> "T4"
        Calendar.THURSDAY -> "T5"
        Calendar.FRIDAY -> "T6"
        Calendar.SATURDAY -> "T7"
        else -> "CN"
    }

    private class MutableDayBucket(
        val dateKey: String,
        val dayLabel: String,
        val shortDayLabel: String,
        val startMs: Long,
        val endMs: Long
    ) {
        var totalMs: Long = 0L
        var detoxWindowTotalMs: Long = 0L
        var detoxWindowViolationMs: Long = 0L
        var screenInteractiveCount: Int = 0
        var appSessionStarts: Int = 0
        val hourlyMs: LongArray = LongArray(24)
        val appTotalsMs: MutableMap<String, Long> = HashMap()
        val appDetoxMs: MutableMap<String, Long> = HashMap()
    }

    companion object {
        private const val MINUTE_MS = 60_000L
        private const val HOUR_MS = 3_600_000L
        private const val DAY_MS = 86_400_000L

        private const val EVENT_ACTIVITY_RESUMED = 1
        private const val EVENT_ACTIVITY_PAUSED = 2
        private const val EVENT_SCREEN_INTERACTIVE = 15
        private const val EVENT_SCREEN_NON_INTERACTIVE = 16
        private const val EVENT_KEYGUARD_SHOWN = 17
        private const val EVENT_ACTIVITY_STOPPED = 23
    }
}
