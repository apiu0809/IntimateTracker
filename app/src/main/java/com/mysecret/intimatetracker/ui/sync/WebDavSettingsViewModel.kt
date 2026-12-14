package com.mysecret.intimatetracker.ui.sync

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mysecret.intimatetracker.data.db.SettingEntity
import com.mysecret.intimatetracker.data.db.SettingsDao
import com.mysecret.intimatetracker.data.sync.BackupManager
import com.mysecret.intimatetracker.data.sync.BackupResult
import com.mysecret.intimatetracker.data.sync.MediaFillOutcome
import com.mysecret.intimatetracker.data.sync.RemoteBackup
import com.mysecret.intimatetracker.data.sync.RestoreOutcome
import com.mysecret.intimatetracker.data.sync.SecureStore
import com.mysecret.intimatetracker.data.sync.SyncScheduler
import com.mysecret.intimatetracker.data.sync.WebDavConfig
import com.mysecret.intimatetracker.data.sync.WebDavKeys
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/** 恢复后的补图状态（读 settings 表，后台 Worker 与界面共享）。 */
data class MediaStatus(
    val missing: Int = 0,
    val total: Int = 0,
    val filling: Boolean = false,
)

/** 等待用户确认的恢复（替换不可逆，先确认再下载/执行）。 */
data class PendingRestore(
    val label: String,
    val cloud: RemoteBackup? = null,
    val local: Uri? = null,
)

@HiltViewModel
class WebDavSettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsDao,
    private val backupManager: BackupManager,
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
    var intervalMinutes by mutableIntStateOf(SyncScheduler.DEFAULT_INTERVAL)
        private set
    var wifiOnly by mutableStateOf(true)
        private set
    var chargingOnly by mutableStateOf(false)
        private set

    var encryptionEnabled by mutableStateOf(false)
        private set
    var passphrase by mutableStateOf("")
        private set

    /** 云端备份列表；null = 还没拉过。 */
    var remoteBackups by mutableStateOf<List<RemoteBackup>?>(null)
        private set
    var remoteBusy by mutableStateOf(false)
        private set
    var remoteError by mutableStateOf<String?>(null)
        private set

    var pendingRestore by mutableStateOf<PendingRestore?>(null)
        private set

    var mediaBusy by mutableStateOf(false)
        private set
    var sweepBusy by mutableStateOf(false)
        private set

    /** 补图进度：已完成 / 总数。 */
    var mediaProgress by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    val mediaStatus: StateFlow<MediaStatus> = settings.observeAll()
        .map { values ->
            val map = values.associate { it.key to it.value }
            MediaStatus(
                missing = map[BackupManager.KEY_MEDIA_MISSING]?.toIntOrNull() ?: 0,
                total = map[BackupManager.KEY_MEDIA_TOTAL]?.toIntOrNull() ?: 0,
                filling = map[BackupManager.KEY_MEDIA_FILLING] == "true",
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MediaStatus())

    init {
        viewModelScope.launch {
            // 旧版本曾把密码明文写进 settings；现在只存 EncryptedSharedPreferences，顺手清掉残留。
            settings.delete(WebDavKeys.PASSWORD)
            reloadConfig()
        }
    }

    /** 从数据库/加密存储重新读一次配置（初始化、以及恢复覆盖设置之后）。 */
    private suspend fun reloadConfig() {
        url = settings.get(WebDavKeys.URL).orEmpty()
        user = settings.get(WebDavKeys.USER).orEmpty()
        password = secureStore.getPassword()
        lastSyncAt = settings.get(BackupManager.KEY_LAST_SYNC)?.toLongOrNull()
        autoEnabled = settings.get(SyncScheduler.KEY_AUTO_ENABLED) == "true"
        intervalMinutes = settings.get(SyncScheduler.KEY_INTERVAL)?.toIntOrNull()
            ?: SyncScheduler.DEFAULT_INTERVAL
        wifiOnly = settings.get(SyncScheduler.KEY_WIFI_ONLY) != "false"
        chargingOnly = settings.get(SyncScheduler.KEY_CHARGING_ONLY) == "true"
        encryptionEnabled = settings.get(BackupManager.KEY_BACKUP_ENCRYPT) == "true"
        passphrase = secureStore.getBackupPassphrase()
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

    fun onPassphraseChange(value: String) {
        passphrase = value
        if (encryptionEnabled) secureStore.setBackupPassphrase(value)
    }

    private suspend fun persist() {
        settings.put(SettingEntity(WebDavKeys.URL, url.trim()))
        settings.put(SettingEntity(WebDavKeys.USER, user.trim()))
        secureStore.setPassword(password)
        if (encryptionEnabled) secureStore.setBackupPassphrase(passphrase)
    }

    private fun config() = WebDavConfig(url.trim(), user.trim(), password)

    // ---------------------------------------------------------------------
    // 自动备份
    // ---------------------------------------------------------------------

    fun updateAutoEnabled(value: Boolean) {
        autoEnabled = value
        viewModelScope.launch {
            settings.put(SettingEntity(SyncScheduler.KEY_AUTO_ENABLED, value.toString()))
            if (value && url.isBlank()) {
                status = "请先填写服务器地址"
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

    // ---------------------------------------------------------------------
    // 加密
    // ---------------------------------------------------------------------

    fun updateEncryption(enabled: Boolean) {
        if (enabled) {
            if (passphrase.length < MIN_PASSPHRASE) {
                status = "备份密码至少 $MIN_PASSPHRASE 位；请先填写再开启"
                return
            }
            encryptionEnabled = true
            secureStore.setBackupPassphrase(passphrase)
            viewModelScope.launch {
                settings.put(SettingEntity(BackupManager.KEY_BACKUP_ENCRYPT, "true"))
                status = "已开启备份加密。请牢记密码：忘记密码将无法恢复备份"
            }
        } else {
            encryptionEnabled = false
            viewModelScope.launch {
                settings.put(SettingEntity(BackupManager.KEY_BACKUP_ENCRYPT, "false"))
                status = "已关闭备份加密，下次备份会以明文上传"
            }
        }
    }

    // ---------------------------------------------------------------------
    // 备份 / 测试连接
    // ---------------------------------------------------------------------

    fun testConnection() {
        if (busy) return
        busy = true
        viewModelScope.launch {
            persist()
            val result = backupManager.testConnection(config())
            status = result.fold(
                onSuccess = { "连接成功" },
                onFailure = { e -> "连接失败：${e.message ?: e.javaClass.simpleName}" },
            )
            busy = false
        }
    }

    fun backupNow() {
        if (busy) return
        if (url.isBlank()) {
            status = "请先填写服务器地址"
            return
        }
        busy = true
        viewModelScope.launch {
            persist()
            status = when (val result = backupManager.backup(config())) {
                BackupResult.UpToDate -> "已是最新，没有需要上传的变化"
                is BackupResult.Success -> if (result.mediaUploaded > 0) {
                    "备份完成：新上传 ${result.mediaUploaded} 张照片"
                } else {
                    "备份完成"
                }
                is BackupResult.Failure -> "备份失败：${result.message.ifBlank { result.code }}"
            }
            lastSyncAt = backupManager.lastBackupAt()
            busy = false
        }
    }

    // ---------------------------------------------------------------------
    // 恢复
    // ---------------------------------------------------------------------

    /** 长按入口：列一次云端备份（只 propfind，不下载）。 */
    fun loadRemoteBackups() {
        if (remoteBusy) return
        if (url.isBlank()) {
            remoteBackups = emptyList()
            remoteError = "请先填写服务器地址"
            return
        }
        remoteBusy = true
        remoteError = null
        viewModelScope.launch {
            persist()
            backupManager.listRemoteBackups(config()).fold(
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

    fun requestRestoreFromCloud(backup: RemoteBackup) {
        pendingRestore = PendingRestore(label = backup.name, cloud = backup)
    }

    fun requestRestoreFromFile(uri: Uri) {
        pendingRestore = PendingRestore(label = displayName(uri), local = uri)
    }

    fun cancelRestore() {
        pendingRestore = null
    }

    fun confirmRestore() {
        val pending = pendingRestore ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            status = null
            val pass = passphrase.takeIf { it.isNotBlank() }
            val outcome = if (pending.cloud != null) {
                persist()
                backupManager.restoreFromRemote(config(), pending.cloud, pass)
            } else {
                val uri = pending.local
                val file = uri?.let { copyToCache(it) }
                if (file == null) {
                    status = "读取「${pending.label}」失败，换个文件试试"
                    pendingRestore = null
                    busy = false
                    return@launch
                }
                try {
                    backupManager.restoreFromLocalFile(file, pass)
                } finally {
                    withContext(Dispatchers.IO) { file.delete() }
                }
            }
            status = describe(outcome, pending.label)
            if (outcome is RestoreOutcome.Replaced) {
                // 备份里可能包含不同的 WebDAV 地址与自动备份配置，恢复后界面与调度都要跟上。
                reloadConfig()
                syncScheduler.schedulePeriodic()
                if (outcome.missingMedia > 0) syncScheduler.fillMissingMedia()
            }
            lastSyncAt = backupManager.lastBackupAt()
            pendingRestore = null
            busy = false
        }
    }

    private fun describe(outcome: RestoreOutcome, name: String): String = when (outcome) {
        is RestoreOutcome.Replaced -> buildString {
            append("已从「$name」恢复：")
            append("${outcome.records} 条记录、${outcome.photos} 张照片")
            if (outcome.missingMedia > 0) {
                append("；${outcome.missingMedia} 张照片正在后台补齐")
            }
            outcome.safetySnapshot?.let { append("。恢复前快照：$it") }
        }
        RestoreOutcome.InvalidArchive -> "「$name」不是有效的备份包（缺少数据库或校验失败）"
        RestoreOutcome.NeedPassphrase -> "该备份已加密，请先填写备份密码后再恢复"
        RestoreOutcome.WrongPassphrase -> "备份密码不正确"
        is RestoreOutcome.TooNew -> "备份来自更新的版本（v${outcome.version}），请先升级 App"
        is RestoreOutcome.TooOld -> "备份来自旧版本（v${outcome.version}），已不再支持恢复；请用当前版本重新备份"
        is RestoreOutcome.Failure -> "恢复失败：${outcome.message}"
    }

    private suspend fun copyToCache(uri: Uri): File? = withContext(Dispatchers.IO) {
        val temp = File(context.cacheDir, "restore-pick.zip")
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            } ?: return@runCatching null
            temp.takeIf { it.length() > 0L }
        }.getOrNull()
    }

    // ---------------------------------------------------------------------
    // 补图 / 清理
    // ---------------------------------------------------------------------

    fun fillMediaNow() {
        if (mediaBusy || busy) return
        if (url.isBlank()) {
            status = "请先填写服务器地址"
            return
        }
        mediaBusy = true
        mediaProgress = null
        viewModelScope.launch {
            persist()
            val result = runCatching {
                backupManager.fillMissingMedia(config()) { done, total ->
                    mediaProgress = done to total
                }
            }
            status = result.fold(
                onSuccess = { outcome: MediaFillOutcome ->
                    if (outcome.filled == 0 && outcome.failed == 0) {
                        "照片已经齐全，没有需要补齐的文件"
                    } else {
                        buildString {
                            append("已补齐 ${outcome.filled} 张照片")
                            if (outcome.failed > 0) append("；${outcome.failed} 张在云端找不到")
                        }
                    }
                },
                onFailure = { e -> "补齐照片失败：${e.message ?: e.javaClass.simpleName}" },
            )
            mediaProgress = null
            mediaBusy = false
        }
    }

    fun sweepRemoteNow() {
        if (sweepBusy || busy) return
        if (url.isBlank()) {
            status = "请先填写服务器地址"
            return
        }
        sweepBusy = true
        viewModelScope.launch {
            persist()
            status = runCatching { backupManager.sweepRemoteMedia(config()) }.fold(
                onSuccess = {
                    "清理完成：删除 ${it.deleted} 个未引用照片，${it.snapshots} 份快照仍引用 ${it.referenced} 个文件"
                },
                onFailure = { e -> "清理失败：${e.message ?: e.javaClass.simpleName}" },
            )
            sweepBusy = false
        }
    }

    /** 取 SAF 文件的显示名；拿不到就退回一个中性称呼。 */
    private fun displayName(uri: Uri): String = runCatching {
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "所选文件"

    private companion object {
        const val MIN_PASSPHRASE = 6
    }
}
