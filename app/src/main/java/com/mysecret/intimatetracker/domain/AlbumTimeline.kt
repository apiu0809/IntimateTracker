package com.mysecret.intimatetracker.domain

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** 相册网格的分组粒度：日 / 月 / 年，随双指缩放档位切换。 */
enum class AlbumGrouping {
    DAY,
    MONTH,
    YEAR,
}

/**
 * 相册网格的四档缩放级别。
 *
 * - [columns]：网格列数；
 * - [grouping]：该档使用的分组粒度（四档依次为日 / 日 / 月 / 年）；
 * - [gapDp]：网格间距（dp）；
 * - 枚举下标即连续进度：`DAY_4 = 0`、`DAY_5 = 1`、`MONTH_8 = 2`、`YEAR_16 = 3`（见 [AlbumZoom.progressOf]）。
 */
enum class AlbumZoomLevel(
    val columns: Int,
    val grouping: AlbumGrouping,
    val gapDp: Float,
) {
    DAY_4(4, AlbumGrouping.DAY, 2f),
    DAY_5(5, AlbumGrouping.DAY, 2f),
    MONTH_8(8, AlbumGrouping.MONTH, 1f),
    YEAR_16(16, AlbumGrouping.YEAR, 0.75f),
    ;

    companion object {
        /** 默认档位：4 列、按日分组。 */
        val DEFAULT: AlbumZoomLevel = DAY_4

        /**
         * 档位下标 → 档位；越界按最近一档夹取（负数 → [DAY_4]，超过末档 → [YEAR_16]）。
         * 手势 / 持久化的进度换算可能带浮点误差或来自更高版本，这里保证不崩溃。
         */
        fun fromIndex(index: Int): AlbumZoomLevel =
            entries[index.coerceIn(0, entries.lastIndex)]
    }
}

/**
 * 相册双指缩放进度（0..[MAX_PROGRESS]）与四档缩放级别之间的纯映射。
 *
 * 连续进度在四档之间分段线性插值：列数 4 → 5 → 8 → 16，间距 2 → 2 → 1 → 0.75 dp；
 * 松手后由 [snapProgress] / [snapLevel] 吸附到最近的档位。
 * 所有进度入参先夹到 0..[MAX_PROGRESS]，非有限值按最近的端点处理（NaN 视为最小档 0）。
 */
object AlbumZoom {
    /** 最大进度，对应最高档 [AlbumZoomLevel.YEAR_16]（16 列、按年分组）。 */
    const val MAX_PROGRESS = 3f

    /** 分组切换阈值：`p < 1.5` 按日，`p < 2.5` 按月，其余按年。 */
    private const val DAY_TO_MONTH = 1.5f
    private const val MONTH_TO_YEAR = 2.5f

    /** 档位 → 进度：`DAY_4 = 0`、`DAY_5 = 1`、`MONTH_8 = 2`、`YEAR_16 = 3`。 */
    fun progressOf(level: AlbumZoomLevel): Float = level.ordinal.toFloat()

    /**
     * 进度 → 列数（[AlbumZoomLevel.columns]）：0..1 线性 4→5，1..2 线性 5→8，2..3 线性 8→16，
     * 结果四舍五入为整数（`roundToInt`，正好 .5 时向上取整）。
     */
    fun columnsForProgress(p: Float): Int {
        val clamped = clampProgress(p)
        val columns = when {
            clamped <= 1f -> lerp(4f, 5f, clamped)
            clamped <= 2f -> lerp(5f, 8f, clamped - 1f)
            else -> lerp(8f, 16f, clamped - 2f)
        }
        return columns.roundToInt()
    }

    /**
     * 进度 → 网格间距 dp：控制点为 `(0, 2)`、`(1, 2)`、`(2, 1)`、`(3, 0.75)`，
     * 相邻控制点之间线性插值（0..1 恒为 2，1..2 由 2 降到 1，2..3 由 1 降到 0.75）。
     */
    fun gapDpForProgress(p: Float): Float {
        val clamped = clampProgress(p)
        return when {
            clamped <= 1f -> 2f
            clamped <= 2f -> lerp(2f, 1f, clamped - 1f)
            else -> lerp(1f, 0.75f, clamped - 2f)
        }
    }

    /**
     * 进度 → 分组粒度：`p < 1.5` 按日，`p < 2.5` 按月，其余按年。
     * 阈值与 [snapLevel] 的档位一致：`snapLevel(p).grouping` 始终等于本函数结果。
     */
    fun groupingForProgress(p: Float): AlbumGrouping {
        val progress = if (p.isNaN()) 0f else p
        return when {
            progress < DAY_TO_MONTH -> AlbumGrouping.DAY
            progress < MONTH_TO_YEAR -> AlbumGrouping.MONTH
            else -> AlbumGrouping.YEAR
        }
    }

    /**
     * 把任意进度吸附到最近的档位（0 / 1 / 2 / 3）。
     * 正好在两个档位正中间（.5）时向更高档位取整；越界夹到端点，NaN 吸附到 0。
     */
    fun snapProgress(p: Float): Float = clampProgress(p).roundToInt().toFloat()

    /** 把任意进度吸附到最近的档位；等价于 `AlbumZoomLevel.fromIndex(snapProgress(p).toInt())`。 */
    fun snapLevel(p: Float): AlbumZoomLevel = AlbumZoomLevel.fromIndex(snapProgress(p).toInt())

    /** 进度夹到 0..[MAX_PROGRESS]；NaN 视为 0，正负无穷夹到对应端点。 */
    private fun clampProgress(p: Float): Float = when {
        p.isNaN() -> 0f
        p < 0f -> 0f
        p > MAX_PROGRESS -> MAX_PROGRESS
        else -> p
    }

    private fun lerp(from: Float, to: Float, t: Float): Float = from + (to - from) * t
}

/**
 * 相册时间线上的一张照片。
 *
 * [index] 是它在**原始输入列表**中的下标（不是排序后的位置）：查看器按这个下标打开照片，
 * 时间线排序 / 分组不会改写它，[id] 与 [timestamp] 也原样保留。
 */
data class AlbumTimelinePhoto(
    val id: String,
    val index: Int,
    val timestamp: Long,
)

/**
 * 相册时间线的一个分组（日 / 月 / 年）。
 *
 * - [key]：稳定且唯一的分组键，可直接作为 Lazy 列表的 key（`day-YYYY-MM-DD` / `month-YYYY-MM` / `year-YYYY`）；
 * - [groupStart]：分组起点（当日 / 当月 1 日 / 当年 1 月 1 日）；
 * - [title]：纯日期标题（今天 / 昨天 / 年月日星期 / 年月 / 年），不带相册 / 地点 / 伴侣等后缀；
 * - [photos]：按时间倒序，同一时间戳保持输入顺序。
 */
data class AlbumSection(
    val key: String,
    val grouping: AlbumGrouping,
    val groupStart: LocalDate,
    val title: String,
    val photos: List<AlbumTimelinePhoto>,
)

/**
 * 相册时间线的纯模型：排序、按本地日期 / 月 / 年分组、稳定 key 与简体中文标题。
 *
 * 时区与「今天」都走 [LocalTime]（不直接读系统时钟）：分组按本地日期 / 本地月份 / 本地年份，
 * 不按 UTC 零点；[sections] 的 `today` 缺省取 `time.today()`，也可显式传入以便固定演示日期或测试。
 */
object AlbumTimeline {
    private const val TODAY_LABEL = "今天"
    private const val YESTERDAY_LABEL = "昨天"

    private val dayThisYearTitle: DateTimeFormatter =
        DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.SIMPLIFIED_CHINESE)
    private val dayOtherYearTitle: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy年M月d日 EEEE", Locale.SIMPLIFIED_CHINESE)
    private val monthTitle: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy年M月", Locale.SIMPLIFIED_CHINESE)
    private val yearTitle: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy年", Locale.SIMPLIFIED_CHINESE)

    /**
     * 生成相册时间线。
     *
     * - 照片按 [AlbumTimelinePhoto.timestamp] 倒序；排序稳定，时间戳相同时保持输入顺序；
     * - [AlbumGrouping.DAY] 按 [LocalTime.localDate] 分组，[AlbumGrouping.MONTH] 按
     *   [LocalTime.localMonth] 分组，[AlbumGrouping.YEAR] 按本地年份分组；
     * - 分组按 [AlbumSection.groupStart] 倒序；分组内照片保持上面的倒序，下标原样保留；
     * - 空输入返回空列表。
     */
    fun sections(
        photos: List<AlbumTimelinePhoto>,
        grouping: AlbumGrouping,
        time: LocalTime,
        today: LocalDate = time.today(),
    ): List<AlbumSection> {
        if (photos.isEmpty()) return emptyList()
        // sortedByDescending 是稳定排序：同一时间戳的并列项保留传入顺序。
        val ordered = photos.sortedByDescending { it.timestamp }
        val grouped = LinkedHashMap<LocalDate, MutableList<AlbumTimelinePhoto>>()
        ordered.forEach { photo ->
            grouped.getOrPut(groupStartOf(photo.timestamp, grouping, time)) { mutableListOf() }.add(photo)
        }
        return grouped.entries
            .sortedByDescending { it.key }
            .map { (start, groupPhotos) ->
                AlbumSection(
                    key = keyFor(grouping, start),
                    grouping = grouping,
                    groupStart = start,
                    title = titleFor(grouping, start, today),
                    photos = groupPhotos.toList(),
                )
            }
    }

    /**
     * 分组标题（简体中文，纯日期文案，不带相册 / 地点 / 伴侣等后缀）。
     *
     * - [AlbumGrouping.DAY]：`groupStart` 是今天 → `今天`；是昨天（`today - 1`）→ `昨天`；
     *   与 `today` 同年 → `M月d日 EEEE`（如 `10月22日 星期四`）；
     *   其他年份 → `yyyy年M月d日 EEEE`（如 `2025年12月31日 星期三`）；
     * - [AlbumGrouping.MONTH]：`yyyy年M月`（如 `2026年10月`）；
     * - [AlbumGrouping.YEAR]：`yyyy年`（如 `2026年`）。
     *
     * 星期用 [Locale.SIMPLIFIED_CHINESE] 的 `EEEE`（`星期日`…`星期六`）。
     * 昨天优先于跨年格式：`today = 2026-01-01` 时 `2025-12-31` 仍是 `昨天`。
     */
    fun titleFor(
        grouping: AlbumGrouping,
        groupStart: LocalDate,
        today: LocalDate,
    ): String = when (grouping) {
        AlbumGrouping.DAY -> dayTitle(groupStart, today)
        AlbumGrouping.MONTH -> groupStart.format(monthTitle)
        AlbumGrouping.YEAR -> groupStart.format(yearTitle)
    }

    private fun dayTitle(date: LocalDate, today: LocalDate): String = when {
        date == today -> TODAY_LABEL
        date == today.minusDays(1) -> YESTERDAY_LABEL
        date.year == today.year -> date.format(dayThisYearTitle)
        else -> date.format(dayOtherYearTitle)
    }

    /** 分组起点：当日 / 当月 1 日 / 当年 1 月 1 日（一律按 [time] 的本地时区取日 / 月 / 年）。 */
    private fun groupStartOf(timestamp: Long, grouping: AlbumGrouping, time: LocalTime): LocalDate =
        when (grouping) {
            AlbumGrouping.DAY -> time.localDate(timestamp)
            AlbumGrouping.MONTH -> time.localMonth(timestamp).atDay(1)
            AlbumGrouping.YEAR -> {
                val localDate = time.localDate(timestamp)
                LocalDate.of(localDate.year, 1, 1)
            }
        }

    /** 稳定分组 key；用 [Locale.ROOT] 格式化，保证数字始终是 ASCII、不随系统 Locale 变化。 */
    private fun keyFor(grouping: AlbumGrouping, start: LocalDate): String = when (grouping) {
        AlbumGrouping.DAY -> "day-%04d-%02d-%02d".format(Locale.ROOT, start.year, start.monthValue, start.dayOfMonth)
        AlbumGrouping.MONTH -> "month-%04d-%02d".format(Locale.ROOT, start.year, start.monthValue)
        AlbumGrouping.YEAR -> "year-%04d".format(Locale.ROOT, start.year)
    }
}
