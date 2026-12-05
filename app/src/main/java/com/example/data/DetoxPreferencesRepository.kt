package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppCategory
import com.example.model.AppCategoryCodec
import com.example.model.DefaultAppCategories
import com.example.model.DetoxPreferences
import com.example.vpn.WebDomainPolicy
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.detoxDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "tinh_detox_preferences"
)

class DetoxPreferencesRepository(private val context: Context) {

    private object Keys {
        val SCHEDULE_ENABLED = booleanPreferencesKey("schedule_enabled")
        val CATEGORY_SCHEDULE_MODE = booleanPreferencesKey("category_schedule_mode")
        val START_HOUR = intPreferencesKey("start_hour")
        val START_MINUTE = intPreferencesKey("start_minute")
        val END_HOUR = intPreferencesKey("end_hour")
        val END_MINUTE = intPreferencesKey("end_minute")
        val ALLOWED_PACKAGES = stringSetPreferencesKey("allowed_packages")
        val APP_CATEGORIES = stringPreferencesKey("app_categories")
        val SUSPENDED_PACKAGES = stringSetPreferencesKey("suspended_packages")
        val HIDDEN_PACKAGES = stringSetPreferencesKey("hidden_packages")
        val WEB_FILTERED_PACKAGES = stringSetPreferencesKey("web_filtered_packages")
        val HAS_SEEDED_ALLOWLIST = booleanPreferencesKey("has_seeded_allowlist")
        val TEST_DETOX_END_TIME_MS = longPreferencesKey("test_detox_end_time_ms")
        val TEST_DETOX_DURATION_MINUTES = intPreferencesKey("test_detox_duration_minutes")
        val IS_DARK_MODE = booleanPreferencesKey("is_dark_mode")
        val SHOW_MONOCHROME_ICONS = booleanPreferencesKey("show_monochrome_icons")
        val USE_24_HOUR_CLOCK = booleanPreferencesKey("use_24_hour_clock")
    }

    val preferencesFlow: Flow<DetoxPreferences> = context.detoxDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val legacyAllowed = prefs[Keys.ALLOWED_PACKAGES] ?: emptySet()
            val categories = resolveCategories(prefs, legacyAllowed)
            val effectiveAllowedUnion = categories
                .asSequence()
                .filter { it.enabled }
                .flatMap { it.packages.asSequence() }
                .toSet()

            DetoxPreferences(
                scheduleEnabled = prefs[Keys.SCHEDULE_ENABLED] ?: false,
                categoryScheduleMode = prefs[Keys.CATEGORY_SCHEDULE_MODE] ?: true,
                startHour = prefs[Keys.START_HOUR] ?: 19,
                startMinute = prefs[Keys.START_MINUTE] ?: 0,
                endHour = prefs[Keys.END_HOUR] ?: 7,
                endMinute = prefs[Keys.END_MINUTE] ?: 0,
                allowedPackages = effectiveAllowedUnion,
                appCategories = categories,
                suspendedPackages = prefs[Keys.SUSPENDED_PACKAGES] ?: emptySet(),
                hiddenPackages = prefs[Keys.HIDDEN_PACKAGES] ?: emptySet(),
                webFilteredPackages = prefs[Keys.WEB_FILTERED_PACKAGES] ?: WebDomainPolicy.DEFAULT_WEB_FILTER_PACKAGES,
                hasSeededInitialAllowlist = prefs[Keys.HAS_SEEDED_ALLOWLIST] ?: false,
                testDetoxEndTimeMs = prefs[Keys.TEST_DETOX_END_TIME_MS] ?: 0L,
                testDetoxDurationMinutes = (prefs[Keys.TEST_DETOX_DURATION_MINUTES] ?: 1).coerceIn(1, MAX_TEST_DURATION_MINUTES),
                isDarkMode = prefs[Keys.IS_DARK_MODE] ?: true,
                showMonochromeIcons = prefs[Keys.SHOW_MONOCHROME_ICONS] ?: true,
                use24HourClock = prefs[Keys.USE_24_HOUR_CLOCK] ?: true
            )
        }

    private fun resolveCategories(prefs: Preferences, legacyAllowed: Set<String>): List<AppCategory> {
        val raw = prefs[Keys.APP_CATEGORIES]
        val decoded = AppCategoryCodec.decode(raw)
        return if (decoded.isNotEmpty()) {
            decoded
        } else {
            DefaultAppCategories.createDefaults(seedMainPackages = legacyAllowed)
        }
    }

    private fun writeCategories(prefs: MutablePreferences, categories: List<AppCategory>) {
        prefs[Keys.APP_CATEGORIES] = AppCategoryCodec.encode(categories)
        prefs[Keys.ALLOWED_PACKAGES] = categories
            .asSequence()
            .filter { it.enabled }
            .flatMap { it.packages.asSequence() }
            .toSet()
        prefs[Keys.HAS_SEEDED_ALLOWLIST] = true
    }

    suspend fun setScheduleEnabled(enabled: Boolean) {
        context.detoxDataStore.edit { it[Keys.SCHEDULE_ENABLED] = enabled }
    }

    suspend fun setCategoryScheduleMode(enabled: Boolean) {
        context.detoxDataStore.edit { it[Keys.CATEGORY_SCHEDULE_MODE] = enabled }
    }

    suspend fun setStartTime(hour: Int, minute: Int) {
        context.detoxDataStore.edit {
            it[Keys.START_HOUR] = hour.coerceIn(0, 23)
            it[Keys.START_MINUTE] = minute.coerceIn(0, 59)
        }
    }

    suspend fun setEndTime(hour: Int, minute: Int) {
        context.detoxDataStore.edit {
            it[Keys.END_HOUR] = hour.coerceIn(0, 23)
            it[Keys.END_MINUTE] = minute.coerceIn(0, 59)
        }
    }

    suspend fun setScheduleRange(startHour: Int, startMinute: Int, endHour: Int, endMinute: Int) {
        context.detoxDataStore.edit {
            it[Keys.SCHEDULE_ENABLED] = true
            it[Keys.CATEGORY_SCHEDULE_MODE] = false
            it[Keys.START_HOUR] = startHour.coerceIn(0, 23)
            it[Keys.START_MINUTE] = startMinute.coerceIn(0, 59)
            it[Keys.END_HOUR] = endHour.coerceIn(0, 23)
            it[Keys.END_MINUTE] = endMinute.coerceIn(0, 59)
        }
    }

    suspend fun togglePackageInCategory(categoryId: String, packageName: String) {
        context.detoxDataStore.edit { prefs ->
            val current = resolveCategories(prefs, prefs[Keys.ALLOWED_PACKAGES] ?: emptySet())
            val updated = current.map { cat ->
                if (cat.id == categoryId) {
                    val nextPackages = if (packageName in cat.packages) {
                        cat.packages - packageName
                    } else {
                        cat.packages + packageName
                    }
                    cat.copy(packages = nextPackages)
                } else {
                    cat
                }
            }
            writeCategories(prefs, updated)
        }
    }

    suspend fun setPackageCategories(packageName: String, selectedCategoryIds: Set<String>) {
        context.detoxDataStore.edit { prefs ->
            val current = resolveCategories(prefs, prefs[Keys.ALLOWED_PACKAGES] ?: emptySet())
            val updated = current.map { cat ->
                val shouldContain = cat.id in selectedCategoryIds
                val nextPackages = if (shouldContain) {
                    cat.packages + packageName
                } else {
                    cat.packages - packageName
                }
                cat.copy(packages = nextPackages)
            }
            writeCategories(prefs, updated)
        }
    }

    suspend fun updateCategorySchedule(
        categoryId: String,
        enabled: Boolean? = null,
        allDay: Boolean? = null,
        startHour: Int? = null,
        startMinute: Int? = null,
        endHour: Int? = null,
        endMinute: Int? = null
    ) {
        context.detoxDataStore.edit { prefs ->
            val current = resolveCategories(prefs, prefs[Keys.ALLOWED_PACKAGES] ?: emptySet())
            val updated = current.map { cat ->
                if (cat.id == categoryId) {
                    cat.copy(
                        enabled = enabled ?: cat.enabled,
                        allDay = allDay ?: cat.allDay,
                        startHour = (startHour ?: cat.startHour).coerceIn(0, 23),
                        startMinute = (startMinute ?: cat.startMinute).coerceIn(0, 59),
                        endHour = (endHour ?: cat.endHour).coerceIn(0, 23),
                        endMinute = (endMinute ?: cat.endMinute).coerceIn(0, 59)
                    )
                } else {
                    cat
                }
            }
            writeCategories(prefs, updated)
        }
    }

    suspend fun addCategory(
        name: String,
        allDay: Boolean = false,
        startHour: Int = 8,
        startMinute: Int = 0,
        endHour: Int = 18,
        endMinute: Int = 0
    ): AppCategory? {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return null
        val newCategory = AppCategory(
            id = "cat_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            enabled = true,
            allDay = allDay,
            startHour = startHour.coerceIn(0, 23),
            startMinute = startMinute.coerceIn(0, 59),
            endHour = endHour.coerceIn(0, 23),
            endMinute = endMinute.coerceIn(0, 59),
            packages = emptySet(),
            isSystemDefault = false
        )
        context.detoxDataStore.edit { prefs ->
            val current = resolveCategories(prefs, prefs[Keys.ALLOWED_PACKAGES] ?: emptySet())
            writeCategories(prefs, current + newCategory)
        }
        return newCategory
    }

    suspend fun renameCategory(categoryId: String, newName: String) {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return
        context.detoxDataStore.edit { prefs ->
            val current = resolveCategories(prefs, prefs[Keys.ALLOWED_PACKAGES] ?: emptySet())
            val updated = current.map { cat ->
                if (cat.id == categoryId) cat.copy(name = cleanName) else cat
            }
            writeCategories(prefs, updated)
        }
    }

    suspend fun deleteCategory(categoryId: String) {
        if (categoryId == DefaultAppCategories.ID_MAIN) return
        context.detoxDataStore.edit { prefs ->
            val current = resolveCategories(prefs, prefs[Keys.ALLOWED_PACKAGES] ?: emptySet())
            val updated = current.filterNot { it.id == categoryId && it.id != DefaultAppCategories.ID_MAIN }
            if (updated.isNotEmpty()) {
                writeCategories(prefs, updated)
            }
        }
    }

    suspend fun addPackagesToCategory(categoryId: String, packages: Set<String>) {
        context.detoxDataStore.edit { prefs ->
            val current = resolveCategories(prefs, prefs[Keys.ALLOWED_PACKAGES] ?: emptySet())
            val updated = current.map { cat ->
                if (cat.id == categoryId) {
                    cat.copy(packages = cat.packages + packages)
                } else {
                    cat
                }
            }
            writeCategories(prefs, updated)
        }
    }

    suspend fun clearCategoryPackages(categoryId: String?) {
        context.detoxDataStore.edit { prefs ->
            val current = resolveCategories(prefs, prefs[Keys.ALLOWED_PACKAGES] ?: emptySet())
            val updated = current.map { cat ->
                if (categoryId == null || cat.id == categoryId) {
                    cat.copy(packages = emptySet())
                } else {
                    cat
                }
            }
            writeCategories(prefs, updated)
        }
    }

    suspend fun setSuspendedPackages(packages: Set<String>) {
        context.detoxDataStore.edit { prefs ->
            prefs[Keys.SUSPENDED_PACKAGES] = packages
        }
    }

    suspend fun setHiddenPackages(packages: Set<String>) {
        context.detoxDataStore.edit { prefs ->
            prefs[Keys.HIDDEN_PACKAGES] = packages
        }
    }

    suspend fun toggleWebFilteredPackage(packageName: String) {
        context.detoxDataStore.edit { prefs ->
            val current = prefs[Keys.WEB_FILTERED_PACKAGES] ?: WebDomainPolicy.DEFAULT_WEB_FILTER_PACKAGES
            prefs[Keys.WEB_FILTERED_PACKAGES] = if (packageName in current) {
                current - packageName
            } else {
                current + packageName
            }
        }
    }

    suspend fun resetWebFilteredPackagesToDefault() {
        context.detoxDataStore.edit { prefs ->
            prefs[Keys.WEB_FILTERED_PACKAGES] = WebDomainPolicy.DEFAULT_WEB_FILTER_PACKAGES
        }
    }

    suspend fun seedInitialAllowedPackagesIfNeeded(packages: Set<String>) {
        context.detoxDataStore.edit { prefs ->
            val alreadySeeded = prefs[Keys.HAS_SEEDED_ALLOWLIST] ?: false
            if (!alreadySeeded) {
                val defaults = DefaultAppCategories.createDefaults(seedMainPackages = packages)
                writeCategories(prefs, defaults)
            }
        }
    }

    suspend fun setTestDetoxDurationMinutes(minutes: Int) {
        context.detoxDataStore.edit {
            it[Keys.TEST_DETOX_DURATION_MINUTES] = minutes.coerceIn(1, MAX_TEST_DURATION_MINUTES)
        }
    }

    suspend fun startTestDetox(durationMinutes: Int, nowEpochMs: Long = System.currentTimeMillis()) {
        val safeMinutes = durationMinutes.coerceIn(1, MAX_TEST_DURATION_MINUTES)
        val endTimeMs = nowEpochMs + (safeMinutes * 60_000L)
        context.detoxDataStore.edit {
            it[Keys.TEST_DETOX_DURATION_MINUTES] = safeMinutes
            it[Keys.TEST_DETOX_END_TIME_MS] = endTimeMs
        }
    }

    suspend fun clearExpiredTestDetox(nowEpochMs: Long = System.currentTimeMillis()) {
        context.detoxDataStore.edit { prefs ->
            val endMs = prefs[Keys.TEST_DETOX_END_TIME_MS] ?: 0L
            if (endMs in 1..nowEpochMs) {
                prefs[Keys.TEST_DETOX_END_TIME_MS] = 0L
            }
        }
    }

    suspend fun setDarkMode(dark: Boolean) {
        context.detoxDataStore.edit { it[Keys.IS_DARK_MODE] = dark }
    }

    suspend fun setShowMonochromeIcons(show: Boolean) {
        context.detoxDataStore.edit { it[Keys.SHOW_MONOCHROME_ICONS] = show }
    }

    suspend fun setUse24HourClock(use24Hour: Boolean) {
        context.detoxDataStore.edit { it[Keys.USE_24_HOUR_CLOCK] = use24Hour }
    }

    companion object {
        const val MAX_TEST_DURATION_MINUTES = 240
    }
}
