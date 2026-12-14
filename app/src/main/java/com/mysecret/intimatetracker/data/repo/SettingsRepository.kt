package com.mysecret.intimatetracker.data.repo

import com.mysecret.intimatetracker.data.db.SettingsDao
import com.mysecret.intimatetracker.data.db.SettingEntity
import com.mysecret.intimatetracker.data.sync.SyncTrigger
import com.mysecret.intimatetracker.domain.FormField
import com.mysecret.intimatetracker.domain.RecordEditor
import com.mysecret.intimatetracker.domain.RhythmSettings
import com.mysecret.intimatetracker.domain.ThemeMode
import com.mysecret.intimatetracker.domain.ThemePrefs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepository @Inject constructor(
    private val dao: SettingsDao,
    private val syncScheduler: SyncTrigger,
) {

    /** 简化输入可见性的写入互斥区：连续快速切换时仍按最新值校验 ≥2 规则。 */
    private val visibilityMutex = Mutex()

    fun observeFormVisibility(): Flow<Map<FormField, Boolean>> = dao.observeAll().map { settings ->
        RecordEditor.visibilityFromSettings(settings.associate { it.key to it.value })
    }


    // ---- 节奏卡自定义 ----
    suspend fun rhythmSettings(): RhythmSettings {
        val map = dao.observeAll().first().associate { it.key to it.value }
        fun int(key: String, fallback: Int) = map[key]?.toIntOrNull() ?: fallback
        fun bool(key: String, fallback: Boolean) = map[key]?.toBooleanStrictOrNull() ?: fallback
        return RhythmSettings(
            colorize = bool(RhythmSettings.KEY_COLORIZE, true),
            neutralCapDays = int(RhythmSettings.KEY_NEUTRAL, 7),
            longGapDays = int(RhythmSettings.KEY_LONG_GAP, 14),
            weeklyUnit = bool(RhythmSettings.KEY_WEEKLY, false),
            partnerOnly = bool(RhythmSettings.KEY_PARTNER_ONLY, false),
            rangeDays = int(RhythmSettings.KEY_RANGE, 10),
            showLongestGap = bool(RhythmSettings.KEY_SHOW_LONGEST, true),
        )
    }

    suspend fun saveRhythmSettings(settings: RhythmSettings) {
        put(RhythmSettings.KEY_COLORIZE, settings.colorize.toString())
        put(RhythmSettings.KEY_NEUTRAL, settings.neutralCapDays.toString())
        put(RhythmSettings.KEY_LONG_GAP, settings.longGapDays.toString())
        put(RhythmSettings.KEY_WEEKLY, settings.weeklyUnit.toString())
        put(RhythmSettings.KEY_PARTNER_ONLY, settings.partnerOnly.toString())
        put(RhythmSettings.KEY_RANGE, settings.rangeDays.toString())
        put(RhythmSettings.KEY_SHOW_LONGEST, settings.showLongestGap.toString())
    }

    // ---- 外观 ----
    fun observeTheme(): Flow<ThemePrefs> = dao.observeAll().map { settings ->
        val map = settings.associate { it.key to it.value }
        ThemePrefs(
            seedArgb = map[ThemePrefs.KEY_ACCENT]?.toIntOrNull(),
            mode = runCatching { ThemeMode.valueOf(map[ThemePrefs.KEY_MODE].orEmpty()) }
                .getOrDefault(ThemeMode.AUTO),
            amoled = map[ThemePrefs.KEY_AMOLED] == "true",
            dynamicColor = map[ThemePrefs.KEY_DYNAMIC] == "true",
        )
    }

    suspend fun saveSeed(argb: Int?) {
        if (argb == null) {
            dao.delete(ThemePrefs.KEY_ACCENT)
            syncScheduler.onLocalChange()
        } else {
            put(ThemePrefs.KEY_ACCENT, argb.toString())
        }
    }

    suspend fun saveThemeMode(mode: ThemeMode) {
        put(ThemePrefs.KEY_MODE, mode.name)
    }

    suspend fun saveAmoled(enabled: Boolean) {
        put(ThemePrefs.KEY_AMOLED, enabled.toString())
    }

    suspend fun saveDynamicColor(enabled: Boolean) {
        put(ThemePrefs.KEY_DYNAMIC, enabled.toString())
    }

    /**
     * 简化输入开关的持久化入口：在互斥区内读取当前可见性并套用 module 的 ≥2 规则，
     * 即使调用方基于过期快照连续隐藏，也不会把库写成少于 2 个字段可见。
     *
     * @return 是否真正写入；被规则拒绝或状态未变化时返回 false。
     */
    suspend fun setFieldVisible(field: FormField, visible: Boolean): Boolean = visibilityMutex.withLock {
        val current = currentVisibility()
        val next = RecordEditor.setVisible(current, field, visible)
        if (next == current) return@withLock false
        put(field.settingKey, visible.toString())
        true
    }

    suspend fun visibleCount(): Int = RecordEditor.visibleCount(currentVisibility())

    private suspend fun currentVisibility(): Map<FormField, Boolean> {
        val settings = dao.observeAll().first().associate { it.key to it.value }
        return RecordEditor.visibilityFromSettings(settings)
    }

    /** 设置也要触发备份，否则「只改设置」永远不会上传新快照。 */
    private suspend fun put(key: String, value: String) {
        dao.put(SettingEntity(key, value))
        syncScheduler.onLocalChange()
    }
}
