package com.mysecret.intimatetracker.ui.sync

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mysecret.intimatetracker.data.db.SettingEntity
import com.mysecret.intimatetracker.data.db.SettingsDao
import com.mysecret.intimatetracker.data.sync.RemoteBackup
import com.mysecret.intimatetracker.data.sync.RestoreResult
import com.mysecret.intimatetracker.data.sync.SecureStore
import com.mysecret.intimatetracker.data.sync.SyncManager
import com.mysecret.intimatetracker.data.sync.SyncResult
import com.mysecret.intimatetracker.data.sync.SyncScheduler
import com.mysecret.intimatetracker.data.sync.WebDavConfig
import com.mysecret.intimatetracker.data.sync.WebDavKeys
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@HiltViewModel
class WebDavSettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsDao,
    private val syncManager: SyncManager,
    private val syncScheduler: SyncScheduler,
    private val secureStore: SecureStore,
) : ViewModel() {

    var url by mutableStateOf("")
        private set
    var user by mutableStateOf("")
        private set
    var password by mutableStateOf("")
        private set
    var status by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var lastSyncAt by mutableStateOf<Long?>(null)
        private set

    var autoEnabled by mutableStateOf(false)
        private set
    var intervalMinutes by mutableStateOf(SyncScheduler.DEFAULT_INTERVAL)
        private set
    var wifiOnly by mutableStateOf(true)
        private set
    var chargingOnly by mutableStateOf(false)
        private set

    /** 云端备份列表；null = 还没拉过。 */
    var remoteBackups by mutableStateOf<List<RemoteBackup>?>(null)
        private set
    var remoteBusy by mutableStateOf(false)
        private set
    var remoteError by mutableStateOf<String?>(null)
        private set

    init {
        viewModelScope.launch {
            url = settings.get(WebDavKeys.URL).orEmpty()
            user = settings.get(WebDavKeys.USER).orEmpty()
            password = secureStore.getPassword()
            settings.put(SettingEntity(WebDavKeys.PASSWORD, ""))
            lastSyncAt = settings.get(SyncManager.KEY_LAST_SYNC)?.toLongOrNull()
            autoEnabled = settings.get(SyncScheduler.KEY_AUTO_ENABLED) == "true"
            intervalMinutes = settings.get(SyncScheduler.KEY_INTERVAL)?.toIntOrNull()
                ?: SyncScheduler.DEFAULT_INTERVAL
            wifiOnly = settings.get(SyncScheduler.KEY_WIFI_ONLY) != "false"
            chargingOnly = settings.get(SyncScheduler.KEY_CHARGING_ONLY) == "true"
        }
    }

    fun onUrlChange(value: String) {
        url = value
    }

    fun onUserChange(value: String) {
        user = value
    }

    fun onPasswordChange(value: String) {
        password = value
    }

    private suspend fun persist() {
        settings.put(SettingEntity(WebDavKeys.URL, url.trim()))
        settings.put(SettingEntity(WebDavKeys.USER, user.trim()))
        settings.put(SettingEntity(WebDavKeys.PASSWORD, ""))
        secureStore.setPassword(password)
    }

    private fun config() = WebDavConfig(url.trim(), user.trim(), password)

    fun updateAutoEnabled(value: Boolean) {
        autoEnabled = value
        viewModelScope.launch {
            settings.put(SettingEntity(SyncScheduler.KEY_AUTO_ENABLED, value.toString()))
            if (value && (url.isBlank() || password.isBlank())) {
                status = "请先填写服务器地址和密码"
            }
            persist()
            syncScheduler.schedulePeriodic()
        }
    }

    fun updateInterval(minutes: Int) {
        intervalMinutes = minutes
        viewModelScope.launch {
            settings.put(SettingEntity(SyncScheduler.KEY_INTERVAL, minutes.toString()))
            syncScheduler.schedulePeriodic()
        }
    }

    fun updateWifiOnly(value: Boolean) {
        wifiOnly = value
        viewModelScope.launch {
            settings.put(SettingEntity(SyncScheduler.KEY_WIFI_ONLY, value.toString()))
            syncScheduler.schedulePeriodic()
        }
    }

    fun updateChargingOnly(value: Boolean) {
        chargingOnly = value
        viewModelScope.launch {
            settings.put(SettingEntity(SyncScheduler.KEY_CHARGING_ONLY, value.toString()))
            syncScheduler.schedulePeriodic()
        }
    }

    fun testConnection() {
        if (busy) return
        busy = true
        viewModelScope.launch {
            persist()
            val result = syncManager.testConnection(config())
            status = result.fold(
                onSuccess = { "连接成功" },
                onFailure = { e -> "连接失败：${e.message ?: e.javaClass.simpleName}" },
            )
            busy = false
        }
    }

    fun syncNow() {
        if (busy) return
        busy = true
        viewModelScope.launch {
            persist()
            status = when (val result = syncManager.sync(config())) {
                is SyncResult.NoChange -> "已是最新，无需同步"
                is SyncResult.Pulled -> "已从云端合并 ${result.mergedRecords} 条"
                is SyncResult.Success -> "同步完成（合并 ${result.mergedRecords} 条）"
                is SyncResult.Failure -> "同步失败：${result.message.ifBlank { result.code }}"
            }
            lastSyncAt = settings.get(SyncManager.KEY_LAST_SYNC)?.toLongOrNull()
            busy = false
        }
    }

    /**
     * 从用户手动选中的本地备份包恢复。
     *
     * 备份来源不设限：本应用「数据导出」写进下载目录的 zip、从 WebDAV 手动下载的
     * `current.zip` / `history/backup-*.zip`，格式完全一样。这里先复制到缓存再交给
     * [SyncManager.restoreFromArchive] 合并 —— 不走文件路径直读，是因为 SAF 的
     * content URI 不能当普通路径用。
     */
    fun restoreFromFile(uri: Uri) {
        if (busy) return
        busy = true
        status = null
        viewModelScope.launch {
            val name = displayName(uri)
            val temp = File(context.cacheDir, "restore-pick.zip")
            try {
                val copied = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            temp.outputStream().use { output -> input.copyTo(output) }
                        } ?: return@runCatching false
                        temp.length() > 0L
                    }.getOrDefault(false)
                }
                if (!copied) {
                    status = "读取「$name」失败，换个文件试试"
                    return@launch
                }
                status = when (val result = syncManager.restoreFromArchive(temp)) {
                    is RestoreResult.Merged -> if (result.changed > 0) {
                        "已从「$name」恢复并合并 ${result.changed} 项"
                    } else {
                        "「$name」与当前数据一致，没有需要恢复的内容"
                    }
                    RestoreResult.InvalidArchive -> "「$name」不是本应用的备份包（缺少数据库）"
                    is RestoreResult.Failure -> "恢复失败：${result.message}"
                }
            } finally {
                withContext(Dispatchers.IO) { temp.delete() }
                busy = false
            }
        }
    }

    /** 取 SAF 文件的显示名；拿不到就退回一个中性称呼。 */
    private fun displayName(uri: Uri): String = runCatching {
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "所选文件"

    /** 长按入口：列一次云端备份（只 propfind，不下载）。 */
    fun loadRemoteBackups() {
        if (remoteBusy) return
        if (url.isBlank() || password.isBlank()) {
            remoteBackups = emptyList()
            remoteError = "请先填写服务器地址和密码"
            return
        }
        remoteBusy = true
        remoteError = null
        viewModelScope.launch {
            persist()
            syncManager.listRemoteBackups(config()).fold(
                onSuccess = {
                    remoteBackups = it
                    remoteError = null
                },
                onFailure = { e ->
                    remoteBackups = emptyList()
                    remoteError = e.message ?: e.javaClass.simpleName
                },
            )
            remoteBusy = false
        }
    }

    /** 长按后在对话框里选中某个云端备份：下载 + 合并。 */
    fun restoreFromCloud(backup: RemoteBackup) {
        if (busy) return
        busy = true
        status = null
        viewModelScope.launch {
            persist()
            status = when (val result = syncManager.restoreFromRemote(config(), backup)) {
                is RestoreResult.Merged -> if (result.changed > 0) {
                    "已从云端「${backup.name}」恢复并合并 ${result.changed} 项"
                } else {
                    "云端「${backup.name}」与当前数据一致，没有需要恢复的内容"
                }
                RestoreResult.InvalidArchive -> "云端「${backup.name}」不是有效的备份包"
                is RestoreResult.Failure -> "从云端恢复失败：${result.message}"
            }
            busy = false
        }
    }
}
