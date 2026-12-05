package com.example

import com.example.model.AppUsageItem
import com.example.model.DailyUsageSummary
import com.example.model.DetoxPreferences
import com.example.model.DetoxScoreCalculator
import com.example.model.DetoxScoreGrade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetoxScoreCalculatorTest {

    private fun sampleSummary(
        totalMin: Int,
        allowedMin: Int = 30,
        nonAllowedMin: Int = (totalMin - allowedMin).coerceAtLeast(0),
        detoxTotalMin: Int = 0,
        detoxViolationMin: Int = 0,
        unlocks: Int = 20,
        topApps: List<AppUsageItem> = emptyList()
    ): DailyUsageSummary {
        return DailyUsageSummary(
            dateKey = "2026-11-25",
            dayLabel = "Hôm nay · 25/11",
            shortDayLabel = "Nay",
            epochStartMs = 0L,
            totalScreenTimeMs = totalMin * 60_000L,
            allowedAppsTimeMs = allowedMin * 60_000L,
            nonAllowedAppsTimeMs = nonAllowedMin * 60_000L,
            detoxWindowTotalMs = detoxTotalMin * 60_000L,
            detoxWindowViolationMs = detoxViolationMin * 60_000L,
            unlockCount = unlocks,
            hourlyBuckets = emptyList(),
            topApps = topApps
        )
    }

    @Test
    fun excellentDetoxDayScores90To100() {
        val prefs = DetoxPreferences(scheduleEnabled = true)
        val summary = sampleSummary(
            totalMin = 75,
            allowedMin = 55,
            nonAllowedMin = 20,
            detoxTotalMin = 5,
            detoxViolationMin = 0,
            unlocks = 18
        )

        val eval = DetoxScoreCalculator.evaluateDay(summary, prefs)
        assertEquals(100, eval.score)
        assertEquals(DetoxScoreGrade.EXCELLENT, eval.grade)
        assertEquals(40, eval.breakdown.screenTimePoints)
        assertEquals(30, eval.breakdown.disciplinePoints)
        assertEquals(15, eval.breakdown.appFocusPoints)
        assertEquals(15, eval.breakdown.pickupPoints)
    }

    @Test
    fun heavyUsageWithDetoxViolationsDropsToLowOrCritical() {
        val prefs = DetoxPreferences(scheduleEnabled = true)
        val summary = sampleSummary(
            totalMin = 520,
            allowedMin = 40,
            nonAllowedMin = 480,
            detoxTotalMin = 90,
            detoxViolationMin = 80,
            unlocks = 120,
            topApps = listOf(
                AppUsageItem(
                    packageName = "com.example.video",
                    label = "Video",
                    totalTimeMs = 300 * 60_000L,
                    detoxWindowTimeMs = 60 * 60_000L,
                    isAllowedApp = false
                )
            )
        )

        val eval = DetoxScoreCalculator.evaluateDay(summary, prefs)
        assertTrue("Expected critical or needs work score, got ${eval.score}", eval.score < 35)
        assertEquals(DetoxScoreGrade.CRITICAL, eval.grade)
        assertEquals(0, eval.breakdown.disciplinePoints)
        assertEquals(0, eval.breakdown.pickupPoints)
        assertTrue(eval.insights.any { it.contains("Video") })
    }

    @Test
    fun disabledScheduleCapsDisciplineAt15AndIncludesReminder() {
        val prefs = DetoxPreferences(scheduleEnabled = false)
        val summary = sampleSummary(
            totalMin = 60,
            allowedMin = 50,
            nonAllowedMin = 10,
            unlocks = 12
        )

        val eval = DetoxScoreCalculator.evaluateDay(summary, prefs)
        assertEquals(15, eval.breakdown.disciplinePoints)
        assertEquals(85, eval.score)
        assertEquals(DetoxScoreGrade.GOOD, eval.grade)
        assertTrue(eval.insights.any { it.contains("Lịch Detox tự động đang tắt") })
    }

    @Test
    fun previousDayComparisonProducesDeltaInsight() {
        val prefs = DetoxPreferences(scheduleEnabled = true)
        val yesterday = sampleSummary(totalMin = 210, nonAllowedMin = 150, unlocks = 55)
        val today = sampleSummary(totalMin = 120, allowedMin = 90, nonAllowedMin = 30, unlocks = 25)

        val eval = DetoxScoreCalculator.evaluateDay(today, prefs, yesterday)
        assertTrue(eval.insights.any { it.contains("Giảm") })
    }
}
