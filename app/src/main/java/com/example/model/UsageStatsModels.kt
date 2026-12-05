package com.example.model

import android.graphics.drawable.Drawable

data class AppUsageItem(
    val packageName: String,
    val label: String,
    val totalTimeMs: Long,
    val detoxWindowTimeMs: Long,
    val isAllowedApp: Boolean,
    val icon: Drawable? = null
)

data class HourlyUsageBucket(
    val hour: Int,
    val totalMinutes: Int,
    val inDetoxWindow: Boolean
)

data class DailyUsageSummary(
    val dateKey: String,
    val dayLabel: String,
    val shortDayLabel: String,
    val epochStartMs: Long,
    val totalScreenTimeMs: Long,
    val allowedAppsTimeMs: Long,
    val nonAllowedAppsTimeMs: Long,
    val detoxWindowTotalMs: Long,
    val detoxWindowViolationMs: Long,
    val unlockCount: Int,
    val hourlyBuckets: List<HourlyUsageBucket>,
    val topApps: List<AppUsageItem>
)

enum class DetoxScoreGrade(
    val badge: String,
    val headline: String
) {
    EXCELLENT("XUẤT SẮC", "Cai nghiện điện thoại rất tốt"),
    GOOD("TỐT", "Kiểm soát thói quen ổn định"),
    AVERAGE("TRUNG BÌNH", "Mức dùng vừa phải, cần siết thêm"),
    NEEDS_WORK("CẦN CẢI THIỆN", "Dùng màn hình còn khá nhiều"),
    CRITICAL("BÁO ĐỘNG", "Lệ thuộc màn hình cao hôm nay")
}

data class DetoxScoreBreakdown(
    val screenTimePoints: Int,
    val maxScreenTimePoints: Int = 40,
    val disciplinePoints: Int,
    val maxDisciplinePoints: Int = 30,
    val appFocusPoints: Int,
    val maxAppFocusPoints: Int = 15,
    val pickupPoints: Int,
    val maxPickupPoints: Int = 15
)

data class DailyDetoxEvaluation(
    val score: Int,
    val grade: DetoxScoreGrade,
    val verdictSummary: String,
    val breakdown: DetoxScoreBreakdown,
    val insights: List<String>
)

data class DayDetoxReport(
    val summary: DailyUsageSummary,
    val evaluation: DailyDetoxEvaluation
)

data class DetoxStatsUiState(
    val hasUsagePermission: Boolean = false,
    val isLoading: Boolean = false,
    val selectedDayIndex: Int = 0,
    val reports: List<DayDetoxReport> = emptyList(),
    val lastUpdatedEpochMs: Long = 0L
) {
    val todayReport: DayDetoxReport?
        get() = reports.lastOrNull()

    val selectedReport: DayDetoxReport?
        get() = reports.getOrNull(selectedDayIndex) ?: reports.lastOrNull()
}
