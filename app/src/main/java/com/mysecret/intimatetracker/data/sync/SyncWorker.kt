package com.mysecret.intimatetracker.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.mysecret.intimatetracker.data.db.SettingEntity
import com.mysecret.intimatetracker.data.db.SettingsDao
import com.mysecret.intimatetracker.domain.LocalTime
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * 后台备份任务。只从 settings + 加密存储读取配置，失败按类型决定是否重试。
 * 大包上传时用前台服务通知，避免 WorkManager 的 10 分钟限制。
 */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val settings: SettingsDao,
    private val secureStore: SecureStore,
    private val backupManager: BackupManager,
    private val time: LocalTime,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val url = settings.get(WebDavKeys.URL)?.trim().orEmpty()
        val user = settings.get(WebDavKeys.USER).orEmpty()
        val password = secureStore.getPassword()
        if (url.isBlank()) return Result.success()
        settings.put(SettingEntity(BackupManager.KEY_LAST_ATTEMPT, time.now().toString()))

        runCatching { setForeground(SyncNotifications.foregroundInfo(applicationContext)) }

        return when (val result = backupManager.backup(WebDavConfig(url, user, password))) {
            is BackupResult.Success,
            is BackupResult.UpToDate,
            -> {
                settings.put(SettingEntity(BackupManager.KEY_LAST_RESULT, "ok"))
                Result.success()
            }
            is BackupResult.Failure -> {
                settings.put(
                    SettingEntity(BackupManager.KEY_LAST_RESULT, result.message.ifBlank { result.code }),
                )
                if (result.code in TRANSIENT_CODES) Result.retry() else Result.failure()
            }
        }
    }

    private companion object {
        /** 网络/服务端临时错误重试；认证、配置或空间类错误不重试。 */
        val TRANSIENT_CODES = setOf("E_NET", "E_BACKUP", "E_VERIFY")
    }
}
