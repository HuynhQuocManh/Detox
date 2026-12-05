package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.InstalledAppsRepository
import com.example.model.AppCategory
import com.example.model.DefaultAppCategories
import com.example.model.DetoxScheduleCalculator
import com.example.model.InstalledApp
import com.example.ui.LauncherUiState
import com.example.ui.components.MonochromeAppIcon

private enum class AllowlistFilter { ALL, ALLOWED, HIDDEN }
private enum class CategoryTimeTarget { START, END }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllowedAppsScreen(
    uiState: LauncherUiState,
    onBack: () -> Unit,
    onToggleAppInCategory: (categoryId: String, packageName: String) -> Unit,
    onSetAppCategories: (packageName: String, categoryIds: Set<String>) -> Unit,
    onUpdateCategorySchedule: (
        categoryId: String,
        enabled: Boolean?,
        allDay: Boolean?,
        startHour: Int?,
        startMinute: Int?,
        endHour: Int?,
        endMinute: Int?
    ) -> Unit,
    onAddCategory: (name: String, onCreated: (String) -> Unit) -> Unit,
    onRenameCategory: (categoryId: String, newName: String) -> Unit,
    onDeleteCategory: (categoryId: String, onDeleted: () -> Unit) -> Unit,
    onSelectEssentials: (categoryId: String) -> Unit,
    onClearAll: (categoryId: String?) -> Unit
) {
    val categories = uiState.preferences.appCategories
    var selectedCategoryId by rememberSaveable {
        mutableStateOf<String?>(DefaultAppCategories.ID_MAIN)
    }
    LaunchedEffect(categories) {
        if (selectedCategoryId != null && categories.none { it.id == selectedCategoryId }) {
            selectedCategoryId = categories.firstOrNull { it.id == DefaultAppCategories.ID_MAIN }?.id
                ?: categories.firstOrNull()?.id
        }
    }
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(AllowlistFilter.ALL) }

    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var renameTargetCategory by remember { mutableStateOf<AppCategory?>(null) }
    var deleteTargetCategory by remember { mutableStateOf<AppCategory?>(null) }
    var timePickerTarget by remember { mutableStateOf<Pair<AppCategory, CategoryTimeTarget>?>(null) }
    var assignDialogApp by remember { mutableStateOf<InstalledApp?>(null) }

    val selectedCategory = remember(categories, selectedCategoryId) {
        categories.firstOrNull { it.id == selectedCategoryId }
    }
    val allConfiguredSet = remember(uiState.preferences) {
        uiState.preferences.allConfiguredAllowedPackages()
    }
    val activeCategoryPackages = selectedCategory?.packages ?: allConfiguredSet

    val totalCount = uiState.allInstalledApps.size
    val selectedCount = uiState.allInstalledApps.count { it.packageName in activeCategoryPackages }
    val unselectedCount = (totalCount - selectedCount).coerceAtLeast(0)

    val displayedApps = remember(
        uiState.allInstalledApps,
        activeCategoryPackages,
        searchQuery,
        filter
    ) {
        val q = searchQuery.trim()
        uiState.allInstalledApps.filter { app ->
            val matchesFilter = when (filter) {
                AllowlistFilter.ALL -> true
                AllowlistFilter.ALLOWED -> app.packageName in activeCategoryPackages
                AllowlistFilter.HIDDEN -> app.packageName !in activeCategoryPackages
            }
            val matchesQuery = q.isEmpty() || app.label.contains(q, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("allowed_apps_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_navigate_back),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Chọn ứng dụng được hiện",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = if (uiState.preferences.categoryScheduleMode) {
                            "Tổng ${allConfiguredSet.size} app · ${categories.size} mục · Giờ & app riêng từng mục"
                        } else {
                            "Tổng ${allConfiguredSet.size} app · ${categories.size} mục · Detox ${uiState.scheduleStatus.formattedRange}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Category Tabs Strip ("Tất cả", "Chính", "Làm việc", "Bình thường", "Ngủ", "+ Thêm mục")
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("allowed_apps_category_tabs"),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "cat_all") {
                    CategoryTabChip(
                        label = "Tất cả (${allConfiguredSet.size})",
                        timeLabel = "Mọi mục",
                        selected = selectedCategoryId == null,
                        isEnabled = true,
                        onClick = { selectedCategoryId = null },
                        modifier = Modifier.testTag("category_tab_all")
                    )
                }
                items(items = categories, key = { it.id }) { category ->
                    val compactTime = when {
                        !category.enabled -> "Đang tắt"
                        category.allDay -> "24/24"
                        else -> "${DetoxScheduleCalculator.formatTime(category.startHour, category.startMinute)}–${DetoxScheduleCalculator.formatTime(category.endHour, category.endMinute)}"
                    }
                    CategoryTabChip(
                        label = "${category.name} (${category.packages.size})",
                        timeLabel = compactTime,
                        selected = selectedCategoryId == category.id,
                        isEnabled = category.enabled,
                        onClick = { selectedCategoryId = category.id },
                        modifier = Modifier.testTag("category_tab_${category.id}")
                    )
                }
                item(key = "cat_add") {
                    Surface(
                        onClick = { showAddCategoryDialog = true },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("category_add_button"),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Thêm mục",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Per-Category Time Schedule Card (shown when a specific category is selected)
            if (selectedCategory != null) {
                Spacer(modifier = Modifier.height(10.dp))
                CategoryScheduleCard(
                    category = selectedCategory,
                    onToggleEnabled = { enabled ->
                        onUpdateCategorySchedule(selectedCategory.id, enabled, null, null, null, null, null)
                    },
                    onToggleAllDay = { allDay ->
                        onUpdateCategorySchedule(selectedCategory.id, null, allDay, null, null, null, null)
                    },
                    onPickStart = { timePickerTarget = selectedCategory to CategoryTimeTarget.START },
                    onPickEnd = { timePickerTarget = selectedCategory to CategoryTimeTarget.END },
                    onRename = { renameTargetCategory = selectedCategory },
                    onDelete = { deleteTargetCategory = selectedCategory }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Search bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = if (selectedCategory != null) {
                            "Tìm app cho mục ${selectedCategory.name}..."
                        } else {
                            "Tìm ứng dụng để gán mục..."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.cd_clear_search),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.onBackground,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    cursorColor = MaterialTheme.colorScheme.onBackground
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("allowed_apps_search_input")
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Filter tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChipButton(
                    label = "Tất cả ($totalCount)",
                    selected = filter == AllowlistFilter.ALL,
                    onClick = { filter = AllowlistFilter.ALL },
                    modifier = Modifier.weight(1f)
                )
                FilterChipButton(
                    label = "Trong mục ($selectedCount)",
                    selected = filter == AllowlistFilter.ALLOWED,
                    onClick = { filter = AllowlistFilter.ALLOWED },
                    modifier = Modifier.weight(1f)
                )
                FilterChipButton(
                    label = "Chưa chọn ($unselectedCount)",
                    selected = filter == AllowlistFilter.HIDDEN,
                    onClick = { filter = AllowlistFilter.HIDDEN },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Quick batch helpers
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val targetEssentialsId = selectedCategory?.id ?: DefaultAppCategories.ID_MAIN
                val targetEssentialsName = selectedCategory?.name ?: "Chính"
                Text(
                    text = "Thêm cơ bản vào $targetEssentialsName",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSelectEssentials(targetEssentialsId) }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("allowed_apps_select_essentials")
                )

                Text(
                    text = if (selectedCategory != null) {
                        "Xóa hết mục ${selectedCategory.name}"
                    } else {
                        "Bỏ chọn tất cả"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onClearAll(selectedCategory?.id) }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("allowed_apps_clear_all")
                )
            }

            Spacer(modifier = Modifier.height(4.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Apps checklist
            if (displayedApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Không có ứng dụng nào trong mục này",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("allowed_apps_list"),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    items(
                        items = displayedApps,
                        key = { it.packageName }
                    ) { app ->
                        val isRestrictedSettings =
                            InstalledAppsRepository.isRestrictedSettingsPackage(app.packageName)
                        val isRestrictedBrowser =
                            app.packageName in uiState.restrictedBrowserPackages ||
                                InstalledAppsRepository.isKnownBrowserPackage(app.packageName)
                        val isAlwaysLocked = isRestrictedSettings || isRestrictedBrowser
                        val isSelectedInCurrent = !isAlwaysLocked && app.packageName in activeCategoryPackages
                        val appCategoryNames = remember(categories, app.packageName) {
                            categories
                                .filter { app.packageName in it.packages }
                                .map { it.name }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    if (isAlwaysLocked) {
                                        onToggleAppInCategory(
                                            selectedCategory?.id ?: DefaultAppCategories.ID_MAIN,
                                            app.packageName
                                        )
                                    } else if (selectedCategory != null) {
                                        onToggleAppInCategory(selectedCategory.id, app.packageName)
                                    } else {
                                        assignDialogApp = app
                                    }
                                }
                                .padding(vertical = 11.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MonochromeAppIcon(
                                drawable = app.icon,
                                label = app.label,
                                size = 36.dp
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subtitle = when {
                                    isRestrictedSettings -> "Luôn khóa nghiêm ngặt khi Detox"
                                    isRestrictedBrowser -> "Luôn khóa trình duyệt (chặn mở link web)"
                                    selectedCategory != null && isSelectedInCurrent -> {
                                        val others = appCategoryNames.filterNot { it == selectedCategory.name }
                                        if (others.isEmpty()) {
                                            "Hiện trong mục ${selectedCategory.name} (${selectedCategory.formattedTimeRange()})"
                                        } else {
                                            "Hiện ở: ${appCategoryNames.joinToString(" · ")}"
                                        }
                                    }
                                    appCategoryNames.isNotEmpty() ->
                                        "Thuộc mục: ${appCategoryNames.joinToString(" · ")}"
                                    else -> "Tự động ẩn & khóa khi Detox"
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelectedInCurrent) {
                                        MaterialTheme.colorScheme.onBackground
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelectedInCurrent) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                border = BorderStroke(
                                    width = 1.5.dp,
                                    color = if (isSelectedInCurrent) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outline
                                    }
                                ),
                                modifier = Modifier.size(26.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    when {
                                        isAlwaysLocked -> {
                                            Icon(
                                                imageVector = Icons.Filled.Lock,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        isSelectedInCurrent -> {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.onPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Time picker dialog for the selected category's Start/End window
    timePickerTarget?.let { (category, target) ->
        val initialHour = if (target == CategoryTimeTarget.START) category.startHour else category.endHour
        val initialMinute = if (target == CategoryTimeTarget.START) category.startMinute else category.endMinute
        val pickerState = rememberTimePickerState(
            initialHour = initialHour,
            initialMinute = initialMinute,
            is24Hour = true
        )

        AlertDialog(
            onDismissRequest = { timePickerTarget = null },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurface,
            title = {
                Text(
                    text = if (target == CategoryTimeTarget.START) {
                        "Mục ${category.name} · Giờ bắt đầu hiện"
                    } else {
                        "Mục ${category.name} · Giờ kết thúc hiện"
                    },
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    TimePicker(
                        state = pickerState,
                        colors = TimePickerDefaults.colors(
                            clockDialColor = MaterialTheme.colorScheme.surfaceVariant,
                            clockDialSelectedContentColor = MaterialTheme.colorScheme.onPrimary,
                            clockDialUnselectedContentColor = MaterialTheme.colorScheme.onSurface,
                            selectorColor = MaterialTheme.colorScheme.primary,
                            containerColor = MaterialTheme.colorScheme.surface,
                            timeSelectorSelectedContainerColor = MaterialTheme.colorScheme.primary,
                            timeSelectorUnselectedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            timeSelectorSelectedContentColor = MaterialTheme.colorScheme.onPrimary,
                            timeSelectorUnselectedContentColor = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (target == CategoryTimeTarget.START) {
                            onUpdateCategorySchedule(
                                category.id,
                                true,
                                false,
                                pickerState.hour,
                                pickerState.minute,
                                null,
                                null
                            )
                        } else {
                            onUpdateCategorySchedule(
                                category.id,
                                true,
                                false,
                                null,
                                null,
                                pickerState.hour,
                                pickerState.minute
                            )
                        }
                        timePickerTarget = null
                    },
                    modifier = Modifier.testTag("category_time_picker_confirm")
                ) {
                    Text("Lưu", color = MaterialTheme.colorScheme.onSurface)
                }
            },
            dismissButton = {
                TextButton(onClick = { timePickerTarget = null }) {
                    Text("Hủy", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    // Add Category Dialog
    if (showAddCategoryDialog) {
        CategoryNameDialog(
            title = "Thêm mục ứng dụng mới",
            initialName = "",
            confirmLabel = "Tạo mục",
            onDismiss = { showAddCategoryDialog = false },
            onConfirm = { newName ->
                showAddCategoryDialog = false
                onAddCategory(newName) { createdId ->
                    selectedCategoryId = createdId
                }
            }
        )
    }

    // Rename Category Dialog
    renameTargetCategory?.let { cat ->
        CategoryNameDialog(
            title = "Đổi tên mục",
            initialName = cat.name,
            confirmLabel = "Lưu tên",
            onDismiss = { renameTargetCategory = null },
            onConfirm = { updatedName ->
                renameTargetCategory = null
                onRenameCategory(cat.id, updatedName)
            }
        )
    }

    // Delete Category Confirmation Dialog
    deleteTargetCategory?.let { cat ->
        AlertDialog(
            onDismissRequest = { deleteTargetCategory = null },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = {
                Text(
                    text = "Xóa mục \"${cat.name}\"?",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = "Khung giờ riêng và danh sách app đã chọn trong mục ${cat.name} (${cat.packages.size} app) sẽ bị xóa. Bạn có thể tạo lại bằng nút + Thêm mục bất cứ lúc nào.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTargetCategory = null
                        onDeleteCategory(cat.id) {
                            selectedCategoryId = DefaultAppCategories.ID_MAIN
                        }
                    },
                    modifier = Modifier.testTag("confirm_delete_category")
                ) {
                    Text(
                        text = "Xóa mục",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargetCategory = null }) {
                    Text(
                        text = "Hủy",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
    }

    // Multi-category assign dialog when tapping an app in "Tất cả" tab
    assignDialogApp?.let { app ->
        val initialSelected = remember(categories, app.packageName) {
            categories.filter { app.packageName in it.packages }.map { it.id }.toSet()
        }
        var pickedIds by remember(app.packageName) { mutableStateOf(initialSelected) }

        AlertDialog(
            onDismissRequest = { assignDialogApp = null },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurface,
            title = {
                Text(
                    text = "Chọn mục cho ${app.label}",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    categories.forEach { cat ->
                        val checked = cat.id in pickedIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    pickedIds = if (checked) pickedIds - cat.id else pickedIds + cat.id
                                }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cat.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = cat.formattedTimeRange(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (checked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                ),
                                modifier = Modifier.size(22.dp)
                            ) {
                                if (checked) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = MaterialTheme.colorScheme.onPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSetAppCategories(app.packageName, pickedIds)
                        assignDialogApp = null
                    }
                ) {
                    Text("Lưu", color = MaterialTheme.colorScheme.onSurface)
                }
            },
            dismissButton = {
                TextButton(onClick = { assignDialogApp = null }) {
                    Text("Hủy", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }
}

@Composable
private fun CategoryTabChip(
    label: String,
    timeLabel: String,
    selected: Boolean,
    isEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else if (isEnabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1
            )
            Text(
                text = timeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.78f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1
            )
        }
    }
}

@Composable
private fun CategoryScheduleCard(
    category: AppCategory,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleAllDay: (Boolean) -> Unit,
    onPickStart: () -> Unit,
    onPickEnd: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("category_schedule_card_${category.id}")
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Schedule,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Lịch hiện mục ${category.name}",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (category.enabled) {
                                "${category.formattedTimeRange()} · ${category.packages.size} ứng dụng"
                            } else {
                                "Đang tạm tắt · App trong mục này sẽ bị ẩn khi Detox"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Switch(
                    checked = category.enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("category_enable_switch_${category.id}"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        checkedBorderColor = MaterialTheme.colorScheme.primary,
                        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                        uncheckedBorderColor = MaterialTheme.colorScheme.outline
                    )
                )
            }

            if (category.enabled) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = { onToggleAllDay(!category.allDay) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (category.allDay) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        border = BorderStroke(
                            1.dp,
                            if (category.allDay) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }
                        ),
                        modifier = Modifier
                            .height(40.dp)
                            .testTag("category_all_day_${category.id}")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        ) {
                            Text(
                                text = "Cả ngày",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (category.allDay) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }

                    TimePillButton(
                        label = "Từ ${DetoxScheduleCalculator.formatTime(category.startHour, category.startMinute)}",
                        enabled = !category.allDay,
                        onClick = onPickStart,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("category_start_time_${category.id}")
                    )

                    TimePillButton(
                        label = "Đến ${DetoxScheduleCalculator.formatTime(category.endHour, category.endMinute)}",
                        enabled = !category.allDay,
                        onClick = onPickEnd,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("category_end_time_${category.id}")
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (category.id == DefaultAppCategories.ID_MAIN && category.allDay) {
                        "Đang bật 24/24 (luôn hiện kèm cùng mục khác). Chạm Từ/Đến để đặt giờ riêng cho Chính."
                    } else if (category.allDay) {
                        "Áp dụng cả ngày: chỉ hiện ${category.packages.size} app được tích trong mục ${category.name}."
                    } else {
                        "Khung giờ riêng ${category.formattedTimeRange()}: danh sách app độc lập (${category.packages.size} app)."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            if (category.id != DefaultAppCategories.ID_MAIN) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onRename,
                        modifier = Modifier.testTag("category_rename_${category.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Đổi tên", color = MaterialTheme.colorScheme.onSurface)
                    }
                    TextButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("category_delete_${category.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Xóa mục", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                Text(
                    text = "Mục Chính mặc định · Danh sách app này luôn được dùng cho Test Detox",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TimePillButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(40.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            1.dp,
            if (enabled) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (enabled) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                },
                maxLines = 1
            )
        }
    }
}

@Composable
private fun CategoryNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var nameText by remember(initialName) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = {
            Text(text = title, style = MaterialTheme.typography.titleLarge)
        },
        text = {
            OutlinedTextField(
                value = nameText,
                onValueChange = { if (it.length <= 24) nameText = it },
                singleLine = true,
                placeholder = { Text("Ví dụ: Học tập, Thể thao...") },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.onBackground,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    cursorColor = MaterialTheme.colorScheme.onBackground
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("category_name_input")
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (nameText.isNotBlank()) onConfirm(nameText) },
                modifier = Modifier.testTag("category_name_confirm")
            ) {
                Text(confirmLabel, color = MaterialTheme.colorScheme.onSurface)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

@Composable
private fun FilterChipButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(38.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
