package com.mysecret.intimatetracker.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.mysecret.intimatetracker.data.db.SettingsDao
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * 恢复后后台补图。
 *
 * 恢复本身只下载 1–3MB 的状态包，照片按文件在后台慢慢补；补的过程中 App 可以正常使用，
 * 缺失的照片在界面上会暂时不可见，补齐后自动出现。
 */
@HiltWorker
class MediaFillWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val settings: SettingsDao,
    private val secureStore: SecureStore,
    private val backupManager: BackupManager,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val url = settings.get(WebDavKeys.URL)?.trim().orEmpty()
        if (url.isBlank()) return Result.success()
        val user = settings.get(WebDavKeys.USER).orEmpty()
        val password = secureStore.getPassword()
        return try {
            backupManager.fillMissingMedia(WebDavConfig(url, user, password))
            Result.success()
        } catch (e: SyncException) {
            // 口令不对 / 没填口令，重试也不会变好，等用户处理。
            if (e.code == "E_PASS") Result.failure() else Result.retry()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
