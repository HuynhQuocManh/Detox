package com.example.model

import java.util.Locale

data class ScheduleInterval(
    val startMinutes: Int,
    val endMinutes: Int
)

data class DetoxScheduleStatus(
    val isDetoxActive: Boolean,
    val isScheduledWindowActive: Boolean,
    val isTestDetoxActive: Boolean,
    val testDetoxRemainingSeconds: Long,
    val scheduleEnabled: Boolean,
    val categoryScheduleMode: Boolean = false,
    val isOvernight: Boolean,
    val startMinutes: Int,
    val endMinutes: Int,
    val currentMinutes: Int,
    val durationMinutes: Int,
    val minutesUntilNextTransition: Int,
    val formattedRange: String,
    val timelineIntervals: List<ScheduleInterval> = emptyList()
)

object DetoxScheduleCalculator {

    private const val MINUTES_PER_DAY = 24 * 60

    fun toMinutesOfDay(hour: Int, minute: Int): Int {
        return (hour.coerceIn(0, 23) * 60) + minute.coerceIn(0, 59)
    }

    fun formatTime(hour: Int, minute: Int): String {
        return String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))
    }

    fun formatDuration(totalMinutes: Int): String {
        val safeMinutes = totalMinutes.coerceAtLeast(0)
        val hours = safeMinutes / 60
        val mins = safeMinutes % 60
        return when {
            hours > 0 && mins > 0 -> "${hours}g ${mins}p"
            hours > 0 -> "${hours} giờ"
            else -> "${mins} phút"
        }
    }

    fun formatCountdownSeconds(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0L)
        val minutes = safe / 60L
        val seconds = safe % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    /**
     * Checks whether [nowMinutes] falls within the [startMinutes, endMinutes) window.
     * Supports both same-day intervals (e.g. 08:30 -> 17:30) and overnight wrap-around
     * intervals (e.g. 19:00 -> 07:00). If start == end, the schedule spans all 24 hours.
     */
    fun isWithinSchedule(nowMinutes: Int, startMinutes: Int, endMinutes: Int): Boolean {
        return when {
            startMinutes == endMinutes -> true
            startMinutes < endMinutes -> nowMinutes in startMinutes until endMinutes
            else -> nowMinutes >= startMinutes || nowMinutes < endMinutes
        }
    }

    fun computeStatus(
        prefs: DetoxPreferences,
        nowHour: Int,
        nowMinute: Int,
        nowEpochMs: Long = System.currentTimeMillis()
    ): DetoxScheduleStatus {
        val nowMin = toMinutesOfDay(nowHour, nowMinute)
        val remainingTestMs = (prefs.testDetoxEndTimeMs - nowEpochMs).coerceAtLeast(0L)
        val testActive = remainingTestMs > 0L
        val remainingTestSec = if (testActive) (remainingTestMs + 999L) / 1000L else 0L

        if (prefs.categoryScheduleMode) {
            return computeCategoryScheduleStatus(
                prefs = prefs,
                nowHour = nowHour,
                nowMinute = nowMinute,
                nowMin = nowMin,
                testActive = testActive,
                remainingTestSec = remainingTestSec
            )
        }

        val startMin = toMinutesOfDay(prefs.startHour, prefs.startMinute)
        val endMin = toMinutesOfDay(prefs.endHour, prefs.endMinute)
        val isOvernight = startMin > endMin

        val duration = when {
            startMin == endMin -> MINUTES_PER_DAY
            startMin < endMin -> endMin - startMin
            else -> (MINUTES_PER_DAY - startMin) + endMin
        }

        val scheduledActive = prefs.scheduleEnabled && isWithinSchedule(nowMin, startMin, endMin)
        val active = scheduledActive || testActive

        val minutesUntilChange = if (!prefs.scheduleEnabled || startMin == endMin) {
            0
        } else if (scheduledActive) {
            val diff = endMin - nowMin
            if (diff > 0) diff else diff + MINUTES_PER_DAY
        } else {
            val diff = startMin - nowMin
            if (diff > 0) diff else diff + MINUTES_PER_DAY
        }

        val range = "${formatTime(prefs.startHour, prefs.startMinute)} – ${formatTime(prefs.endHour, prefs.endMinute)}"
        val intervals = if (prefs.scheduleEnabled) {
            listOf(ScheduleInterval(startMin, endMin))
        } else {
            emptyList()
        }

        return DetoxScheduleStatus(
            isDetoxActive = active,
            isScheduledWindowActive = scheduledActive,
            isTestDetoxActive = testActive,
            testDetoxRemainingSeconds = remainingTestSec,
            scheduleEnabled = prefs.scheduleEnabled,
            categoryScheduleMode = false,
            isOvernight = isOvernight,
            startMinutes = startMin,
            endMinutes = endMin,
            currentMinutes = nowMin,
            durationMinutes = duration,
            minutesUntilNextTransition = minutesUntilChange,
            formattedRange = range,
            timelineIntervals = intervals
        )
    }

    private fun computeCategoryScheduleStatus(
        prefs: DetoxPreferences,
        nowHour: Int,
        nowMinute: Int,
        nowMin: Int,
        testActive: Boolean,
        remainingTestSec: Long
    ): DetoxScheduleStatus {
        val triggering = prefs.triggeringCategoriesForSchedule()
        val activeTriggers = triggering.filter { it.isScheduleActiveAt(nowHour, nowMinute) }
        val scheduledActive = prefs.scheduleEnabled && activeTriggers.isNotEmpty()
        val active = scheduledActive || testActive

        fun isAnyTriggerActiveAtMinute(minuteOfDay: Int): Boolean {
            val h = (minuteOfDay / 60).coerceIn(0, 23)
            val m = (minuteOfDay % 60).coerceIn(0, 59)
            return triggering.any { it.isScheduleActiveAt(h, m) }
        }

        val boundarySet = sortedSetOf(0, MINUTES_PER_DAY)
        val triggerBoundaries = LinkedHashSet<Int>()
        for (cat in triggering) {
            if (!cat.allDay) {
                val s = toMinutesOfDay(cat.startHour, cat.startMinute)
                val e = toMinutesOfDay(cat.endHour, cat.endMinute)
                boundarySet.add(s)
                boundarySet.add(e)
                triggerBoundaries.add(s)
                triggerBoundaries.add(e)
            }
        }

        var totalScheduledMinutes = 0
        val sortedBounds = boundarySet.toList()
        for (i in 0 until sortedBounds.size - 1) {
            val a = sortedBounds[i]
            val b = sortedBounds[i + 1]
            if (b > a && isAnyTriggerActiveAtMinute(a)) {
                totalScheduledMinutes += (b - a)
            }
        }

        val minutesUntilChange = if (
            !prefs.scheduleEnabled ||
            triggering.isEmpty() ||
            totalScheduledMinutes == 0 ||
            totalScheduledMinutes == MINUTES_PER_DAY
        ) {
            0
        } else {
            triggerBoundaries
                .asSequence()
                .filter { boundary -> isAnyTriggerActiveAtMinute(boundary) != scheduledActive }
                .map { boundary ->
                    val diff = boundary - nowMin
                    if (diff > 0) diff else diff + MINUTES_PER_DAY
                }
                .minOrNull() ?: 0
        }

        val intervals = if (prefs.scheduleEnabled) {
            triggering.map { cat ->
                if (cat.allDay) {
                    ScheduleInterval(0, 0)
                } else {
                    ScheduleInterval(
                        toMinutesOfDay(cat.startHour, cat.startMinute),
                        toMinutesOfDay(cat.endHour, cat.endMinute)
                    )
                }
            }
        } else {
            emptyList()
        }

        val nextUpcoming = if (!scheduledActive) {
            triggering
                .filter { !it.allDay }
                .minByOrNull { cat ->
                    val s = toMinutesOfDay(cat.startHour, cat.startMinute)
                    val diff = s - nowMin
                    if (diff > 0) diff else diff + MINUTES_PER_DAY
                }
        } else {
            null
        }

        val formattedRange = when {
            activeTriggers.size == 1 -> {
                val cat = activeTriggers.first()
                "${cat.name} · ${cat.formattedTimeRange()}"
            }
            activeTriggers.size > 1 -> {
                activeTriggers.joinToString(" + ") { "${it.name} (${it.formattedTimeRange()})" }
            }
            nextUpcoming != null -> {
                "${nextUpcoming.name} · ${nextUpcoming.formattedTimeRange()}"
            }
            triggering.isNotEmpty() -> "${triggering.size} mục"
            else -> "Chưa bật mục nào"
        }

        val primaryCat = activeTriggers.firstOrNull() ?: nextUpcoming
        val startMin = primaryCat?.let {
            if (it.allDay) 0 else toMinutesOfDay(it.startHour, it.startMinute)
        } ?: 0
        val endMin = primaryCat?.let {
            if (it.allDay) 0 else toMinutesOfDay(it.endHour, it.endMinute)
        } ?: 0
        val isOvernight = activeTriggers.any {
            !it.allDay && toMinutesOfDay(it.startHour, it.startMinute) > toMinutesOfDay(it.endHour, it.endMinute)
        }

        return DetoxScheduleStatus(
            isDetoxActive = active,
            isScheduledWindowActive = scheduledActive,
            isTestDetoxActive = testActive,
            testDetoxRemainingSeconds = remainingTestSec,
            scheduleEnabled = prefs.scheduleEnabled,
            categoryScheduleMode = true,
            isOvernight = isOvernight,
            startMinutes = startMin,
            endMinutes = endMin,
            currentMinutes = nowMin,
            durationMinutes = totalScheduledMinutes,
            minutesUntilNextTransition = minutesUntilChange,
            formattedRange = formattedRange,
            timelineIntervals = intervals
        )
    }
}
