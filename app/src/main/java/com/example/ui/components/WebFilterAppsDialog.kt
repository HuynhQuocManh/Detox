package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.InstalledAppsRepository
import com.example.model.InstalledApp
import com.example.vpn.WebDomainPolicy

@Composable
fun WebFilterAppsDialog(
    installedApps: List<InstalledApp>,
    webFilteredPackages: Set<String>,
    restrictedBrowserPackages: Set<String>,
    onTogglePackage: (String) -> Unit,
    onResetDefault: () -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }

    val sortedFilteredApps = remember(installedApps, webFilteredPackages, restrictedBrowserPackages, searchQuery) {
        val q = searchQuery.trim()
        installedApps
            .asSequence()
            .filter { app ->
                val isBrowser = app.packageName in restrictedBrowserPackages ||
                    InstalledAppsRepository.isKnownBrowserPackage(app.packageName)
                val isSettings = InstalledAppsRepository.isRestrictedSettingsPackage(app.packageName)
                !isBrowser && !isSettings &&
                    (q.isEmpty() || app.label.contains(q, ignoreCase = true))
            }
            .sortedWith(
                compareByDescending<InstalledApp> {
                    it.packageName in webFilteredPackages &&
                        !WebDomainPolicy.shouldBypassVpnForPackage(it.packageName)
                }.thenBy { it.label.lowercase() }
            )
            .toList()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = {
            Text(
                text = "App lọc link web (VPN DNS)",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Chỉ các app được tích mới đi qua bộ lọc DNS để chặn mở web (Zalo, Messenger...). Tất cả app khác đi mạng bình thường.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = "Tìm ứng dụng...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.cd_clear_search),
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.onBackground,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        cursorColor = MaterialTheme.colorScheme.onBackground
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("web_filter_apps_search")
                )

                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .testTag("web_filter_apps_list"),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(items = sortedFilteredApps, key = { it.packageName }) { app ->
                        val isAlwaysBypassed = WebDomainPolicy.shouldBypassVpnForPackage(app.packageName)
                        val isFiltered = !isAlwaysBypassed && app.packageName in webFilteredPackages

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onTogglePackage(app.packageName) }
                                .padding(horizontal = 4.dp, vertical = 10.dp)
                                .testTag("web_filter_app_row_${app.packageName}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MonochromeAppIcon(
                                drawable = app.icon,
                                label = app.label,
                                size = 32.dp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = when {
                                        isAlwaysBypassed -> "Luôn giữ mạng gốc (ngân hàng/bản đồ)"
                                        isFiltered -> "Đang lọc DNS · Chặn link web nội bộ"
                                        else -> "Dùng mạng bình thường (không lọc DNS)"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isFiltered) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = if (isFiltered) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                border = BorderStroke(
                                    width = 1.5.dp,
                                    color = if (isFiltered) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outline
                                    }
                                ),
                                modifier = Modifier.size(24.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    when {
                                        isAlwaysBypassed -> Icon(
                                            imageVector = Icons.Filled.Lock,
                                            contentDescription = null,
                                            modifier = Modifier.size(13.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        isFiltered -> Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                            tint = MaterialTheme.colorScheme.onPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("web_filter_apps_done")
            ) {
                Text("Xong", color = MaterialTheme.colorScheme.onSurface)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onResetDefault,
                modifier = Modifier.testTag("web_filter_apps_reset")
            ) {
                Text("Mặc định", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}
