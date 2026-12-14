package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.domain.MediaPaths
import com.mysecret.intimatetracker.domain.PhotoMediaRow
import com.mysecret.intimatetracker.domain.buildMediaManifest
import com.mysecret.intimatetracker.domain.sweepCandidates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaManifestTest {

    @Test
    fun photoInner_acceptsOnlyPathsContainedUnderImages() {
        assertEquals("2026-11/x.jpg", MediaPaths.photoInner("images/2026-11/x.jpg"))
        assertEquals("x.jpg", MediaPaths.photoInner("images/x.jpg"))

        listOf(
            "images/",
            "images//x.jpg",
            "images/../x.jpg",
            "images/./x.jpg",
            "images/a/../b.jpg",
            "/images/x.jpg",
            "images",
            "photo/x.jpg",
            "imagesx/a.jpg",
            "images/a//b.jpg",
            "images/a/./b.jpg",
            "images/a\\b.jpg",
            "images/a%2Fb.jpg",
            "images/a:b.jpg",
            "images/a?b.jpg",
            "images/a\u0000b.jpg",
            "avatars/x.jpg",
        ).forEach { relPath ->
            assertNull("非法照片路径必须被拒绝：$relPath", MediaPaths.photoInner(relPath))
        }
    }

    @Test
    fun avatarInner_usesTheSameContainmentGuard() {
        assertEquals("p1.jpg", MediaPaths.avatarInner("avatars/p1.jpg"))
        assertNull(MediaPaths.avatarInner("avatars/../evil.jpg"))
        assertNull(MediaPaths.avatarInner("images/p1.jpg"))
        assertNull(MediaPaths.avatarInner("avatars/"))
    }

    @Test
    fun buildManifest_keepsOnlyLiveValidUniquePhotosInRowOrder() {
        val rows = listOf(
            PhotoMediaRow("images/2026-11/a.jpg", deletedAt = null),
            PhotoMediaRow("images/2026-11/b.jpg", deletedAt = 5L),
            PhotoMediaRow("images/../evil.jpg", deletedAt = null),
            PhotoMediaRow("images/2026-11/a.jpg", deletedAt = null),
            PhotoMediaRow("images/2026-11/c.jpg", deletedAt = null),
            PhotoMediaRow("avatars/p1.jpg", deletedAt = null),
        )

        val manifest = buildMediaManifest(
            rows = rows,
            localSizeOf = { 10L },
            uploadedIndex = emptyMap(),
        )

        assertEquals(listOf("2026-11/a.jpg", "2026-11/c.jpg"), manifest.live)
        assertEquals(2, manifest.liveCount)
    }

    @Test
    fun buildManifest_localRequiresAnExistingNonEmptyFile() {
        val rows = listOf(
            PhotoMediaRow("images/a.jpg", deletedAt = null),
            PhotoMediaRow("images/b.jpg", deletedAt = null),
            PhotoMediaRow("images/c.jpg", deletedAt = null),
            PhotoMediaRow("images/d.jpg", deletedAt = null),
        )
        val sizes = mapOf("a.jpg" to 100L, "b.jpg" to 0L, "c.jpg" to -1L)

        val manifest = buildMediaManifest(rows, localSizeOf = { sizes[it] }, uploadedIndex = emptyMap())

        assertEquals(mapOf("a.jpg" to 100L), manifest.local)
        assertEquals(listOf("b.jpg", "c.jpg", "d.jpg"), manifest.missing)
    }

    @Test
    fun pendingUpload_comparesLocalSizeWithUploadedIndex() {
        val rows = listOf("a.jpg", "b.jpg", "c.jpg", "d.jpg").map { PhotoMediaRow("images/$it", null) }
        val local = mapOf("a.jpg" to 10L, "b.jpg" to 20L, "c.jpg" to 30L)
        val uploaded = mapOf(
            "a.jpg" to 10L, // 已上传且大小一致
            "b.jpg" to 21L, // 大小不一致：要重传
            "deleted.jpg" to 99L, // 已不在在册：忽略
        )

        val manifest = buildMediaManifest(rows, localSizeOf = { local[it] }, uploadedIndex = uploaded)

        assertEquals(listOf("b.jpg", "c.jpg"), manifest.pendingUpload)
        assertEquals(listOf("d.jpg"), manifest.missing)
        assertFalse(manifest.allUploaded)
        assertEquals(mapOf("a.jpg" to 10L, "b.jpg" to 21L), manifest.uploaded)
    }

    @Test
    fun allUploaded_whenEveryLiveLocalFileMatchesTheIndex() {
        val rows = listOf(PhotoMediaRow("images/a.jpg", null), PhotoMediaRow("images/b.jpg", null))
        val local = mapOf("a.jpg" to 10L, "b.jpg" to 20L)
        val uploaded = mapOf("a.jpg" to 10L, "b.jpg" to 20L, "old.jpg" to 30L)

        val manifest = buildMediaManifest(rows, localSizeOf = { local[it] }, uploadedIndex = uploaded)

        assertTrue(manifest.pendingUpload.isEmpty())
        assertTrue(manifest.missing.isEmpty())
        assertTrue(manifest.allUploaded)
        assertEquals(local, manifest.local)
    }

    @Test
    fun sweepCandidates_returnsOnlyUnreferencedRemoteEntriesSortedAndDeduped() {
        val remote = listOf("2026-11/c.jpg", "2026-11/a.jpg", "2026-11/b.jpg", "2026-11/a.jpg")

        val deletions = sweepCandidates(remote, referenced = setOf("2026-11/b.jpg"))

        assertEquals(listOf("2026-11/a.jpg", "2026-11/c.jpg"), deletions)
    }

    @Test
    fun sweepCandidates_ignoresUnsafeRemotePaths() {
        val remote = listOf(
            "../state/current.zip",
            "a/../../x.jpg",
            "/abs.jpg",
            "",
            "a//b.jpg",
            "..%2Fstate%2Fcurrent.zip",
            "a:b.jpg",
            "a\u0000b.jpg",
            "2026-11/orphan.jpg",
            "2026-11/ok.jpg",
        )

        val deletions = sweepCandidates(remote, referenced = setOf("2026-11/ok.jpg"))

        assertEquals("越界 / 非法远端路径永远不进入删除候选", listOf("2026-11/orphan.jpg"), deletions)
    }
}
