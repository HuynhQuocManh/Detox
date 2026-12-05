package com.example.model

import kotlin.math.roundToInt

object DetoxScoreCalculator {

    /**
     * Evaluates how well the user practiced digital detox on a given day on a 0..100 scale:
     * 1. Total Screen Time Control (40 pts): <= 2h gives full 40 pts, scales smoothly down above 2h.
     * 2. Detox Window Discipline (30 pts): penalizes non-allowed app usage during scheduled Detox hours.
     *    If schedule is disabled, capped at 15/30 to encourage enabling automated Detox windows.
     * 3. Non-Essential App Focus (15 pts): rewards keeping distracting/non-allowed app time low.
     * 4. Pickup / Unlock Discipline (15 pts): rewards fewer screen wakeups/pickups per day.
     */
    fun evaluateDay(
        summary: DailyUsageSummary,
        prefs: DetoxPreferences,
        previousDaySummary: DailyUsageSummary? = null
    ): DailyDetoxEvaluation {
        val totalMinutes = msToMinutes(summary.totalScreenTimeMs)
        val nonAllowedMinutes = msToMinutes(summary.nonAllowedAppsTimeMs)
        val detoxTotalMinutes = msToMinutes(summary.detoxWindowTotalMs)
        val detoxViolationMinutes = msToMinutes(summary.detoxWindowViolationMs)
        val unlocks = summary.unlockCount.coerceAtLeast(0)

        // 1. Screen Time Control (0..40)
        val screenTimePoints = when {
            totalMinutes <= 120 -> 40
            totalMinutes <= 180 -> 40 - ((totalMinutes - 120) * 8.0 / 60.0).roundToInt() // 40 -> 32
            totalMinutes <= 300 -> 32 - ((totalMinutes - 180) * 14.0 / 120.0).roundToInt() // 32 -> 18
            totalMinutes <= 480 -> 18 - ((totalMinutes - 300) * 14.0 / 180.0).roundToInt() // 18 -> 4
            totalMinutes <= 600 -> 4 - ((totalMinutes - 480) * 4.0 / 120.0).roundToInt() // 4 -> 0
            else -> 0
        }.coerceIn(0, 40)

        // 2. Detox Window Discipline (0..30)
        val disciplinePoints = if (!prefs.scheduleEnabled) {
            // Auto-schedule turned off -> max half discipline credit, nudges user to enable it
            (15 - (nonAllowedMinutes / 24.0).roundToInt()).coerceIn(4, 15)
        } else {
            val violationPenalty = (detoxViolationMinutes * 0.85).roundToInt()
            val excessiveAllowedInDetox = (detoxTotalMinutes - detoxViolationMinutes - 20).coerceAtLeast(0)
            val allowedPenalty = (excessiveAllowedInDetox * 0.25).roundToInt()
            (30 - violationPenalty - allowedPenalty).coerceIn(0, 30)
        }

        // 3. App Focus / Non-Allowed App Control (0..15)
        val nonAllowedRatio = if (totalMinutes > 0) {
            nonAllowedMinutes.toDouble() / totalMinutes.toDouble()
        } else {
            0.0
        }
        val appFocusPoints = when {
            totalMinutes == 0 -> 15
            nonAllowedMinutes <= 25 -> 15
            else -> {
                val minutePenalty = ((nonAllowedMinutes - 25) * 11.0 / 180.0)
                val ratioPenalty = (nonAllowedRatio - 0.25).coerceAtLeast(0.0) * 8.0
                (15.0 - minutePenalty - ratioPenalty).roundToInt()
            }
        }.coerceIn(0, 15)

        // 4. Pickup / Unlock Discipline (0..15)
        val pickupPoints = when {
            unlocks <= 25 -> 15
            unlocks >= 115 -> 0
            else -> (15.0 - ((unlocks - 25) * 15.0 / 90.0)).roundToInt()
        }.coerceIn(0, 15)

        val totalScore = (screenTimePoints + disciplinePoints + appFocusPoints + pickupPoints)
            .coerceIn(0, 100)

        val grade = when {
            totalScore >= 90 -> DetoxScoreGrade.EXCELLENT
            totalScore >= 75 -> DetoxScoreGrade.GOOD
            totalScore >= 55 -> DetoxScoreGrade.AVERAGE
            totalScore >= 35 -> DetoxScoreGrade.NEEDS_WORK
            else -> DetoxScoreGrade.CRITICAL
        }

        val verdictSummary = buildVerdictSummary(
            grade = grade,
            totalMinutes = totalMinutes,
            detoxViolationMinutes = detoxViolationMinutes,
            scheduleEnabled = prefs.scheduleEnabled
        )

        val insights = buildInsights(
            summary = summary,
            prefs = prefs,
            previousDaySummary = previousDaySummary
        )

        return DailyDetoxEvaluation(
            score = totalScore,
            grade = grade,
            verdictSummary = verdictSummary,
            breakdown = DetoxScoreBreakdown(
                screenTimePoints = screenTimePoints,
                disciplinePoints = disciplinePoints,
                appFocusPoints = appFocusPoints,
                pickupPoints = pickupPoints
            ),
            insights = insights
        )
    }

    private fun buildVerdictSummary(
        grade: DetoxScoreGrade,
        totalMinutes: Int,
        detoxViolationMinutes: Int,
        scheduleEnabled: Boolean
    ): String {
        if (totalMinutes <= 5) {
            return "Thời gian dùng máy gần như bằng 0. Bạn đang giữ được sự tĩnh lặng tuyệt vời."
        }
        return when (grade) {
            DetoxScoreGrade.EXCELLENT ->
                "Bạn làm chủ hoàn toàn chiếc điện thoại hôm nay và giữ vững nhịp sống tối giản."
            DetoxScoreGrade.GOOD ->
                "Thói quen sử dụng rất cân bằng, ít bị cuốn vào các ứng dụng gây xao nhãng."
            DetoxScoreGrade.AVERAGE -> if (detoxViolationMinutes > 10) {
                "Vẫn còn dùng ứng dụng ngoài danh sách trong giờ Detox. Hãy bật Device Owner để khóa cứng hơn."
            } else {
                "Mức sử dụng ở ngưỡng vừa phải. Nên rút ngắn thêm các phiên mở máy rời rạc."
            }
            DetoxScoreGrade.NEEDS_WORK -> if (!scheduleEnabled) {
                "Thời gian màn hình khá cao và lịch Detox đang tắt. Hãy bật lịch tự động để hạn chế."
            } else {
                "Thời gian dùng điện thoại hôm nay khá cao. Hãy lọc bớt app không thiết yếu."
            }
            DetoxScoreGrade.CRITICAL ->
                "Bạn bị cuốn vào màn hình quá nhiều hôm nay. Nên kích hoạt khóa nghiêm ngặt ngay tối nay."
        }
    }

    private fun buildInsights(
        summary: DailyUsageSummary,
        prefs: DetoxPreferences,
        previousDaySummary: DailyUsageSummary?
    ): List<String> {
        val insights = mutableListOf<String>()
        val totalMinutes = msToMinutes(summary.totalScreenTimeMs)
        val nonAllowedMinutes = msToMinutes(summary.nonAllowedAppsTimeMs)
        val detoxViolationMinutes = msToMinutes(summary.detoxWindowViolationMs)

        // 1. Top app observation
        val topApp = summary.topApps.firstOrNull()
        if (topApp != null && topApp.totalTimeMs >= 60_000L) {
            insights.add(
                "Dùng nhiều nhất: ${topApp.label} (${formatDurationShort(topApp.totalTimeMs)})."
            )
        } else if (totalMinutes == 0) {
            insights.add("Chưa ghi nhận thời lượng sử dụng đáng kể trong ngày này.")
        }

        // 2. Detox schedule compliance
        if (prefs.scheduleEnabled) {
            val range = DetoxScheduleCalculator.formatTime(prefs.startHour, prefs.startMinute) +
                "–" + DetoxScheduleCalculator.formatTime(prefs.endHour, prefs.endMinute)
            if (detoxViolationMinutes == 0) {
                insights.add("Tuân thủ tốt khung giờ Detox ($range): 0 phút mở app ngoài danh sách.")
            } else {
                insights.add("Đã dùng $detoxViolationMinutes phút app ngoài danh sách trong giờ Detox ($range).")
            }
        } else {
            insights.add("Lịch Detox tự động đang tắt — bật lịch sẽ giúp điểm kỷ luật cao hơn.")
        }

        // 3. Day-over-day delta
        if (previousDaySummary != null && previousDaySummary.totalScreenTimeMs > 0L && totalMinutes > 0) {
            val prevMinutes = msToMinutes(previousDaySummary.totalScreenTimeMs)
            val delta = totalMinutes - prevMinutes
            when {
                delta <= -15 -> insights.add("Giảm ${DetoxScheduleCalculator.formatDuration(-delta)} so với ngày trước đó.")
                delta >= 15 -> insights.add("Tăng ${DetoxScheduleCalculator.formatDuration(delta)} so với ngày trước đó.")
                else -> insights.add("Thời lượng ổn định tương đương ngày trước đó.")
            }
        }

        // 4. Pickups / Non-allowed share
        if (summary.unlockCount > 0) {
            val avgPerPickup = if (totalMinutes > 0) (totalMinutes / summary.unlockCount).coerceAtLeast(1) else 0
            if (avgPerPickup > 0) {
                insights.add("Mở màn hình ${summary.unlockCount} lần · Trung bình ${avgPerPickup}p mỗi lượt.")
            } else {
                insights.add("Mở màn hình ${summary.unlockCount} lần trong ngày.")
            }
        } else if (nonAllowedMinutes > 0 && totalMinutes > 0) {
            val pct = ((nonAllowedMinutes * 100.0) / totalMinutes).roundToInt().coerceIn(0, 100)
            insights.add("$pct% thời lượng dành cho ứng dụng ngoài danh sách cho phép.")
        }

        return insights.take(4)
    }

    fun msToMinutes(ms: Long): Int = (ms.coerceAtLeast(0L) / 60_000L).toInt()

    fun formatDurationShort(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L).toInt()
        val totalMinutes = totalSeconds / 60
        return when {
            totalMinutes >= 60 -> {
                val h = totalMinutes / 60
                val m = totalMinutes % 60
                if (m > 0) "${h}g ${m}p" else "${h} giờ"
            }
            totalMinutes >= 1 -> "${totalMinutes}p"
            totalSeconds > 0 -> "${totalSeconds}s"
            else -> "0p"
        }
    }
}
