package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DetoxPreferencesRepository
import com.example.model.DetoxScheduleCalculator
import com.example.ui.LauncherUiState
import com.example.ui.components.ScheduleTimelineBar
import com.example.ui.components.WebFilterAppsDialog
import com.example.vpn.WebDomainPolicy

private enum class TimePickTarget { START, END }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    uiState: LauncherUiState,
    onBack: () -> Unit,
    onSelectTestDuration: (Int) -> Unit,
    onStartTestDetox: () -> Unit,
    onCopyAdbCommand: () -> Unit,
    onRefreshDeviceOwner: () -> Unit,
    onClearDeviceOwner: () -> Unit,
    onSetScheduleEnabled: (Boolean) -> Unit,
    onSetCategoryScheduleMode: (Boolean) -> Unit,
    onSetStartTime: (Int, Int) -> Unit,
    onSetEndTime: (Int, Int) -> Unit,
    onApplyPreset: (Int, Int, Int, Int) -> Unit,
    onOpenAllowedApps: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenHomeLauncherSettings: () -> Unit,
    onToggleWebFilteredPackage: (String) -> Unit,
    onResetWebFilteredPackages: () -> Unit,
    onSetDarkMode: (Boolean) -> Unit,
    onSetShowMonochromeIcons: (Boolean) -> Unit,
    onSetUse24HourClock: (Boolean) -> Unit
) {
    var activePicker by remember { mutableStateOf<TimePickTarget?>(null) }
    var showClearOwnerDialog by remember { mutableStateOf(false) }
    var showCustomTestDurationDialog by remember { mutableStateOf(false) }
    var showWebFilterAppsDialog by remember { mutableStateOf(false) }
    val prefs = uiState.preferences
    val status = uiState.scheduleStatus

    val allConfiguredAllowed = remember(prefs) { prefs.allConfiguredAllowedPackages() }
    val allowedCount = uiState.allInstalledApps.count { it.packageName in allConfiguredAllowed }
    val mainCategoryAppCount = remember(prefs, uiState.allInstalledApps) {
        val mainPkgs = prefs.mainCategoryPackages()
        uiState.allInstalledApps.count { it.packageName in mainPkgs }
    }
    val hiddenDuringDetoxCount = (uiState.allInstalledApps.size - allowedCount).coerceAtLeast(0)
    val webFilteredInstalledCount = remember(uiState.allInstalledApps, prefs.webFilteredPackages) {
        uiState.allInstalledApps.count { app ->
            app.packageName in prefs.webFilteredPackages &&
                !WebDomainPolicy.shouldBypassVpnForPackage(app.packageName)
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
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("settings_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_navigate_back),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Cài đặt Detox",
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // SECTION 0: TEST DETOX & HARD APP BLOCKER
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("TEST DETOX & KHÓA CỨNG NGHIÊM NGẶT")

                    // Strict Timed Test Detox Card
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_test_detox_card"),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Bolt,
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp),
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Test Detox (Khóa nghiêm ngặt)",
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Kích hoạt ngay trạng thái khóa nghiêm ngặt. Khi Test Detox, chỉ hiện app ở mục Chính ($mainCategoryAppCount app); hết giờ sẽ tự mở khóa.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            // Custom Test Detox duration stepper + direct input + quick presets (1p, 2p, 3p, 4p, ...)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    onClick = {
                                        if (prefs.testDetoxDurationMinutes > 1) {
                                            onSelectTestDuration(prefs.testDetoxDurationMinutes - 1)
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("settings_test_duration_minus")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.Remove,
                                            contentDescription = "Giảm 1 phút",
                                            modifier = Modifier.size(20.dp),
                                            tint = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }

                                Surface(
                                    onClick = { showCustomTestDurationDialog = true },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("settings_test_duration_custom")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = "${prefs.testDetoxDurationMinutes} phút",
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Icon(
                                            imageVector = Icons.Filled.Edit,
                                            contentDescription = "Nhập số phút tùy ý",
                                            modifier = Modifier.size(15.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                Surface(
                                    onClick = {
                                        if (prefs.testDetoxDurationMinutes < DetoxPreferencesRepository.MAX_TEST_DURATION_MINUTES) {
                                            onSelectTestDuration(prefs.testDetoxDurationMinutes + 1)
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("settings_test_duration_plus")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.Add,
                                            contentDescription = "Tăng 1 phút",
                                            modifier = Modifier.size(20.dp),
                                            tint = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            // Quick presets: 1, 2, 3, 4 minutes & 5, 10, 15, 30 minutes
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf(1, 2, 3, 4).forEach { mins ->
                                        PresetChip(
                                            label = "${mins}p",
                                            selected = prefs.testDetoxDurationMinutes == mins,
                                            onClick = { onSelectTestDuration(mins) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("settings_test_duration_${mins}m")
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf(5, 10, 15, 30).forEach { mins ->
                                        PresetChip(
                                            label = "${mins}p",
                                            selected = prefs.testDetoxDurationMinutes == mins,
                                            onClick = { onSelectTestDuration(mins) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("settings_test_duration_${mins}m")
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            Surface(
                                onClick = onStartTestDetox,
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("settings_start_test_detox_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "Bật Test Detox ngay (${prefs.testDetoxDurationMinutes} phút)",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
                            }
                        }
                    }

                    // Device Owner (OS-Level Lockdown, Zero Accessibility, Bank-Safe) Card
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_device_owner_card"),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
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
                                        imageVector = if (uiState.isDeviceOwnerActive) {
                                            Icons.Filled.Shield
                                        } else {
                                            Icons.Filled.Lock
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = "Khóa cấp hệ điều hành (Device Owner)",
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }

                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (uiState.isDeviceOwnerActive) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (uiState.isDeviceOwnerActive) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outline
                                        }
                                    )
                                ) {
                                    Text(
                                        text = if (uiState.isDeviceOwnerActive) {
                                            "ĐÃ KÍCH HOẠT"
                                        } else {
                                            "CHƯA BẬT"
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = if (uiState.isDeviceOwnerActive) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(
                                            horizontal = 10.dp,
                                            vertical = 4.dp
                                        )
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = if (uiState.isDeviceOwnerActive) {
                                    "Đang bảo vệ cấp hệ điều hành: Tự động đóng băng app ngoài danh sách, Cài đặt & toàn bộ trình duyệt; chỉ lọc DNS cho các app đã chọn (Zalo, Messenger...) để chặn link web mà vẫn giữ app khác & ngân hàng dùng mạng bình thường."
                                } else {
                                    "Không dùng quyền Accessibility (dùng app ngân hàng bình thường). Kích hoạt 1 lần qua máy tính bằng lệnh ADB dưới đây để đóng băng app, trình duyệt & chỉ lọc DNS cho các app hay mở link (Zalo, Messenger...):"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (!uiState.isDeviceOwnerActive) {
                                Spacer(modifier = Modifier.height(12.dp))

                                // Monospace ADB command box
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = uiState.adbActivationCommand,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .padding(12.dp)
                                            .testTag("settings_adb_command_text")
                                    )
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                Text(
                                    text = "1. Tạm gỡ tài khoản Google trên máy và bật Gỡ lỗi USB.\n" +
                                        "2. Chạy lệnh ADB trên máy tính.\n" +
                                        "3. Đăng nhập lại tài khoản & tắt Gỡ lỗi USB / Tùy chọn nhà phát triển để vào app ngân hàng bình thường.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        onClick = onCopyAdbCommand,
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(46.dp)
                                            .testTag("settings_copy_adb_button")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center,
                                            modifier = Modifier.padding(horizontal = 10.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.ContentCopy,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.onPrimary
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "Sao chép lệnh",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onPrimary
                                            )
                                        }
                                    }

                                    Surface(
                                        onClick = onRefreshDeviceOwner,
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        border = BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme.outline
                                        ),
                                        modifier = Modifier
                                            .height(46.dp)
                                            .testTag("settings_refresh_device_owner_button")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center,
                                            modifier = Modifier.padding(horizontal = 14.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Refresh,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                                tint = MaterialTheme.colorScheme.onSurface
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "Kiểm tra",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            } else {
                                Spacer(modifier = Modifier.height(12.dp))
                                Surface(
                                    onClick = { showClearOwnerDialog = true },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                        .testTag("settings_clear_device_owner_button")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "Gỡ quyền Device Owner (khi cần gỡ app)",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Targeted VPN DNS Web Filter Card (Approach 1)
                    Surface(
                        onClick = { showWebFilterAppsDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_web_filter_apps_button"),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Language,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "App lọc link web (VPN DNS)",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Đang lọc $webFilteredInstalledCount app (Zalo, MXH...) · App khác đi mạng bình thường",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // SECTION 1: DETOX SCHEDULE
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("LỊCH TỰ ĐỘNG ẨN ỨNG DỤNG")

                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            // Master Schedule Toggle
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
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = "Bật lịch Detox tự động",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (prefs.scheduleEnabled) {
                                                if (status.isScheduledWindowActive) {
                                                    "Đang trong khung giờ ẩn ứng dụng"
                                                } else {
                                                    "Ngoài khung giờ · Đang hiện tất cả"
                                                }
                                            } else {
                                                "Tạm tắt · Luôn hiện tất cả ứng dụng"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                MonochromeSwitch(
                                    checked = prefs.scheduleEnabled,
                                    onCheckedChange = onSetScheduleEnabled,
                                    modifier = Modifier.testTag("settings_schedule_switch")
                                )
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            // Schedule Mode Switcher: Per-Category vs Single Global Window
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                PolarityButton(
                                    label = "Theo giờ từng mục",
                                    selected = prefs.categoryScheduleMode,
                                    onClick = { onSetCategoryScheduleMode(true) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("settings_schedule_mode_categories")
                                )
                                PolarityButton(
                                    label = "1 khung giờ chung",
                                    selected = !prefs.categoryScheduleMode,
                                    onClick = { onSetCategoryScheduleMode(false) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("settings_schedule_mode_global")
                                )
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            if (prefs.categoryScheduleMode) {
                                // Per-Category Independent Schedules Summary
                                ScheduleTimelineBar(status = status)

                                Spacer(modifier = Modifier.height(10.dp))

                                Text(
                                    text = when {
                                        !prefs.scheduleEnabled ->
                                            "Lịch khóa tự động đang tắt · Nhấn công tắc trên để bật"
                                        status.durationMinutes > 0 ->
                                            "Tổng thời lượng lịch từng mục: ${DetoxScheduleCalculator.formatDuration(status.durationMinutes)} mỗi ngày"
                                        else ->
                                            "Chưa có khung giờ mục nào đang bật"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Spacer(modifier = Modifier.height(12.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Spacer(modifier = Modifier.height(10.dp))

                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    prefs.appCategories.forEach { cat ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(onClick = onOpenAllowedApps)
                                                .padding(horizontal = 6.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = cat.name,
                                                    style = MaterialTheme.typography.titleSmall.copy(
                                                        fontWeight = FontWeight.SemiBold
                                                    ),
                                                    color = if (cat.enabled) {
                                                        MaterialTheme.colorScheme.onSurface
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                )
                                                Text(
                                                    text = "${cat.packages.size} ứng dụng riêng",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                text = cat.formattedTimeRange(),
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontWeight = if (cat.enabled) FontWeight.SemiBold else FontWeight.Normal
                                                ),
                                                color = if (cat.enabled) {
                                                    MaterialTheme.colorScheme.onSurface
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                                Surface(
                                    onClick = onOpenAllowedApps,
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                        .testTag("settings_edit_category_schedules")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "Chỉnh giờ & danh sách app từng mục",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            } else {
                                // Start & End Time Picker Cards
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    TimeSlotCard(
                                        label = "BẮT ĐẦU ẨN",
                                        timeText = DetoxScheduleCalculator.formatTime(
                                            prefs.startHour,
                                            prefs.startMinute
                                        ),
                                        enabled = prefs.scheduleEnabled,
                                        onClick = { activePicker = TimePickTarget.START },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("settings_start_time_button")
                                    )

                                    TimeSlotCard(
                                        label = "HIỆN LẠI LÚC",
                                        timeText = DetoxScheduleCalculator.formatTime(
                                            prefs.endHour,
                                            prefs.endMinute
                                        ),
                                        enabled = prefs.scheduleEnabled,
                                        onClick = { activePicker = TimePickTarget.END },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("settings_end_time_button")
                                    )
                                }

                                Spacer(modifier = Modifier.height(16.dp))

                                // 24h Monochrome Timeline Visual
                                ScheduleTimelineBar(status = status)

                                Spacer(modifier = Modifier.height(10.dp))

                                val windowDescription = buildString {
                                    if (status.isOvernight) {
                                        append("Qua đêm · ")
                                    } else if (status.startMinutes == status.endMinutes) {
                                        append("Cả ngày · ")
                                    } else {
                                        append("Trong ngày · ")
                                    }
                                    append(DetoxScheduleCalculator.formatDuration(status.durationMinutes))
                                    append(" mỗi ngày")
                                }

                                Text(
                                    text = windowDescription,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Spacer(modifier = Modifier.height(14.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Spacer(modifier = Modifier.height(12.dp))

                                Text(
                                    text = "MẪU NHANH",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    PresetChip(
                                        label = "19:00–07:00",
                                        selected = prefs.startHour == 19 && prefs.startMinute == 0 &&
                                            prefs.endHour == 7 && prefs.endMinute == 0,
                                        onClick = { onApplyPreset(19, 0, 7, 0) },
                                        modifier = Modifier.weight(1f)
                                    )
                                    PresetChip(
                                        label = "22:00–06:30",
                                        selected = prefs.startHour == 22 && prefs.startMinute == 0 &&
                                            prefs.endHour == 6 && prefs.endMinute == 30,
                                        onClick = { onApplyPreset(22, 0, 6, 30) },
                                        modifier = Modifier.weight(1f)
                                    )
                                    PresetChip(
                                        label = "08:30–17:30",
                                        selected = prefs.startHour == 8 && prefs.startMinute == 30 &&
                                            prefs.endHour == 17 && prefs.endMinute == 30,
                                        onClick = { onApplyPreset(8, 30, 17, 30) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }

                // SECTION 2: ALLOWED APPS PICKER
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("ỨNG DỤNG ĐƯỢC PHÉP HIỆN")

                    Surface(
                        onClick = onOpenAllowedApps,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("open_allowed_apps_button"),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.primary
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Apps,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Chọn ứng dụng được hiện",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = "Đang chọn $allowedCount app trong ${prefs.appCategories.size} mục (Chính, Làm việc, Bình thường, Ngủ...) · Cài giờ hiện riêng từng mục",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.78f)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }

                // SECTION 2B: STATS & EVALUATION
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("THỐNG KÊ & TỰ ĐÁNH GIÁ")

                    Surface(
                        onClick = onOpenStats,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_open_stats_button"),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.BarChart,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Thời gian sử dụng & Điểm Detox",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Xem thời lượng dùng máy, biểu đồ 24h & chấm điểm thang 100",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // SECTION 3: APPEARANCE & LAUNCHER
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("GIAO DIỆN & HỆ THỐNG")

                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                            // Default Launcher Row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(onClick = onOpenHomeLauncherSettings)
                                    .padding(vertical = 12.dp)
                                    .testTag("settings_default_launcher_button"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (uiState.isDefaultLauncher) {
                                        Icons.Filled.CheckCircle
                                    } else {
                                        Icons.Filled.Home
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Launcher mặc định",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (uiState.isDefaultLauncher) {
                                            "Tĩnh Detox đang là màn hình chính mặc định"
                                        } else {
                                            "Nhấn để đặt Tĩnh Detox làm màn hình chính"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            // Monochrome Theme Polarity Toggle (Pure Black vs Paper White)
                            Column(modifier = Modifier.padding(vertical = 14.dp)) {
                                Text(
                                    text = "Tông màu trắng đen",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    PolarityButton(
                                        label = "Nền đen thuần",
                                        selected = prefs.isDarkMode,
                                        onClick = { onSetDarkMode(true) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("settings_theme_dark")
                                    )
                                    PolarityButton(
                                        label = "Nền trắng giấy",
                                        selected = !prefs.isDarkMode,
                                        onClick = { onSetDarkMode(false) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("settings_theme_light")
                                    )
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            // Grayscale Icons toggle
                            SettingSwitchRow(
                                title = "Hiện biểu tượng đen trắng",
                                subtitle = "Tắt để hiển thị danh sách thuần chữ tối giản",
                                checked = prefs.showMonochromeIcons,
                                onCheckedChange = onSetShowMonochromeIcons,
                                testTag = "settings_icons_switch"
                            )

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            // 24-hour clock toggle
                            SettingSwitchRow(
                                title = "Đồng hồ 24 giờ",
                                subtitle = "Hiển thị giờ theo chuẩn 00:00 – 23:59",
                                checked = prefs.use24HourClock,
                                onCheckedChange = onSetUse24HourClock,
                                testTag = "settings_24h_switch"
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    // Monochrome Time Picker Dialog
    activePicker?.let { target ->
        val initialHour = if (target == TimePickTarget.START) prefs.startHour else prefs.endHour
        val initialMinute = if (target == TimePickTarget.START) prefs.startMinute else prefs.endMinute
        val pickerState = rememberTimePickerState(
            initialHour = initialHour,
            initialMinute = initialMinute,
            is24Hour = true
        )

        AlertDialog(
            onDismissRequest = { activePicker = null },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurface,
            title = {
                Text(
                    text = if (target == TimePickTarget.START) {
                        "Giờ bắt đầu ẩn ứng dụng"
                    } else {
                        "Giờ hiện lại tất cả ứng dụng"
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
                        if (target == TimePickTarget.START) {
                            onSetStartTime(pickerState.hour, pickerState.minute)
                        } else {
                            onSetEndTime(pickerState.hour, pickerState.minute)
                        }
                        activePicker = null
                    },
                    modifier = Modifier.testTag("time_picker_confirm")
                ) {
                    Text(
                        text = "Lưu",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { activePicker = null }) {
                    Text(
                        text = "Hủy",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
    }

    if (showCustomTestDurationDialog) {
        var minutesInput by remember(prefs.testDetoxDurationMinutes) {
            mutableStateOf(prefs.testDetoxDurationMinutes.toString())
        }
        val parsedMinutes = minutesInput.trim().toIntOrNull()
        val isValid = parsedMinutes != null &&
            parsedMinutes in 1..DetoxPreferencesRepository.MAX_TEST_DURATION_MINUTES

        AlertDialog(
            onDismissRequest = { showCustomTestDurationDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = {
                Text(
                    text = "Nhập thời gian Test Detox",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Nhập số phút tùy ý (từ 1 đến ${DetoxPreferencesRepository.MAX_TEST_DURATION_MINUTES} phút):",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = minutesInput,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }.take(3)
                            minutesInput = digits
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        suffix = { Text("phút") },
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.onBackground,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            cursorColor = MaterialTheme.colorScheme.onBackground
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_test_duration_input")
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (isValid && parsedMinutes != null) {
                            onSelectTestDuration(parsedMinutes)
                            showCustomTestDurationDialog = false
                        }
                    },
                    enabled = isValid,
                    modifier = Modifier.testTag("custom_test_duration_confirm")
                ) {
                    Text(
                        text = "Áp dụng",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isValid) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomTestDurationDialog = false }) {
                    Text(
                        text = "Hủy",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
    }

    if (showClearOwnerDialog) {
        AlertDialog(
            onDismissRequest = { showClearOwnerDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = {
                Text(
                    text = "Gỡ quyền Device Owner?",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = "Sau khi gỡ quyền Device Owner, tính năng đóng băng ứng dụng ở cấp hệ điều hành sẽ dừng hoạt động và bạn có thể gỡ cài đặt Tĩnh Detox bình thường.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearOwnerDialog = false
                        onClearDeviceOwner()
                    },
                    modifier = Modifier.testTag("confirm_clear_device_owner")
                ) {
                    Text(
                        text = "Gỡ quyền",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearOwnerDialog = false }) {
                    Text(
                        text = "Hủy",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
    }

    if (showWebFilterAppsDialog) {
        WebFilterAppsDialog(
            installedApps = uiState.allInstalledApps,
            webFilteredPackages = prefs.webFilteredPackages,
            restrictedBrowserPackages = uiState.restrictedBrowserPackages,
            onTogglePackage = onToggleWebFilteredPackage,
            onResetDefault = onResetWebFilteredPackages,
            onDismiss = { showWebFilterAppsDialog = false }
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp)
    )
}

@Composable
private fun TimeSlotCard(
    label: String,
    timeText: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            width = 1.dp,
            color = if (enabled) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = timeText,
                style = MaterialTheme.typography.displayMedium.copy(
                    fontWeight = FontWeight.Medium
                ),
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

@Composable
private fun PresetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(40.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
    }
}

@Composable
private fun PolarityButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        MonochromeSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun MonochromeSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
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
