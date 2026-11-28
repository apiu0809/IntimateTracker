package com.mysecret.intimatetracker.data.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** WebDAV 密码与备份口令等敏感配置，存 EncryptedSharedPreferences，不进 Room。 */
@Singleton
class SecureStore @Inject constructor(
    @ApplicationContext context: Context,
) {

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "secure_settings",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun getPassword(): String = prefs.getString(KEY_WEBDAV_PASSWORD, "").orEmpty()

    fun setPassword(value: String) {
        prefs.edit().putString(KEY_WEBDAV_PASSWORD, value).apply()
    }

    /**
     * 备份加密口令。
     *
     * 故意存在本机加密存储里、而不是备份包里：口令只用于加解密，不能跟着密文走。
     * 换机恢复时需要用户重新输入同一个口令。
     */
    fun getBackupPassphrase(): String = prefs.getString(KEY_BACKUP_PASSPHRASE, "").orEmpty()

    fun setBackupPassphrase(value: String) {
        prefs.edit().putString(KEY_BACKUP_PASSPHRASE, value).apply()
    }

    fun clear() {
        prefs.edit().clear().commit()
    }

    companion object {
        private const val KEY_WEBDAV_PASSWORD = "webdav.password"
        private const val KEY_BACKUP_PASSPHRASE = "backup.passphrase"
    }
}
