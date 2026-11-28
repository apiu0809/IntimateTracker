package com.mysecret.intimatetracker.ui.sync

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mysecret.intimatetracker.R
import com.mysecret.intimatetracker.data.sync.RemoteBackup
import com.mysecret.intimatetracker.ui.component.ScreenScaffold
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WebDavSettingsScreen(
    onBack: () -> Unit,
    viewModel: WebDavSettingsViewModel = hiltViewModel(),
) {
    // 恢复文件用 SAF 选：不申请存储权限，系统只把用户选中的这一个文件交给应用。
    val pickRestoreFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.restoreFromFile(uri)
    }
    var showRemotePicker by remember { mutableStateOf(false) }
    ScreenScaffold(title = stringResource(R.string.more_webdav), onBack = onBack) { modifier ->
        Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = viewModel.url,
                onValueChange = viewModel::onUrlChange,
                label = { Text("服务器地址") },
                placeholder = { Text("https://example.com/dav") },
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = viewModel.user,
                onValueChange = viewModel::onUserChange,
                label = { Text("账号") },
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = viewModel.password,
                onValueChange = viewModel::onPasswordChange,
                label = { Text("密码") },
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = viewModel::testConnection,
                    enabled = !viewModel.busy && viewModel.url.isNotBlank(),
                    shape = CircleShape,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("测试连接")
                }
                Button(
                    onClick = viewModel::syncNow,
                    enabled = !viewModel.busy && viewModel.url.isNotBlank(),
                    shape = CircleShape,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("立即同步")
                }
            }

            if (viewModel.busy) {
                // 同步中：Expressive LoadingIndicator，形状随帧变形
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LoadingIndicator(
                        modifier = Modifier.size(22.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text("处理中…", style = MaterialTheme.typography.bodyMedium)
                }
            }

            viewModel.status?.let { status ->
                Text(text = status, style = MaterialTheme.typography.bodyMedium)
            }

            viewModel.lastSyncAt?.let { millis ->
                val formatted = SimpleDateFormat("M月d日 HH:mm", Locale.SIMPLIFIED_CHINESE).format(Date(millis))
                Text(
                    text = "上次同步：$formatted",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 手动恢复：不从 WebDAV 拉，直接把本地备份包（应用导出的 zip、或从云端手动
            // 下载下来的 current.zip / history 包）交给同步器走同一条合并路径。
            Text(
                text = stringResource(R.string.webdav_restore_section),
                style = MaterialTheme.typography.titleMediumEmphasized,
            )
            Text(
                text = stringResource(R.string.webdav_restore_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // 同一个入口两种来源：点按 = 本地文件（SAF，无需权限），长按 = 云端备份列表。
            // 没有用 OutlinedButton，是因为按钮内部会吞掉长按手势。
            Surface(
                shape = CircleShape,
                color = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.primary,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .combinedClickable(
                        enabled = !viewModel.busy,
                        onClick = { pickRestoreFile.launch(arrayOf("*/*")) },
                        onLongClick = {
                            viewModel.loadRemoteBackups()
                            showRemotePicker = true
                        },
                    ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = stringResource(R.string.webdav_restore_pick),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            Text(
                text = stringResource(R.string.webdav_restore_remote_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Text(
                text = stringResource(R.string.webdav_auto_section),
                style = MaterialTheme.typography.titleMediumEmphasized,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.webdav_auto_enabled))
                    Text(
                        text = stringResource(R.string.webdav_auto_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = viewModel.autoEnabled,
                    onCheckedChange = viewModel::updateAutoEnabled,
                )
            }

            if (viewModel.autoEnabled) {
                Text(
                    text = stringResource(R.string.webdav_auto_interval),
                    style = MaterialTheme.typography.labelLargeEmphasized,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        15 to R.string.webdav_interval_15,
                        60 to R.string.webdav_interval_60,
                        360 to R.string.webdav_interval_360,
                        1440 to R.string.webdav_interval_1440,
                    ).forEach { (minutes, labelRes) ->
                        FilterChip(
                            selected = viewModel.intervalMinutes == minutes,
                            onClick = { viewModel.updateInterval(minutes) },
                            label = { Text(stringResource(labelRes)) },
                            shape = MaterialTheme.shapes.small,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.webdav_wifi_only), modifier = Modifier.weight(1f))
                    Switch(checked = viewModel.wifiOnly, onCheckedChange = viewModel::updateWifiOnly)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.webdav_charging_only), modifier = Modifier.weight(1f))
                    Switch(checked = viewModel.chargingOnly, onCheckedChange = viewModel::updateChargingOnly)
                }
            }

            Text(
                text = stringResource(R.string.webdav_retention),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.webdav_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showRemotePicker) {
        RemoteBackupDialog(
            busy = viewModel.remoteBusy,
            error = viewModel.remoteError,
            backups = viewModel.remoteBackups,
            onDismiss = { showRemotePicker = false },
            onRefresh = viewModel::loadRemoteBackups,
            onPick = { backup ->
                showRemotePicker = false
                viewModel.restoreFromCloud(backup)
            },
        )
    }
}

/** 长按「选择备份文件」后的云端备份列表：主快照 + 历史日备。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RemoteBackupDialog(
    busy: Boolean,
    error: String?,
    backups: List<RemoteBackup>?,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onPick: (RemoteBackup) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.webdav_restore_remote_title)) },
        text = {
            Column(Modifier.heightIn(max = 320.dp)) {
                when {
                    busy -> Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LoadingIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = stringResource(R.string.webdav_restore_remote_loading),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    error != null -> Text(
                        text = stringResource(R.string.webdav_restore_remote_error, error),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    backups.isNullOrEmpty() -> Text(
                        text = stringResource(R.string.webdav_restore_remote_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> LazyColumn {
                        items(backups, key = { it.path }) { backup ->
                            RemoteBackupRow(backup = backup, onClick = { onPick(backup) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
        dismissButton = {
            TextButton(onClick = onRefresh, enabled = !busy) {
                Text(stringResource(R.string.webdav_restore_refresh))
            }
        },
    )
}

@Composable
private fun RemoteBackupRow(backup: RemoteBackup, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = backup.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = backupSubtitle(backup),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 「20261128 · 5.9 KB」；没日期的（current.zip）只显示大小。 */
private fun backupSubtitle(backup: RemoteBackup): String {
    val size = if (backup.size >= 1024) {
        String.format(Locale.US, "%.1f KB", backup.size / 1024f)
    } else {
        "${backup.size} B"
    }
    val day = backup.day ?: return size
    return "${day.take(4)}-${day.substring(4, 6)}-${day.substring(6, 8)} · $size"
}
