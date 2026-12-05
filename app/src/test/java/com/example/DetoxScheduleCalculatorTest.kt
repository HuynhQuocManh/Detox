package com.example

import com.example.model.DetoxPreferences
import com.example.model.DetoxScheduleCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetoxScheduleCalculatorTest {

    @Test
    fun overnightSchedule_1900to0700_hidesAppsInsideWindowAndShowsOutside() {
        val prefs = DetoxPreferences(
            scheduleEnabled = true,
            startHour = 19,
            startMinute = 0,
            endHour = 7,
            endMinute = 0
        )

        assertFalse(DetoxScheduleCalculator.computeStatus(prefs, 18, 59, 0L).isDetoxActive)
        assertTrue(DetoxScheduleCalculator.computeStatus(prefs, 19, 0, 0L).isDetoxActive)
        assertTrue(DetoxScheduleCalculator.computeStatus(prefs, 23, 30, 0L).isDetoxActive)
        assertTrue(DetoxScheduleCalculator.computeStatus(prefs, 0, 0, 0L).isDetoxActive)
        assertTrue(DetoxScheduleCalculator.computeStatus(prefs, 6, 59, 0L).isDetoxActive)
        assertFalse(DetoxScheduleCalculator.computeStatus(prefs, 7, 0, 0L).isDetoxActive)
        assertFalse(DetoxScheduleCalculator.computeStatus(prefs, 13, 0, 0L).isDetoxActive)

        val nightStatus = DetoxScheduleCalculator.computeStatus(prefs, 21, 0, 0L)
        assertTrue(nightStatus.isOvernight)
        assertEquals(720, nightStatus.durationMinutes)
        assertEquals(600, nightStatus.minutesUntilNextTransition)
    }

    @Test
    fun sameDaySchedule_0830to1730_worksAccurately() {
        val prefs = DetoxPreferences(
            scheduleEnabled = true,
            startHour = 8,
            startMinute = 30,
            endHour = 17,
            endMinute = 30
        )

        assertFalse(DetoxScheduleCalculator.computeStatus(prefs, 8, 29, 0L).isDetoxActive)
        assertTrue(DetoxScheduleCalculator.computeStatus(prefs, 8, 30, 0L).isDetoxActive)
        assertTrue(DetoxScheduleCalculator.computeStatus(prefs, 12, 0, 0L).isDetoxActive)
        assertFalse(DetoxScheduleCalculator.computeStatus(prefs, 17, 30, 0L).isDetoxActive)
    }

    @Test
    fun strictTimedTestDetox_activatesUntilExpiryThenUnlocksAutomatically() {
        val nowMs = 1_000_000L
        val prefs = DetoxPreferences(
            scheduleEnabled = false,
            testDetoxEndTimeMs = nowMs + 60_000L
        )

        val activeStatus = DetoxScheduleCalculator.computeStatus(prefs, 12, 0, nowMs + 15_000L)
        assertTrue(activeStatus.isDetoxActive)
        assertTrue(activeStatus.isTestDetoxActive)
        assertEquals(45L, activeStatus.testDetoxRemainingSeconds)
        assertEquals("00:45", DetoxScheduleCalculator.formatCountdownSeconds(activeStatus.testDetoxRemainingSeconds))

        val expiredStatus = DetoxScheduleCalculator.computeStatus(prefs, 12, 1, nowMs + 60_000L)
        assertFalse(expiredStatus.isDetoxActive)
        assertFalse(expiredStatus.isTestDetoxActive)
        assertEquals(0L, expiredStatus.testDetoxRemainingSeconds)
    }

    @Test
    fun appCategories_resolveAllowedPackagesByCategoryTimeWindow() {
        val categories = listOf(
            com.example.model.AppCategory(
                id = "main",
                name = "Chính",
                enabled = true,
                allDay = true,
                packages = setOf("com.android.dialer"),
                isSystemDefault = true
            ),
            com.example.model.AppCategory(
                id = "work",
                name = "Làm việc",
                enabled = true,
                allDay = false,
                startHour = 8,
                startMinute = 0,
                endHour = 17,
                endMinute = 30,
                packages = setOf("com.slack", "com.google.android.gm"),
                isSystemDefault = true
            ),
            com.example.model.AppCategory(
                id = "sleep",
                name = "Ngủ",
                enabled = true,
                allDay = false,
                startHour = 22,
                startMinute = 0,
                endHour = 6,
                endMinute = 30,
                packages = setOf("com.google.android.deskclock"),
                isSystemDefault = true
            ),
            com.example.model.AppCategory(
                id = "normal",
                name = "Bình thường",
                enabled = false,
                allDay = true,
                packages = setOf("com.spotify.music"),
                isSystemDefault = true
            )
        )
        val prefs = DetoxPreferences(appCategories = categories)

        // At 10:00 -> Chính + Làm việc active (disabled Bình thường excluded)
        val morning = prefs.allowedPackagesAt(10, 0)
        assertTrue("com.android.dialer" in morning)
        assertTrue("com.slack" in morning)
        assertFalse("com.google.android.deskclock" in morning)
        assertFalse("com.spotify.music" in morning)

        // At 23:15 -> Chính + Ngủ active
        val night = prefs.allowedPackagesAt(23, 15)
        assertTrue("com.android.dialer" in night)
        assertTrue("com.google.android.deskclock" in night)
        assertFalse("com.slack" in night)

        // At 06:30 -> Ngủ ends, only Chính active
        val dawn = prefs.allowedPackagesAt(6, 30)
        assertEquals(setOf("com.android.dialer"), dawn)
    }

    @Test
    fun appCategoryCodec_roundtripsVietnameseNamesAndPackages() {
        val original = listOf(
            com.example.model.AppCategory(
                id = "main",
                name = "Chính",
                enabled = true,
                allDay = true,
                startHour = 0,
                startMinute = 0,
                endHour = 23,
                endMinute = 59,
                packages = setOf("com.android.dialer", "com.zing.zalo"),
                isSystemDefault = true
            ),
            com.example.model.AppCategory(
                id = "cat_1",
                name = "Học tập | Tập trung",
                enabled = false,
                allDay = false,
                startHour = 19,
                startMinute = 15,
                endHour = 21,
                endMinute = 45,
                packages = setOf("com.anki.app"),
                isSystemDefault = false
            )
        )
        val encoded = com.example.model.AppCategoryCodec.encode(original)
        val decoded = com.example.model.AppCategoryCodec.decode(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun freshInstallDefaults_detoxIsOffUntilManuallyEnabled() {
        val defaultPrefs = DetoxPreferences()
        assertFalse(defaultPrefs.scheduleEnabled)
        assertTrue(defaultPrefs.appCategories.none { it.enabled })
        assertFalse(DetoxScheduleCalculator.computeStatus(defaultPrefs, 21, 0, 0L).isDetoxActive)
        assertFalse(DetoxScheduleCalculator.computeStatus(defaultPrefs, 2, 0, 0L).isDetoxActive)
        val withCategoryMode = defaultPrefs.copy(categoryScheduleMode = true)
        assertFalse(DetoxScheduleCalculator.computeStatus(withCategoryMode, 10, 0, 0L).isDetoxActive)
        assertFalse(DetoxScheduleCalculator.computeStatus(withCategoryMode, 23, 0, 0L).isDetoxActive)
    }

    @Test
    fun categoryScheduleMode_activatesDifferentHoursAndDistinctAppListsPerCategory() {
        val categories = listOf(
            com.example.model.AppCategory(
                id = "main",
                name = "Chính",
                enabled = true,
                allDay = false,
                startHour = 6,
                startMinute = 30,
                endHour = 8,
                endMinute = 0,
                packages = setOf("com.android.dialer"),
                isSystemDefault = true
            ),
            com.example.model.AppCategory(
                id = "work",
                name = "Làm việc",
                enabled = true,
                allDay = false,
                startHour = 8,
                startMinute = 0,
                endHour = 17,
                endMinute = 30,
                packages = setOf("com.slack", "com.google.android.gm"),
                isSystemDefault = true
            ),
            com.example.model.AppCategory(
                id = "normal",
                name = "Bình thường",
                enabled = false,
                allDay = false,
                startHour = 17,
                startMinute = 30,
                endHour = 22,
                endMinute = 0,
                packages = setOf("com.spotify.music"),
                isSystemDefault = true
            ),
            com.example.model.AppCategory(
                id = "sleep",
                name = "Ngủ",
                enabled = true,
                allDay = false,
                startHour = 22,
                startMinute = 0,
                endHour = 6,
                endMinute = 30,
                packages = setOf("com.google.android.deskclock"),
                isSystemDefault = true
            )
        )
        val prefs = DetoxPreferences(
            scheduleEnabled = true,
            categoryScheduleMode = true,
            appCategories = categories
        )

        // 07:15 -> Chính only
        val morningStatus = DetoxScheduleCalculator.computeStatus(prefs, 7, 15, 0L)
        assertTrue(morningStatus.isDetoxActive)
        assertEquals(setOf("com.android.dialer"), prefs.allowedPackagesAt(7, 15))

        // 10:00 -> Làm việc only (isolated from Chính, Bình thường, Ngủ)
        val workStatus = DetoxScheduleCalculator.computeStatus(prefs, 10, 0, 0L)
        assertTrue(workStatus.isDetoxActive)
        assertEquals(setOf("com.slack", "com.google.android.gm"), prefs.allowedPackagesAt(10, 0))
        // Because Chính runs 06:30–08:00 and Làm việc runs 08:00–17:30 seamlessly, next unlock is at 17:30 (450m)
        assertEquals(450, workStatus.minutesUntilNextTransition)

        // 19:00 -> Bình thường is disabled, so Detox is OFF (break window until 22:00 = 180m)
        val breakStatus = DetoxScheduleCalculator.computeStatus(prefs, 19, 0, 0L)
        assertFalse(breakStatus.isDetoxActive)
        assertEquals(180, breakStatus.minutesUntilNextTransition)

        // 23:30 -> Ngủ only
        val sleepStatus = DetoxScheduleCalculator.computeStatus(prefs, 23, 30, 0L)
        assertTrue(sleepStatus.isDetoxActive)
        assertEquals(setOf("com.google.android.deskclock"), prefs.allowedPackagesAt(23, 30))
        assertTrue(sleepStatus.isOvernight)
    }

    @Test
    fun categoryScheduleMode_allDayMainDoesNotTrapUserDuringDisabledGap() {
        val categories = listOf(
            com.example.model.AppCategory(
                id = "main",
                name = "Chính",
                enabled = true,
                allDay = true,
                packages = setOf("com.android.dialer"),
                isSystemDefault = true
            ),
            com.example.model.AppCategory(
                id = "work",
                name = "Làm việc",
                enabled = true,
                allDay = false,
                startHour = 8,
                startMinute = 0,
                endHour = 12,
                endMinute = 0,
                packages = setOf("com.slack"),
                isSystemDefault = true
            )
        )
        val prefs = DetoxPreferences(
            scheduleEnabled = true,
            categoryScheduleMode = true,
            appCategories = categories
        )

        // During Làm việc (10:00), Detox is active and includes base Chính + Làm việc
        val active = DetoxScheduleCalculator.computeStatus(prefs, 10, 0, 0L)
        assertTrue(active.isDetoxActive)
        assertEquals(setOf("com.android.dialer", "com.slack"), prefs.allowedPackagesAt(10, 0))

        // Outside Làm việc (14:00), Detox unlocks rather than staying locked 24/7
        val unlocked = DetoxScheduleCalculator.computeStatus(prefs, 14, 0, 0L)
        assertFalse(unlocked.isDetoxActive)
    }

    @Test
    fun testDetox_alwaysUsesMainCategoryAppsEvenWhenDisabledOrOtherCategoryActive() {
        val nowMs = 5_000_000L
        val categories = listOf(
            com.example.model.AppCategory(
                id = "main",
                name = "Chính",
                enabled = false,
                allDay = true,
                packages = setOf("com.android.dialer", "com.zing.zalo"),
                isSystemDefault = true
            ),
            com.example.model.AppCategory(
                id = "work",
                name = "Làm việc",
                enabled = true,
                allDay = false,
                startHour = 8,
                startMinute = 0,
                endHour = 17,
                endMinute = 30,
                packages = setOf("com.slack"),
                isSystemDefault = true
            )
        )
        val prefs = DetoxPreferences(
            scheduleEnabled = false,
            categoryScheduleMode = true,
            appCategories = categories,
            testDetoxEndTimeMs = nowMs + 60_000L
        )

        // Even during 10:00 (Làm việc window) or 20:00 (outside any window) with Chính disabled,
        // active Test Detox always pulls from Chính category.
        val statusMorning = DetoxScheduleCalculator.computeStatus(prefs, 10, 0, nowMs + 10_000L)
        assertTrue(statusMorning.isTestDetoxActive)
        assertEquals(
            setOf("com.android.dialer", "com.zing.zalo"),
            prefs.effectiveAllowedPackages(statusMorning, 10, 0)
        )

        val statusNight = DetoxScheduleCalculator.computeStatus(prefs, 20, 0, nowMs + 10_000L)
        assertTrue(statusNight.isTestDetoxActive)
        assertEquals(
            setOf("com.android.dialer", "com.zing.zalo"),
            prefs.effectiveAllowedPackages(statusNight, 20, 0)
        )
    }
}
