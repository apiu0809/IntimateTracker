package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.domain.AlbumGrouping
import com.mysecret.intimatetracker.domain.AlbumSection
import com.mysecret.intimatetracker.domain.AlbumTimeline
import com.mysecret.intimatetracker.domain.AlbumTimelinePhoto
import com.mysecret.intimatetracker.domain.AlbumZoom
import com.mysecret.intimatetracker.domain.AlbumZoomLevel
import com.mysecret.intimatetracker.domain.LocalTime
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

/**
 * 相册时间线 / 四档缩放纯模型的 JVM 规则：
 * - 四档列数 / 分组 / 间距，连续进度的分段线性映射、吸附与边界；
 * - 照片按时间倒序（并列保持输入顺序、原始下标原样保留），按本地日 / 月 / 年分组，分组倒序；
 * - 标题用简体中文：今天 / 昨天 / 同年 / 跨年 / 月 / 年，不带相册 / 地点 / 伴侣等后缀；
 * - 时区跨日 / 跨月 / 跨年与「今天」缺省取注入时钟，全部经 LocalTime；
 * - 整个测试类固定以 Locale.US 为默认 Locale 运行，证明中文标题不依赖构建机默认 Locale。
 */
class AlbumTimelineTest {

    companion object {
        private lateinit var originalLocale: Locale

        /** 用非中文的默认 Locale 跑整个测试类，结束后恢复，避免污染同 JVM 的其他测试。 */
        @JvmStatic
        @BeforeClass
        fun useEnglishDefaultLocale() {
            originalLocale = Locale.getDefault()
            Locale.setDefault(Locale.US)
        }

        @JvmStatic
        @AfterClass
        fun restoreDefaultLocale() {
            Locale.setDefault(originalLocale)
        }
    }

    private val shanghai: ZoneId = ZoneId.of("Asia/Shanghai")
    private val newYork: ZoneId = ZoneId.of("America/New_York")

    private fun at(
        zone: ZoneId,
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 12,
        minute: Int = 0,
    ): Long = LocalDateTime.of(year, month, day, hour, minute)
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    /** 固定时钟的 LocalTime；默认是上海 2026-12-18 12:00（相册时间线测试的「今天」= 2026-12-18）。 */
    private fun localTime(
        zone: ZoneId = shanghai,
        now: Long = at(zone, 2026, 12, 18, 12, 0),
    ): LocalTime = LocalTime(zone = zone, clock = Clock.fixed(Instant.ofEpochMilli(now), zone))

    private fun photo(id: String, index: Int, timestamp: Long): AlbumTimelinePhoto =
        AlbumTimelinePhoto(id = id, index = index, timestamp = timestamp)

    // ---------------------------------------------------------------------
    // 四档缩放级别
    // ---------------------------------------------------------------------

    @Test
    fun `four zoom levels expose columns grouping gap and order`() {
        assertEquals(
            listOf(
                AlbumZoomLevel.DAY_4,
                AlbumZoomLevel.DAY_5,
                AlbumZoomLevel.MONTH_8,
                AlbumZoomLevel.YEAR_16,
            ),
            AlbumZoomLevel.entries,
        )
        assertEquals(listOf(4, 5, 8, 16), AlbumZoomLevel.entries.map { it.columns })
        assertEquals(
            listOf(AlbumGrouping.DAY, AlbumGrouping.DAY, AlbumGrouping.MONTH, AlbumGrouping.YEAR),
            AlbumZoomLevel.entries.map { it.grouping },
        )
        assertEquals(listOf(2f, 2f, 1f, 0.75f), AlbumZoomLevel.entries.map { it.gapDp })

        assertEquals(AlbumZoomLevel.DAY_4, AlbumZoomLevel.DEFAULT)
        assertEquals(4, AlbumZoomLevel.DEFAULT.columns)
        assertEquals(AlbumGrouping.DAY, AlbumZoomLevel.DEFAULT.grouping)
        assertEquals(2f, AlbumZoomLevel.DEFAULT.gapDp, 0f)
    }

    @Test
    fun `fromIndex maps each level and clamps out of range indices`() {
        assertEquals(AlbumZoomLevel.DAY_4, AlbumZoomLevel.fromIndex(0))
        assertEquals(AlbumZoomLevel.DAY_5, AlbumZoomLevel.fromIndex(1))
        assertEquals(AlbumZoomLevel.MONTH_8, AlbumZoomLevel.fromIndex(2))
        assertEquals(AlbumZoomLevel.YEAR_16, AlbumZoomLevel.fromIndex(3))

        assertEquals("负数夹到最低档", AlbumZoomLevel.DAY_4, AlbumZoomLevel.fromIndex(-1))
        assertEquals(AlbumZoomLevel.DAY_4, AlbumZoomLevel.fromIndex(Int.MIN_VALUE))
        assertEquals("超过末档夹到最高档", AlbumZoomLevel.YEAR_16, AlbumZoomLevel.fromIndex(4))
        assertEquals(AlbumZoomLevel.YEAR_16, AlbumZoomLevel.fromIndex(Int.MAX_VALUE))

        AlbumZoomLevel.entries.forEachIndexed { index, level ->
            assertEquals(level, AlbumZoomLevel.fromIndex(index))
            assertEquals(index.toFloat(), AlbumZoom.progressOf(level), 0f)
        }
    }

    // ---------------------------------------------------------------------
    // 连续进度：列数 / 间距 / 分组 / 吸附
    // ---------------------------------------------------------------------

    @Test
    fun `max progress is three and every level round trips through progress`() {
        assertEquals(3f, AlbumZoom.MAX_PROGRESS, 0f)
        assertEquals(AlbumZoom.MAX_PROGRESS, AlbumZoom.progressOf(AlbumZoomLevel.entries.last()), 0f)

        AlbumZoomLevel.entries.forEach { level ->
            val progress = AlbumZoom.progressOf(level)
            assertEquals(progress, AlbumZoom.snapProgress(progress), 0f)
            assertEquals(level, AlbumZoom.snapLevel(progress))
            assertEquals(level.columns, AlbumZoom.columnsForProgress(progress))
            assertEquals(level.gapDp, AlbumZoom.gapDpForProgress(progress), 0f)
            assertEquals(level.grouping, AlbumZoom.groupingForProgress(progress))
        }
    }

    @Test
    fun `columns interpolate piecewise linearly and round to int`() {
        assertEquals(4, AlbumZoom.columnsForProgress(0f))
        assertEquals(5, AlbumZoom.columnsForProgress(1f))
        assertEquals(8, AlbumZoom.columnsForProgress(2f))
        assertEquals(16, AlbumZoom.columnsForProgress(3f))

        // 0..1：4→5；0.5 得 4.5，四舍五入到 5。
        assertEquals(4, AlbumZoom.columnsForProgress(0.25f))
        assertEquals(5, AlbumZoom.columnsForProgress(0.5f))
        assertEquals(5, AlbumZoom.columnsForProgress(0.75f))
        // 1..2：5→8；1.5 得 6.5，四舍五入到 7。
        assertEquals(6, AlbumZoom.columnsForProgress(1.25f))
        assertEquals(7, AlbumZoom.columnsForProgress(1.5f))
        assertEquals(7, AlbumZoom.columnsForProgress(1.75f))
        // 2..3：8→16；2.5 得 12。
        assertEquals(10, AlbumZoom.columnsForProgress(2.25f))
        assertEquals(12, AlbumZoom.columnsForProgress(2.5f))
        assertEquals(14, AlbumZoom.columnsForProgress(2.75f))
    }

    @Test
    fun `columns grow monotonically from four to sixteen`() {
        var previous = AlbumZoom.columnsForProgress(0f)
        assertEquals(4, previous)
        for (step in 1..60) {
            val p = step / 20f
            val columns = AlbumZoom.columnsForProgress(p)
            assertTrue("进度 $p：列数 $columns 不应小于上一档 $previous", columns >= previous)
            assertTrue("进度 $p：列数 $columns 应在 4..16 之间", columns in 4..16)
            previous = columns
        }
        assertEquals(16, previous)
    }

    @Test
    fun `columns clamp out of range progress and tolerate NaN`() {
        assertEquals(4, AlbumZoom.columnsForProgress(-0.01f))
        assertEquals(4, AlbumZoom.columnsForProgress(-1f))
        assertEquals(4, AlbumZoom.columnsForProgress(Float.NEGATIVE_INFINITY))
        assertEquals(16, AlbumZoom.columnsForProgress(3.01f))
        assertEquals(16, AlbumZoom.columnsForProgress(99f))
        assertEquals(16, AlbumZoom.columnsForProgress(Float.POSITIVE_INFINITY))
        assertEquals(4, AlbumZoom.columnsForProgress(Float.NaN))
    }

    @Test
    fun `gap interpolates through two two one and three quarters`() {
        assertEquals(2f, AlbumZoom.gapDpForProgress(0f), 1e-6f)
        assertEquals(2f, AlbumZoom.gapDpForProgress(0.5f), 1e-6f)
        assertEquals(2f, AlbumZoom.gapDpForProgress(1f), 1e-6f)
        assertEquals(1.5f, AlbumZoom.gapDpForProgress(1.5f), 1e-6f)
        assertEquals(1.25f, AlbumZoom.gapDpForProgress(1.75f), 1e-6f)
        assertEquals(1f, AlbumZoom.gapDpForProgress(2f), 1e-6f)
        assertEquals(0.875f, AlbumZoom.gapDpForProgress(2.5f), 1e-6f)
        assertEquals(0.8125f, AlbumZoom.gapDpForProgress(2.75f), 1e-6f)
        assertEquals(0.75f, AlbumZoom.gapDpForProgress(3f), 1e-6f)
    }

    @Test
    fun `gap clamps out of range progress and tolerates NaN`() {
        assertEquals(2f, AlbumZoom.gapDpForProgress(-1f), 1e-6f)
        assertEquals(2f, AlbumZoom.gapDpForProgress(Float.NEGATIVE_INFINITY), 1e-6f)
        assertEquals(0.75f, AlbumZoom.gapDpForProgress(4f), 1e-6f)
        assertEquals(0.75f, AlbumZoom.gapDpForProgress(Float.POSITIVE_INFINITY), 1e-6f)
        assertEquals(2f, AlbumZoom.gapDpForProgress(Float.NaN), 1e-6f)
    }

    @Test
    fun `grouping switches at one point five and two point five`() {
        assertEquals(AlbumGrouping.DAY, AlbumZoom.groupingForProgress(0f))
        assertEquals(AlbumGrouping.DAY, AlbumZoom.groupingForProgress(1f))
        assertEquals(AlbumGrouping.DAY, AlbumZoom.groupingForProgress(1.4999f))
        assertEquals(AlbumGrouping.MONTH, AlbumZoom.groupingForProgress(1.5f))
        assertEquals(AlbumGrouping.MONTH, AlbumZoom.groupingForProgress(2f))
        assertEquals(AlbumGrouping.MONTH, AlbumZoom.groupingForProgress(2.4999f))
        assertEquals(AlbumGrouping.YEAR, AlbumZoom.groupingForProgress(2.5f))
        assertEquals(AlbumGrouping.YEAR, AlbumZoom.groupingForProgress(3f))
    }

    @Test
    fun `grouping clamps out of range progress and treats NaN as the smallest level`() {
        assertEquals(AlbumGrouping.DAY, AlbumZoom.groupingForProgress(-1f))
        assertEquals(AlbumGrouping.DAY, AlbumZoom.groupingForProgress(Float.NEGATIVE_INFINITY))
        assertEquals(AlbumGrouping.YEAR, AlbumZoom.groupingForProgress(4f))
        assertEquals(AlbumGrouping.YEAR, AlbumZoom.groupingForProgress(Float.POSITIVE_INFINITY))
        assertEquals(AlbumGrouping.DAY, AlbumZoom.groupingForProgress(Float.NaN))
    }

    @Test
    fun `snap progress picks the nearest level`() {
        assertEquals(0f, AlbumZoom.snapProgress(0f), 0f)
        assertEquals(0f, AlbumZoom.snapProgress(0.24f), 0f)
        assertEquals(0f, AlbumZoom.snapProgress(0.49f), 0f)
        assertEquals(1f, AlbumZoom.snapProgress(0.51f), 0f)
        assertEquals(1f, AlbumZoom.snapProgress(1f), 0f)
        assertEquals(1f, AlbumZoom.snapProgress(1.49f), 0f)
        assertEquals(2f, AlbumZoom.snapProgress(1.51f), 0f)
        assertEquals(2f, AlbumZoom.snapProgress(2f), 0f)
        assertEquals(2f, AlbumZoom.snapProgress(2.49f), 0f)
        assertEquals(3f, AlbumZoom.snapProgress(2.51f), 0f)
        assertEquals(3f, AlbumZoom.snapProgress(3f), 0f)
        assertEquals(1f, AlbumZoom.snapProgress(0.74f), 0f)
        assertEquals(2f, AlbumZoom.snapProgress(1.74f), 0f)
    }

    @Test
    fun `snap progress rounds exact halves upward`() {
        assertEquals(1f, AlbumZoom.snapProgress(0.5f), 0f)
        assertEquals(2f, AlbumZoom.snapProgress(1.5f), 0f)
        assertEquals(3f, AlbumZoom.snapProgress(2.5f), 0f)
    }

    @Test
    fun `snap progress clamps out of range progress and tolerates NaN`() {
        assertEquals(0f, AlbumZoom.snapProgress(-0.5f), 0f)
        assertEquals(0f, AlbumZoom.snapProgress(-100f), 0f)
        assertEquals(0f, AlbumZoom.snapProgress(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(3f, AlbumZoom.snapProgress(3.5f), 0f)
        assertEquals(3f, AlbumZoom.snapProgress(100f), 0f)
        assertEquals(3f, AlbumZoom.snapProgress(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, AlbumZoom.snapProgress(Float.NaN), 0f)
    }

    @Test
    fun `snap level maps progress to the nearest zoom level`() {
        assertEquals(AlbumZoomLevel.DAY_4, AlbumZoom.snapLevel(0f))
        assertEquals(AlbumZoomLevel.DAY_4, AlbumZoom.snapLevel(0.49f))
        assertEquals(AlbumZoomLevel.DAY_5, AlbumZoom.snapLevel(0.5f))
        assertEquals(AlbumZoomLevel.DAY_5, AlbumZoom.snapLevel(1.49f))
        assertEquals(AlbumZoomLevel.MONTH_8, AlbumZoom.snapLevel(1.5f))
        assertEquals(AlbumZoomLevel.MONTH_8, AlbumZoom.snapLevel(2.49f))
        assertEquals(AlbumZoomLevel.YEAR_16, AlbumZoom.snapLevel(2.5f))
        assertEquals(AlbumZoomLevel.YEAR_16, AlbumZoom.snapLevel(3f))
    }

    @Test
    fun `snap level clamps out of range progress and falls back to the default for NaN`() {
        assertEquals(AlbumZoomLevel.DAY_4, AlbumZoom.snapLevel(-1f))
        assertEquals(AlbumZoomLevel.DAY_4, AlbumZoom.snapLevel(Float.NEGATIVE_INFINITY))
        assertEquals(AlbumZoomLevel.YEAR_16, AlbumZoom.snapLevel(4f))
        assertEquals(AlbumZoomLevel.YEAR_16, AlbumZoom.snapLevel(Float.POSITIVE_INFINITY))
        assertEquals(AlbumZoomLevel.DEFAULT, AlbumZoom.snapLevel(Float.NaN))

        val samples = listOf(-1f, 0f, 0.49f, 0.5f, 1.49f, 1.5f, 2.49f, 2.5f, 3f, 4f)
        samples.forEach { p ->
            assertEquals(AlbumZoomLevel.fromIndex(AlbumZoom.snapProgress(p).toInt()), AlbumZoom.snapLevel(p))
        }
    }

    @Test
    fun `snapped level grouping always agrees with grouping at the same progress`() {
        val samples = listOf(
            Float.NEGATIVE_INFINITY, -1f, 0f, 0.25f, 0.49f, 0.5f, 0.75f, 1f, 1.49f,
            1.5f, 1.75f, 2f, 2.49f, 2.5f, 2.75f, 3f, 4f, Float.POSITIVE_INFINITY, Float.NaN,
        )
        samples.forEach { p ->
            assertEquals(
                "进度 $p 的分组",
                AlbumZoom.groupingForProgress(p),
                AlbumZoom.snapLevel(p).grouping,
            )
        }
    }

    // ---------------------------------------------------------------------
    // 相册时间线：日 / 月 / 年分组、key、标题
    // ---------------------------------------------------------------------

    @Test
    fun `empty input returns no sections for every grouping`() {
        val time = localTime()
        AlbumGrouping.entries.forEach { grouping ->
            assertTrue(
                "$grouping 的空列表应返回空时间线",
                AlbumTimeline.sections(emptyList(), grouping, time).isEmpty(),
            )
        }
        AlbumGrouping.entries.forEach { grouping ->
            assertTrue(
                "$grouping 的空列表（显式 today）应返回空时间线",
                AlbumTimeline.sections(
                    photos = emptyList(),
                    grouping = grouping,
                    time = time,
                    today = LocalDate.of(2026, 1, 1),
                ).isEmpty(),
            )
        }
    }

    @Test
    fun `day sections group by local day descending with today yesterday and year labels`() {
        val time = localTime() // 固定时钟：上海 2026-12-18 12:00
        val photos = listOf(
            photo("a", 0, at(shanghai, 2026, 12, 18, 9, 0)),
            photo("b", 1, at(shanghai, 2026, 12, 17, 23, 30)),
            photo("c", 2, at(shanghai, 2026, 12, 15, 8, 0)),
            photo("d", 3, at(shanghai, 2025, 12, 31, 20, 0)),
            photo("e", 4, at(shanghai, 2026, 12, 15, 7, 0)),
            photo("f", 5, at(shanghai, 2026, 12, 18, 10, 0)),
        )

        val sections = AlbumTimeline.sections(photos, AlbumGrouping.DAY, time)

        assertEquals(
            listOf("day-2026-12-18", "day-2026-12-17", "day-2026-12-15", "day-2025-12-31"),
            sections.map { it.key },
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 18),
                LocalDate.of(2026, 12, 17),
                LocalDate.of(2026, 12, 15),
                LocalDate.of(2025, 12, 31),
            ),
            sections.map { it.groupStart },
        )
        assertEquals(
            listOf("今天", "昨天", "12月15日 星期二", "2025年12月31日 星期三"),
            sections.map { it.title },
        )
        assertTrue(sections.all { it.grouping == AlbumGrouping.DAY })
        assertEquals("分组 key 唯一", sections.size, sections.map { it.key }.toSet().size)

        assertEquals(listOf("f", "a"), sections[0].photos.map { it.id })
        assertEquals(listOf("b"), sections[1].photos.map { it.id })
        assertEquals(listOf("c", "e"), sections[2].photos.map { it.id })
        assertEquals(listOf("d"), sections[3].photos.map { it.id })
        // 下标是原始输入下标，不随排序 / 分组改变。
        assertEquals(listOf(5, 0), sections[0].photos.map { it.index })
        assertEquals(listOf(1), sections[1].photos.map { it.index })
        assertEquals(listOf(2, 4), sections[2].photos.map { it.index })
        assertEquals(listOf(3), sections[3].photos.map { it.index })
        // 分组内时间戳倒序；跨分组的组间顺序按 groupStart 倒序。
        sections.forEach { section ->
            assertEquals(
                section.photos.map { it.timestamp }.sortedDescending(),
                section.photos.map { it.timestamp },
            )
        }
        assertEquals(
            sections.map { it.groupStart }.sortedDescending(),
            sections.map { it.groupStart },
        )
    }

    @Test
    fun `month sections use first day of local month descending and year month titles`() {
        val time = localTime()
        val photos = listOf(
            photo("a", 0, at(shanghai, 2026, 12, 18, 9, 0)),
            photo("b", 1, at(shanghai, 2026, 12, 1, 8, 0)),
            photo("c", 2, at(shanghai, 2026, 11, 30, 23, 59)),
            photo("d", 3, at(shanghai, 2025, 12, 15, 12, 0)),
            photo("e", 4, at(shanghai, 2026, 1, 1, 0, 0)),
            photo("f", 5, at(shanghai, 2026, 12, 15, 12, 0)),
        )

        val sections = AlbumTimeline.sections(photos, AlbumGrouping.MONTH, time)

        assertEquals(
            listOf("month-2026-12", "month-2026-11", "month-2026-01", "month-2025-12"),
            sections.map { it.key },
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2025, 12, 1),
            ),
            sections.map { it.groupStart },
        )
        assertEquals(
            listOf("2026年12月", "2026年11月", "2026年1月", "2025年12月"),
            sections.map { it.title },
        )
        assertTrue(sections.all { it.grouping == AlbumGrouping.MONTH })
        assertEquals("分组 key 唯一", sections.size, sections.map { it.key }.toSet().size)

        assertEquals(listOf("a", "f", "b"), sections[0].photos.map { it.id })
        assertEquals(listOf("c"), sections[1].photos.map { it.id })
        assertEquals(listOf("e"), sections[2].photos.map { it.id })
        assertEquals(listOf("d"), sections[3].photos.map { it.id })
        assertEquals(listOf(0, 5, 1), sections[0].photos.map { it.index })
    }

    @Test
    fun `year sections use january first descending and year titles`() {
        val time = localTime()
        val photos = listOf(
            photo("a", 0, at(shanghai, 2026, 12, 18, 9, 0)),
            photo("b", 1, at(shanghai, 2026, 1, 1, 0, 0)),
            photo("c", 2, at(shanghai, 2025, 12, 31, 23, 59)),
            photo("d", 3, at(shanghai, 2025, 1, 1, 0, 0)),
            photo("e", 4, at(shanghai, 2024, 6, 15, 12, 0)),
            photo("f", 5, at(shanghai, 2026, 6, 1, 12, 0)),
        )

        val sections = AlbumTimeline.sections(photos, AlbumGrouping.YEAR, time)

        assertEquals(listOf("year-2026", "year-2025", "year-2024"), sections.map { it.key })
        assertEquals(
            listOf(LocalDate.of(2026, 1, 1), LocalDate.of(2025, 1, 1), LocalDate.of(2024, 1, 1)),
            sections.map { it.groupStart },
        )
        assertEquals(listOf("2026年", "2025年", "2024年"), sections.map { it.title })
        assertTrue(sections.all { it.grouping == AlbumGrouping.YEAR })
        assertEquals("分组 key 唯一", sections.size, sections.map { it.key }.toSet().size)

        assertEquals(listOf("a", "f", "b"), sections[0].photos.map { it.id })
        assertEquals(listOf("c", "d"), sections[1].photos.map { it.id })
        assertEquals(listOf("e"), sections[2].photos.map { it.id })
        assertEquals(listOf(0, 5, 1), sections[0].photos.map { it.index })
        assertEquals(listOf(2, 3), sections[1].photos.map { it.index })
    }

    // ---------------------------------------------------------------------
    // 排序稳定性与原始下标
    // ---------------------------------------------------------------------

    @Test
    fun `photos sort by timestamp descending and ties keep input order`() {
        val time = localTime()
        val day = at(shanghai, 2026, 12, 18, 0, 0)
        val photos = listOf(
            photo("a", 0, day + 200_000L),
            photo("b", 1, day + 400_000L),
            photo("c", 2, day + 300_000L),
            photo("d", 3, day + 400_000L),
            photo("e", 4, day + 200_000L),
            photo("f", 5, day + 300_000L),
        )
        val expectedIds = listOf("b", "d", "c", "f", "a", "e")
        val expectedIndices = listOf(1, 3, 2, 5, 0, 4)

        AlbumGrouping.entries.forEach { grouping ->
            val sections = AlbumTimeline.sections(photos, grouping, time)
            assertEquals("$grouping：同一天的照片只应有一个分组", 1, sections.size)
            assertEquals(expectedIds, sections.single().photos.map { it.id })
            assertEquals("返回的 AlbumTimelinePhoto 原样保留原始下标", expectedIndices, sections.single().photos.map { it.index })
            assertEquals(
                "返回的照片与输入对象相等（id / index / timestamp 未改写）",
                listOf(photos[1], photos[3], photos[2], photos[5], photos[0], photos[4]),
                sections.single().photos,
            )
        }
        assertEquals("不修改调用方的输入列表", listOf("a", "b", "c", "d", "e", "f"), photos.map { it.id })
    }

    @Test
    fun `sections keep timestamp order inside each group even when input is unsorted`() {
        val time = localTime()
        val photos = listOf(
            photo("olderDec18", 0, at(shanghai, 2026, 12, 18, 8, 0)),
            photo("newerDec15", 1, at(shanghai, 2026, 12, 15, 23, 0)),
            photo("newerDec18", 2, at(shanghai, 2026, 12, 18, 22, 0)),
            photo("olderDec15", 3, at(shanghai, 2026, 12, 15, 1, 0)),
        )

        val sections = AlbumTimeline.sections(photos, AlbumGrouping.DAY, time)

        assertEquals(listOf("day-2026-12-18", "day-2026-12-15"), sections.map { it.key })
        assertEquals(listOf("newerDec18", "olderDec18"), sections[0].photos.map { it.id })
        assertEquals(listOf("newerDec15", "olderDec15"), sections[1].photos.map { it.id })
        assertEquals(listOf(2, 0), sections[0].photos.map { it.index })
        assertEquals(listOf(1, 3), sections[1].photos.map { it.index })
    }

    // ---------------------------------------------------------------------
    // 「今天」来源与 DAY 标题规则
    // ---------------------------------------------------------------------

    @Test
    fun `today defaults to the injected clock and yesterday wins across the year boundary`() {
        // 上海 2026-01-01 00:30；同一时刻 UTC 还是 2025-12-31 16:30。
        val newYear = at(shanghai, 2026, 1, 1, 0, 30)
        val time = localTime(shanghai, now = newYear)
        val photos = listOf(
            photo("newYear", 0, at(shanghai, 2026, 1, 1, 0, 10)),
            photo("lastNight", 1, at(shanghai, 2025, 12, 31, 23, 50)),
            photo("twoDaysAgo", 2, at(shanghai, 2025, 12, 30, 12, 0)),
        )

        val sections = AlbumTimeline.sections(photos, AlbumGrouping.DAY, time)

        assertEquals(
            listOf("day-2026-01-01", "day-2025-12-31", "day-2025-12-30"),
            sections.map { it.key },
        )
        assertEquals(
            listOf("今天", "昨天", "2025年12月30日 星期二"),
            sections.map { it.title },
        )
    }

    @Test
    fun `explicit today overrides the clock for day titles`() {
        val time = localTime() // 注入时钟的「今天」是 2026-12-18
        val photos = listOf(
            photo("on17th", 0, at(shanghai, 2026, 12, 17, 9, 0)),
            photo("on16th", 1, at(shanghai, 2026, 12, 16, 9, 0)),
            photo("on18th", 2, at(shanghai, 2026, 12, 18, 9, 0)),
        )

        val sections = AlbumTimeline.sections(
            photos = photos,
            grouping = AlbumGrouping.DAY,
            time = time,
            today = LocalDate.of(2026, 12, 17),
        )

        assertEquals(
            listOf("day-2026-12-18", "day-2026-12-17", "day-2026-12-16"),
            sections.map { it.key },
        )
        assertEquals(
            listOf("12月18日 星期五", "今天", "昨天"),
            sections.map { it.title },
        )
    }

    @Test
    fun `title for day uses today and yesterday only for those two dates`() {
        val today = LocalDate.of(2026, 12, 18)

        assertEquals("今天", AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2026, 12, 18), today))
        assertEquals("昨天", AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2026, 12, 17), today))
        assertEquals("12月16日 星期三", AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2026, 12, 16), today))
        assertEquals("12月15日 星期二", AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2026, 12, 15), today))
        assertEquals("12月19日 星期六", AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2026, 12, 19), today))
        assertEquals("1月1日 星期四", AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2026, 1, 1), today))
    }

    @Test
    fun `title for day uses full date and weekday for another year`() {
        val today = LocalDate.of(2026, 12, 18)

        assertEquals("2025年12月31日 星期三", AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2025, 12, 31), today))
        assertEquals("2025年6月18日 星期三", AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2025, 6, 18), today))
        assertEquals("2024年2月29日 星期四", AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2024, 2, 29), today))
    }

    @Test
    fun `yesterday stays yesterday on new years day while earlier dates use the other year format`() {
        val today = LocalDate.of(2026, 1, 1)

        assertEquals("今天", AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2026, 1, 1), today))
        assertEquals("昨天", AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2025, 12, 31), today))
        assertEquals("2025年12月30日 星期二", AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2025, 12, 30), today))
    }

    @Test
    fun `same year leap day is yesterday on march first and short format after that`() {
        val leapDay = LocalDate.of(2028, 2, 29)

        assertEquals("昨天", AlbumTimeline.titleFor(AlbumGrouping.DAY, leapDay, LocalDate.of(2028, 3, 1)))
        assertEquals("2月29日 星期二", AlbumTimeline.titleFor(AlbumGrouping.DAY, leapDay, LocalDate.of(2028, 3, 2)))
    }

    @Test
    fun `title for month and year formats chinese calendar labels`() {
        val today = LocalDate.of(2026, 12, 18)

        assertEquals("2026年12月", AlbumTimeline.titleFor(AlbumGrouping.MONTH, LocalDate.of(2026, 12, 1), today))
        assertEquals("2026年1月", AlbumTimeline.titleFor(AlbumGrouping.MONTH, LocalDate.of(2026, 1, 1), today))
        assertEquals("2025年12月", AlbumTimeline.titleFor(AlbumGrouping.MONTH, LocalDate.of(2025, 12, 1), today))
        assertEquals("2026年", AlbumTimeline.titleFor(AlbumGrouping.YEAR, LocalDate.of(2026, 1, 1), today))
        assertEquals("2025年", AlbumTimeline.titleFor(AlbumGrouping.YEAR, LocalDate.of(2025, 1, 1), today))
    }

    @Test
    fun `month and year titles use the full calendar label even for the current period`() {
        val time = localTime()
        val photos = listOf(photo("today", 0, at(shanghai, 2026, 12, 18, 9, 0)))

        val month = AlbumTimeline.sections(photos, AlbumGrouping.MONTH, time, today = LocalDate.of(2026, 12, 18))
        assertEquals(
            listOf(
                AlbumSection(
                    key = "month-2026-12",
                    grouping = AlbumGrouping.MONTH,
                    groupStart = LocalDate.of(2026, 12, 1),
                    title = "2026年12月",
                    photos = listOf(photos[0]),
                ),
            ),
            month,
        )

        val year = AlbumTimeline.sections(photos, AlbumGrouping.YEAR, time, today = LocalDate.of(2026, 12, 18))
        assertEquals(
            listOf(
                AlbumSection(
                    key = "year-2026",
                    grouping = AlbumGrouping.YEAR,
                    groupStart = LocalDate.of(2026, 1, 1),
                    title = "2026年",
                    photos = listOf(photos[0]),
                ),
            ),
            year,
        )
    }

    @Test
    fun `titles are bare date labels without album location or partner suffixes`() {
        val today = LocalDate.of(2026, 12, 18)
        val titles = listOf(
            AlbumTimeline.titleFor(AlbumGrouping.DAY, today, today),
            AlbumTimeline.titleFor(AlbumGrouping.DAY, today.minusDays(1), today),
            AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2026, 12, 15), today),
            AlbumTimeline.titleFor(AlbumGrouping.DAY, LocalDate.of(2025, 12, 31), today),
            AlbumTimeline.titleFor(AlbumGrouping.MONTH, LocalDate.of(2026, 12, 1), today),
            AlbumTimeline.titleFor(AlbumGrouping.YEAR, LocalDate.of(2026, 1, 1), today),
        )

        assertEquals(
            listOf("今天", "昨天", "12月15日 星期二", "2025年12月31日 星期三", "2026年12月", "2026年"),
            titles,
        )
        assertTrue(
            "标题只含日期文案，不带相册 / 地点 / 伴侣后缀",
            titles.none { title ->
                listOf("相册", "地点", "伴侣", " · ", "•").any { suffix -> title.contains(suffix) }
            },
        )
    }

    // ---------------------------------------------------------------------
    // 时区：按 LocalTime 的本地日 / 月 / 年，不按 UTC 零点
    // ---------------------------------------------------------------------

    @Test
    fun `day grouping follows the local zone not UTC`() {
        // 上海 2026-01-01 00:30 = UTC 2025-12-31 16:30。
        val shanghaiNewYear = photo("newYear", 0, at(shanghai, 2026, 1, 1, 0, 30))
        val today = LocalDate.of(2026, 1, 1)

        val inShanghai = AlbumTimeline.sections(
            listOf(shanghaiNewYear),
            AlbumGrouping.DAY,
            localTime(shanghai),
            today,
        )
        assertEquals(listOf("day-2026-01-01"), inShanghai.map { it.key })
        assertEquals(listOf(LocalDate.of(2026, 1, 1)), inShanghai.map { it.groupStart })
        assertEquals(listOf("今天"), inShanghai.map { it.title })

        val inUtc = AlbumTimeline.sections(
            listOf(shanghaiNewYear),
            AlbumGrouping.DAY,
            localTime(ZoneOffset.UTC),
            today,
        )
        assertEquals(listOf("day-2025-12-31"), inUtc.map { it.key })
        assertEquals(listOf(LocalDate.of(2025, 12, 31)), inUtc.map { it.groupStart })
        assertEquals("UTC 视角下是 2025 年的最后一天，仍是「昨天」", listOf("昨天"), inUtc.map { it.title })

        val inUtcTwoDaysLater = AlbumTimeline.sections(
            listOf(shanghaiNewYear),
            AlbumGrouping.DAY,
            localTime(ZoneOffset.UTC),
            today = LocalDate.of(2026, 1, 2),
        )
        assertEquals(listOf("2025年12月31日 星期三"), inUtcTwoDaysLater.map { it.title })

        // 纽约 2026-10-22 23:40 = UTC 2026-10-23 03:40：本地仍是 22 日，UTC 已是 23 日。
        val newYorkLate = photo("late", 0, at(newYork, 2026, 10, 22, 23, 40))
        val inNewYork = AlbumTimeline.sections(
            listOf(newYorkLate),
            AlbumGrouping.DAY,
            localTime(newYork),
            today = LocalDate.of(2026, 10, 22),
        )
        assertEquals(listOf("day-2026-10-22"), inNewYork.map { it.key })
        assertEquals(listOf("今天"), inNewYork.map { it.title })

        val inUtcForNewYork = AlbumTimeline.sections(
            listOf(newYorkLate),
            AlbumGrouping.DAY,
            localTime(ZoneOffset.UTC),
            today = LocalDate.of(2026, 10, 22),
        )
        assertEquals(listOf("day-2026-10-23"), inUtcForNewYork.map { it.key })
        assertEquals(listOf("10月23日 星期五"), inUtcForNewYork.map { it.title })
    }

    @Test
    fun `month and year grouping follow the local zone across a new year`() {
        // 上海 2026-01-01 00:30 = UTC 2025-12-31 16:30：本地已是 2026 年 1 月，UTC 还是 2025 年 12 月。
        val newYear = photo("newYear", 0, at(shanghai, 2026, 1, 1, 0, 30))
        val today = LocalDate.of(2026, 1, 1)

        val monthInShanghai = AlbumTimeline.sections(listOf(newYear), AlbumGrouping.MONTH, localTime(shanghai), today)
        assertEquals("month-2026-01", monthInShanghai.single().key)
        assertEquals(LocalDate.of(2026, 1, 1), monthInShanghai.single().groupStart)
        assertEquals("2026年1月", monthInShanghai.single().title)

        val monthInUtc = AlbumTimeline.sections(listOf(newYear), AlbumGrouping.MONTH, localTime(ZoneOffset.UTC), today)
        assertEquals("month-2025-12", monthInUtc.single().key)
        assertEquals(LocalDate.of(2025, 12, 1), monthInUtc.single().groupStart)
        assertEquals("2025年12月", monthInUtc.single().title)

        val yearInShanghai = AlbumTimeline.sections(listOf(newYear), AlbumGrouping.YEAR, localTime(shanghai), today)
        assertEquals("year-2026", yearInShanghai.single().key)
        assertEquals(LocalDate.of(2026, 1, 1), yearInShanghai.single().groupStart)
        assertEquals("2026年", yearInShanghai.single().title)

        val yearInUtc = AlbumTimeline.sections(listOf(newYear), AlbumGrouping.YEAR, localTime(ZoneOffset.UTC), today)
        assertEquals("year-2025", yearInUtc.single().key)
        assertEquals(LocalDate.of(2025, 1, 1), yearInUtc.single().groupStart)
        assertEquals("2025年", yearInUtc.single().title)
    }

    @Test
    fun `day grouping stays on local days across a DST change`() {
        // 纽约 2026-03-08 春季拨快（当天只有 23 小时）：本地 00:30 与 23:30 同属 3 月 8 日；
        // 同一时刻按 UTC 看已经是 3 月 9 日 03:30。
        val early = photo("early", 0, at(newYork, 2026, 3, 8, 0, 30))
        val late = photo("late", 1, at(newYork, 2026, 3, 8, 23, 30))
        val today = LocalDate.of(2026, 3, 10)

        val localSections = AlbumTimeline.sections(listOf(early, late), AlbumGrouping.DAY, localTime(newYork), today)
        assertEquals(listOf("day-2026-03-08"), localSections.map { it.key })
        assertEquals(listOf("late", "early"), localSections.single().photos.map { it.id })
        assertEquals("3月8日 星期日", localSections.single().title)

        val utcSections = AlbumTimeline.sections(
            listOf(early, late),
            AlbumGrouping.DAY,
            localTime(ZoneOffset.UTC),
            today,
        )
        assertEquals(listOf("day-2026-03-09", "day-2026-03-08"), utcSections.map { it.key })
        assertEquals(listOf("late"), utcSections[0].photos.map { it.id })
        assertEquals(listOf("early"), utcSections[1].photos.map { it.id })
        assertEquals("昨天", utcSections[0].title)
        assertEquals("3月8日 星期日", utcSections[1].title)
    }
}
