package com.example.model

import com.example.vpn.WebDomainPolicy

data class AppCategory(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val allDay: Boolean = false,
    val startHour: Int = 0,
    val startMinute: Int = 0,
    val endHour: Int = 23,
    val endMinute: Int = 59,
    val packages: Set<String> = emptySet(),
    val isSystemDefault: Boolean = false
) {
    fun isScheduleActiveAt(hour24: Int, minute: Int): Boolean {
        if (!enabled) return false
        if (allDay) return true
        val nowMin = DetoxScheduleCalculator.toMinutesOfDay(hour24, minute)
        val startMin = DetoxScheduleCalculator.toMinutesOfDay(startHour, startMinute)
        val endMin = DetoxScheduleCalculator.toMinutesOfDay(endHour, endMinute)
        return DetoxScheduleCalculator.isWithinSchedule(nowMin, startMin, endMin)
    }

    fun formattedTimeRange(): String {
        if (!enabled) return "Đang tắt"
        if (allDay) return "Cả ngày (24/24)"
        return "${DetoxScheduleCalculator.formatTime(startHour, startMinute)} – ${
            DetoxScheduleCalculator.formatTime(endHour, endMinute)
        }"
    }
}

object DefaultAppCategories {
    const val ID_MAIN = "main"
    const val ID_WORK = "work"
    const val ID_NORMAL = "normal"
    const val ID_SLEEP = "sleep"

    fun createDefaults(seedMainPackages: Set<String> = emptySet()): List<AppCategory> {
        return listOf(
            AppCategory(
                id = ID_MAIN,
                name = "Chính",
                enabled = false,
                allDay = true,
                startHour = 0,
                startMinute = 0,
                endHour = 23,
                endMinute = 59,
                packages = seedMainPackages,
                isSystemDefault = true
            ),
            AppCategory(
                id = ID_WORK,
                name = "Làm việc",
                enabled = false,
                allDay = false,
                startHour = 8,
                startMinute = 0,
                endHour = 17,
                endMinute = 30,
                packages = emptySet(),
                isSystemDefault = true
            ),
            AppCategory(
                id = ID_NORMAL,
                name = "Bình thường",
                enabled = false,
                allDay = false,
                startHour = 17,
                startMinute = 30,
                endHour = 22,
                endMinute = 0,
                packages = emptySet(),
                isSystemDefault = true
            ),
            AppCategory(
                id = ID_SLEEP,
                name = "Ngủ",
                enabled = false,
                allDay = false,
                startHour = 22,
                startMinute = 0,
                endHour = 6,
                endMinute = 30,
                packages = emptySet(),
                isSystemDefault = true
            )
        )
    }
}

/**
 * Zero-dependency pure-Kotlin codec for persisting [AppCategory] lists inside DataStore,
 * compatible with both Android runtime and pure JVM unit tests.
 */
object AppCategoryCodec {

    fun encode(categories: List<AppCategory>): String {
        return categories.joinToString(separator = "\n") { cat ->
            val pkgPart = cat.packages
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(separator = ",") { percentEncode(it) }
            listOf(
                percentEncode(cat.id),
                percentEncode(cat.name),
                if (cat.enabled) "1" else "0",
                if (cat.allDay) "1" else "0",
                cat.startHour.coerceIn(0, 23).toString(),
                cat.startMinute.coerceIn(0, 59).toString(),
                cat.endHour.coerceIn(0, 23).toString(),
                cat.endMinute.coerceIn(0, 59).toString(),
                if (cat.isSystemDefault) "1" else "0",
                pkgPart
            ).joinToString(separator = "|")
        }
    }

    fun decode(raw: String?): List<AppCategory> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split('|')
                if (parts.size < 9) return@mapNotNull null
                val id = percentDecode(parts[0]).trim()
                val name = percentDecode(parts[1]).trim()
                if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
                val enabled = parts[2] == "1"
                val allDay = parts[3] == "1"
                val startHour = (parts[4].toIntOrNull() ?: 0).coerceIn(0, 23)
                val startMinute = (parts[5].toIntOrNull() ?: 0).coerceIn(0, 59)
                val endHour = (parts[6].toIntOrNull() ?: 23).coerceIn(0, 23)
                val endMinute = (parts[7].toIntOrNull() ?: 59).coerceIn(0, 59)
                val isSystemDefault = parts[8] == "1"
                val pkgRaw = parts.getOrNull(9).orEmpty()
                val packages = if (pkgRaw.isBlank()) {
                    emptySet()
                } else {
                    pkgRaw.split(',')
                        .map { percentDecode(it).trim() }
                        .filter { it.isNotEmpty() }
                        .toSet()
                }
                AppCategory(
                    id = id,
                    name = name,
                    enabled = enabled,
                    allDay = allDay,
                    startHour = startHour,
                    startMinute = startMinute,
                    endHour = endHour,
                    endMinute = endMinute,
                    packages = packages,
                    isSystemDefault = isSystemDefault
                )
            }
            .toList()
    }

    private fun percentEncode(input: String): String {
        val bytes = input.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder(bytes.size)
        for (b in bytes) {
            val code = b.toInt() and 0xFF
            val isSafe = (code in 'a'.code..'z'.code) ||
                (code in 'A'.code..'Z'.code) ||
                (code in '0'.code..'9'.code) ||
                code == '.'.code ||
                code == '_'.code ||
                code == '-'.code
            if (isSafe) {
                sb.append(code.toChar())
            } else {
                sb.append('%')
                sb.append("0123456789ABCDEF"[code ushr 4])
                sb.append("0123456789ABCDEF"[code and 0x0F])
            }
        }
        return sb.toString()
    }

    private fun percentDecode(input: String): String {
        val out = ArrayList<Byte>(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '%' && i + 2 < input.length) {
                val hi = input[i + 1].digitToIntOrNull(16)
                val lo = input[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    out.add(((hi shl 4) or lo).toByte())
                    i += 3
                    continue
                }
            }
            val chBytes = ch.toString().toByteArray(Charsets.UTF_8)
            for (b in chBytes) out.add(b)
            i++
        }
        return out.toByteArray().toString(Charsets.UTF_8)
    }
}

data class DetoxPreferences(
    val scheduleEnabled: Boolean = false,
    val categoryScheduleMode: Boolean = false,
    val startHour: Int = 19,
    val startMinute: Int = 0,
    val endHour: Int = 7,
    val endMinute: Int = 0,
    val allowedPackages: Set<String> = emptySet(),
    val appCategories: List<AppCategory> = DefaultAppCategories.createDefaults(),
    val suspendedPackages: Set<String> = emptySet(),
    val hiddenPackages: Set<String> = emptySet(),
    val webFilteredPackages: Set<String> = WebDomainPolicy.DEFAULT_WEB_FILTER_PACKAGES,
    val hasSeededInitialAllowlist: Boolean = false,
    val testDetoxEndTimeMs: Long = 0L,
    val testDetoxDurationMinutes: Int = 1,
    val isDarkMode: Boolean = true,
    val showMonochromeIcons: Boolean = true,
    val use24HourClock: Boolean = true
) {
    /**
     * All packages configured in any enabled category (or legacy [allowedPackages] if categories are empty).
     */
    fun allConfiguredAllowedPackages(): Set<String> {
        if (appCategories.isEmpty()) return allowedPackages
        return appCategories
            .asSequence()
            .filter { it.enabled }
            .flatMap { it.packages.asSequence() }
            .toSet()
    }

    /**
     * Packages whose category schedule is active at [hour24]:[minute].
     */
    fun allowedPackagesAt(hour24: Int, minute: Int): Set<String> {
        if (appCategories.isEmpty()) return allowedPackages
        return appCategories
            .asSequence()
            .filter { it.isScheduleActiveAt(hour24, minute) }
            .flatMap { it.packages.asSequence() }
            .toSet()
    }

    /**
     * Categories that are currently active at [hour24]:[minute].
     */
    fun activeCategoriesAt(hour24: Int, minute: Int): List<AppCategory> {
        return appCategories.filter { it.isScheduleActiveAt(hour24, minute) }
    }

    fun mainCategoryPackages(): Set<String> {
        return appCategories
            .firstOrNull { it.id == DefaultAppCategories.ID_MAIN }
            ?.packages
            .orEmpty()
    }

    /**
     * Effective allowed packages for active Detox enforcement & launcher display:
     * - When Test Detox is active, always use the "Chính" category's app list.
     * - Otherwise use the categories whose schedule is active at [hour24]:[minute].
     */
    fun effectiveAllowedPackages(
        status: DetoxScheduleStatus,
        hour24: Int,
        minute: Int
    ): Set<String> {
        if (status.isTestDetoxActive) {
            return mainCategoryPackages()
        }
        return allowedPackagesAt(hour24, minute)
    }

    /**
     * Categories that trigger scheduled Detox windows when [categoryScheduleMode] is active.
     * When "Chính" is left on All-Day alongside one or more timed categories, "Chính" acts as
     * base always-allowed apps during active windows rather than locking the device 24/7.
     * If "Chính" is given custom hours (!allDay) or no timed categories are enabled, it triggers directly.
     */
    fun triggeringCategoriesForSchedule(): List<AppCategory> {
        val enabledCategories = appCategories.filter { it.enabled }
        val hasTimedCategory = enabledCategories.any { cat ->
            !cat.allDay && DetoxScheduleCalculator.toMinutesOfDay(cat.startHour, cat.startMinute) !=
                DetoxScheduleCalculator.toMinutesOfDay(cat.endHour, cat.endMinute)
        }
        return enabledCategories.filter { cat ->
            !(cat.id == DefaultAppCategories.ID_MAIN && cat.allDay && hasTimedCategory)
        }
    }
}
