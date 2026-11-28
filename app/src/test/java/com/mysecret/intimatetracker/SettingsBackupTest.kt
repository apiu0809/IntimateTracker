package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.sync.SettingsBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupTest {

    @Test
    fun `user preferences are backed up`() {
        listOf(
            "theme.mode",
            "theme.accent_argb",
            "form.field.notes.visible",
            "rhythm.range_days",
            "sync.auto.enabled",
            "webdav.url",
            "webdav.user",
            "lock.enabled",
        ).forEach {
            assertEquals("$it 应当是用户偏好", SettingsBackup.Kind.USER_PREF, SettingsBackup.classify(it))
        }
    }

    @Test
    fun `sync state and secrets are never backed up`() {
        listOf(
            "sync.etag",
            "sync.last_at",
            "sync.local_version",
            "backup.media.missing",
            "webdav.password",
            "unknown.future.key",
        ).forEach {
            assertTrue("$it 不能进备份包", SettingsBackup.classify(it) != SettingsBackup.Kind.USER_PREF)
        }
        assertEquals(SettingsBackup.Kind.SECRET, SettingsBackup.classify("webdav.password"))
    }
}
