package com.mysecret.intimatetracker.data.sync

import com.mysecret.intimatetracker.domain.FormField
import java.util.Properties

/**
 * 设置的白名单。
 *
 * 备份包里的 `settings.properties` **只包含 [Kind.USER_PREF]**：
 *  - `DEVICE_ONLY`：同步状态、上次同步时间、备份加密开关等，只对这台设备有意义，恢复后由本机重新生成；
 *  - `SECRET`：密码一类的值，永远不落进备份包（WebDAV 密码在 EncryptedSharedPreferences 里）。
 *
 * 新增设置键时必须显式归到某个命名空间，否则默认按 `DEVICE_ONLY` 处理 —— 宁可漏备，
 * 也不要把将来某个敏感字段悄悄写进云端。
 */
object SettingsBackup {

    enum class Kind { USER_PREF, DEVICE_ONLY, SECRET }

    /** 以这些命名空间开头的键是用户偏好。 */
    private val USER_PREFIXES = listOf(
        "theme.",
        FormField.SETTING_PREFIX,
        "rhythm.",
        "sync.auto.",
        "lock.",
    )

    private val USER_KEYS = setOf(
        "webdav.url",
        "webdav.user",
    )

    private val SECRET_KEYS = setOf(
        "webdav.password",
    )

    fun classify(key: String): Kind {
        if (key in SECRET_KEYS) return Kind.SECRET
        if (key in USER_KEYS) return Kind.USER_PREF
        if (USER_PREFIXES.any(key::startsWith)) return Kind.USER_PREF
        return Kind.DEVICE_ONLY
    }

    fun toProperties(values: Map<String, String>): Properties = Properties().apply {
        values.filterKeys { classify(it) == Kind.USER_PREF }
            .forEach { (key, value) -> setProperty(key, value) }
    }

    /**
     * 读设置文件时再过一遍白名单：即使文件被手工塞进了 `sync.*`，也不会在恢复时
     * 覆盖本机的同步状态。
     */
    fun fromProperties(properties: Properties): Map<String, String> =
        properties.stringPropertyNames()
            .asSequence()
            .filter { classify(it) == Kind.USER_PREF }
            .associateWith { properties.getProperty(it).orEmpty() }

    /**
     * 壁纸取色存在 SharedPreferences（`theme` 文件）里，不在 settings 表。
     * 它也是用户选择，按 `theme.*` 命名空间一起备份；恢复时由 [BackupManager] 写回。
     */
    const val WALLPAPER_PRIMARY = "theme.wallpaper.primary"
    const val WALLPAPER_SECONDARY = "theme.wallpaper.secondary"
    const val WALLPAPER_TERTIARY = "theme.wallpaper.tertiary"
    const val WALLPAPER_FROM_IMAGE = "theme.wallpaper.from_image"

    const val WALLPAPER_PREFS = "theme"
    const val WALLPAPER_PREF_PRIMARY = "wallpaper_seed"
    const val WALLPAPER_PREF_SECONDARY = "wallpaper_secondary"
    const val WALLPAPER_PREF_TERTIARY = "wallpaper_tertiary"
    const val WALLPAPER_PREF_FROM_IMAGE = "wallpaper_from_image"
}
