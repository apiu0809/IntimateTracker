package com.mysecret.intimatetracker.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.snapFlingBehavior
import androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.flow.filter
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mysecret.intimatetracker.R
import com.mysecret.intimatetracker.domain.ChineseDayLabels
import com.mysecret.intimatetracker.domain.DayLabel
import com.mysecret.intimatetracker.domain.LocalTime
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.launch

/**
 * 日期 + 时刻一次选完：
 * - 顶部是「11月 2026」年月标题，点它可手动挑年月；
 * - 月历每格两行：公历日 + 农历日 / 节气 / 节日，左右滑动翻月；
 * - 下半是「设置时间」的时 / 分滚轮。
 *
 * 月历是自绘的 7 列等宽网格：Material3 `DatePicker` 最小宽度 360dp，在 369dp 宽的窄屏上
 * 会把最后一列挤出弹窗，自绘后宽度自适应，也能塞下农历那一行。
 */
@Composable
fun DateTimePickerDialog(
    initialTimestamp: Long,
    onDismissRequest: () -> Unit,
    onConfirm: (date: LocalDate, hour: Int, minute: Int) -> Unit,
) {
    // 本地时间 module：时区、今天、初始日期与时分都从同一个 seam 来，选择器不再直接读系统时钟。
    val time = remember { LocalTime.system() }
    val zone = time.zone
    val initialDate = remember(initialTimestamp, time) { time.localDate(initialTimestamp) }
    var selectedDate by remember { mutableStateOf(initialDate) }
    val initialTime = remember(initialTimestamp, time) { time.timeParts(initialTimestamp) }
    var hour by remember { mutableIntStateOf(initialTime.first) }
    var minute by remember { mutableIntStateOf(initialTime.second) }

    val monthPager = rememberPagerState(
        initialPage = monthIndexOf(YearMonth.from(initialDate)).coerceIn(0, MONTH_COUNT - 1),
        pageCount = { MONTH_COUNT },
    )
    val displayedMonth by remember { derivedStateOf { monthAt(monthPager.settledPage) } }
    var pickingMonth by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val today = remember(time) { time.today() }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.94f).widthIn(max = 440.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Box {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                ) {
                    MonthHeader(
                        month = displayedMonth,
                        selected = selectedDate,
                        zone = zone,
                        onClick = { pickingMonth = true },
                    )
                    WeekdayHeader()
                    HorizontalPager(
                        state = monthPager,
                        modifier = Modifier.fillMaxWidth(),
                    ) { page ->
                        MonthGrid(
                            month = monthAt(page),
                            selected = selectedDate,
                            today = today,
                            zone = zone,
                            onSelect = { selectedDate = it },
                        )
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    TimeSection(
                        hour = hour,
                        minute = minute,
                        onHourChange = { hour = it },
                        onMinuteChange = { minute = it },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = onDismissRequest) {
                            Text(stringResource(R.string.action_cancel))
                        }
                        TextButton(onClick = { onConfirm(selectedDate, hour, minute) }) {
                            Text(stringResource(R.string.action_confirm))
                        }
                    }
                }

                if (pickingMonth) {
                    YearMonthPicker(
                        modifier = Modifier.matchParentSize(),
                        initial = displayedMonth,
                        onDismiss = { pickingMonth = false },
                        onConfirm = { target ->
                            pickingMonth = false
                            scope.launch { monthPager.scrollToPage(monthIndexOf(target).coerceIn(0, MONTH_COUNT - 1)) }
                        },
                    )
                }
            }
        }
    }
}

/** 年月标题：点一下换年月；选中那天在当月时，右侧补一个农历 / 节日小字。 */
@Composable
private fun MonthHeader(
    month: YearMonth,
    selected: LocalDate,
    zone: ZoneId,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${month.monthValue}月",
            style = MaterialTheme.typography.headlineMediumEmphasized,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "${month.year}",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (YearMonth.from(selected) == month) {
            Spacer(Modifier.width(10.dp))
            val label = remember(selected) { ChineseDayLabels.of(selected, zone) }
            Text(
                text = label.text,
                style = MaterialTheme.typography.labelLarge,
                color = if (label.special) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WeekdayHeader() {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp)) {
        listOf("一", "二", "三", "四", "五", "六", "日").forEach { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 一屏一个月，固定 6 行：翻月时高度不变，不会把下面的时间滚轮顶着跳。 */
@Composable
private fun MonthGrid(
    month: YearMonth,
    selected: LocalDate,
    today: LocalDate,
    zone: ZoneId,
    onSelect: (LocalDate) -> Unit,
) {
    val leading = month.atDay(1).dayOfWeek.value - 1 // 周一 = 0
    val dayCount = month.lengthOfMonth()
    Column(Modifier.fillMaxWidth()) {
        repeat(6) { week ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { column ->
                    val day = week * 7 + column - leading + 1
                    Box(
                        modifier = Modifier.weight(1f).height(CELL_HEIGHT),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (day in 1..dayCount) {
                            val date = month.atDay(day)
                            DayCell(
                                date = date,
                                label = remember(date) { ChineseDayLabels.of(date, zone) },
                                isSelected = date == selected,
                                isToday = date == today,
                                onClick = { onSelect(date) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    label: DayLabel,
    isSelected: Boolean,
    isToday: Boolean,
    onClick: () -> Unit,
) {
    val shape = CircleShape
    Column(
        modifier = Modifier.fillMaxSize().clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(shape)
                .background(if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent)
                .then(
                    if (isToday && !isSelected) {
                        Modifier.border(1.dp, MaterialTheme.colorScheme.primary, shape)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = date.dayOfMonth.toString(),
                style = MaterialTheme.typography.titleMediumEmphasized,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
        Text(
            text = label.text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp),
            color = when {
                label.special -> MaterialTheme.colorScheme.primary
                isSelected -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
    }
}

@Composable
private fun TimeSection(
    hour: Int,
    minute: Int,
    onHourChange: (Int) -> Unit,
    onMinuteChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Schedule,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.record_time_set),
            style = MaterialTheme.typography.titleSmallEmphasized,
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WheelColumn(
            values = (0..23).toList(),
            selected = hour,
            onSelect = onHourChange,
            modifier = Modifier.width(76.dp),
            repeatable = true,
        )
        Text(
            text = ":",
            style = MaterialTheme.typography.headlineSmallEmphasized,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        WheelColumn(
            values = (0..59).toList(),
            selected = minute,
            onSelect = onMinuteChange,
            modifier = Modifier.width(76.dp),
            repeatable = true,
        )
    }
}

/** 年月手动选择：盖在当前弹窗上的小卡片，两个滚轮 + 取消 / 确定。 */
@Composable
private fun YearMonthPicker(
    initial: YearMonth,
    onDismiss: () -> Unit,
    onConfirm: (YearMonth) -> Unit,
    modifier: Modifier = Modifier,
) {
    var year by remember { mutableIntStateOf(initial.year) }
    var month by remember { mutableIntStateOf(initial.monthValue) }
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.32f))
            .clickable(interactionSource = interaction, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .padding(20.dp)
                .fillMaxWidth()
                // 卡片本身吃掉点击：点在空白处不该被下面的遮罩当成「取消」。
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 8.dp,
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WheelColumn(
                        values = (FIRST_YEAR..LAST_YEAR).toList(),
                        selected = year,
                        onSelect = { year = it },
                        modifier = Modifier.width(104.dp),
                    )
                    Text(
                        text = "年",
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    WheelColumn(
                        values = (1..12).toList(),
                        selected = month,
                        onSelect = { month = it },
                        modifier = Modifier.width(64.dp),
                    )
                    Text(
                        text = "月",
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                    TextButton(onClick = { onConfirm(YearMonth.of(year, month)) }) {
                        Text(stringResource(R.string.action_confirm))
                    }
                }
            }
        }
    }
}

/**
 * 单列滚轮：`LazyColumn` + 官方 snapping（吸附到视口中心）+ 3D 圆柱投影。
 *
 * - 松手后先用 `exponentialDecay` 继续滑、逐渐减速，再由 `snapFlingBehavior` 吸附到最近一格；
 * - 每一格按「离视口中心多远」做 rotationX / 缩放 / 淡出，距离越远越像滚到圆柱背面；
 * - [repeatable] 打开时用「Int.MAX_VALUE 虚拟长度 + 取模」实现无限循环（时 / 分用，年 / 月不用）。
 */
@Composable
private fun WheelColumn(
    values: List<Int>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    repeatable: Boolean = false,
) {
    // 3D 透视下外侧两格被压扁，一屏三格已经有滚轮的纵深感，弹窗也能矮一截。
    val rows = 5
    val itemHeight = 34.dp
    val itemHeightPx = with(LocalDensity.current) { itemHeight.toPx() }
    val selectedIndex = values.indexOf(selected).coerceAtLeast(0)
    val count = if (repeatable) Int.MAX_VALUE else values.size
    val initialIndex = remember(repeatable, selectedIndex, values.size) {
        if (repeatable) {
            val mid = Int.MAX_VALUE / 2
            mid - mid % values.size + selectedIndex
        } else {
            selectedIndex
        }
    }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val haptics = LocalHapticFeedback.current
    // 松手后的滑行距离：指数衰减比默认 spline 更「短一点」，短促一甩大约再走几格就停，
    // 不会一路冲到列表尽头；吸附用偏软的弹簧，落格没有硬拽感。
    val decay = remember { exponentialDecay<Float>(frictionMultiplier = 1.1f) }
    val snapSpec = remember { spring<Float>(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.5f) }
    val snapProvider = remember(state) { SnapLayoutInfoProvider(state, SnapPosition.Center) }
    val flingBehavior = remember(snapProvider, decay, snapSpec) {
        snapFlingBehavior(snapProvider, decay, snapSpec)
    }
    LaunchedEffect(state) {
        var first = true
        // 等拖动 / 惯性完全停稳再回写；滚动途中不提交中间值。
        snapshotFlow { state.isScrollInProgress }
            .filter { !it }
            .collect {
                centeredIndex(state)?.let { index ->
                    onSelect(values[index % values.size])
                    if (!first) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    first = false
                }
            }
    }
    LazyColumn(
        state = state,
        flingBehavior = flingBehavior,
        contentPadding = PaddingValues(vertical = itemHeight * ((rows - 1) / 2)),
        modifier = modifier.height(itemHeight * rows),
    ) {
        items(count = count) { index ->
            val value = values[index % values.size]
            Box(Modifier.fillMaxWidth().height(itemHeight), contentAlignment = Alignment.Center) {
                WheelItem(
                    text = value.toString().padStart(if (values.last() >= 100) 4 else 2, '0'),
                    listState = state,
                    index = index,
                    itemHeightPx = itemHeightPx,
                )
            }
        }
    }
}

/**
 * 一格数字：整体按离中心的距离做圆柱投影（rotationX + 缩放 + 淡出），
 * 颜色再叠一层「底灰 + 主色」混合。所有偏移都在绘制阶段读，滚动时不会整列重组。
 */
@Composable
private fun WheelItem(
    text: String,
    listState: LazyListState,
    index: Int,
    itemHeightPx: Float,
) {
    val base = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val delta = centerDelta(listState, index)
                val theta = (delta / itemHeightPx) * ANGLE_PER_ROW_RAD
                val cosine = cos(theta).coerceAtLeast(0.15f)
                rotationX = -theta * 180f / PI.toFloat()
                cameraDistance = CAMERA_DISTANCE_FACTOR * density
                scaleX = cosine
                scaleY = cosine
                alpha = cosine
                translationY = itemHeightPx * RADIUS_ROWS * (sin(theta) - theta)
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleLarge,
            color = base,
            modifier = Modifier.graphicsLayer {
                alpha = 0.35f + 0.65f * highlightOf(listState, index)
            },
        )
        Text(
            text = text,
            style = MaterialTheme.typography.titleLarge,
            color = accent,
            modifier = Modifier.graphicsLayer {
                alpha = highlightOf(listState, index)
            },
        )
    }
}

/** 格子中心相对视口中心的偏移（像素，向下为正）；只在绘制阶段调用。 */
private fun centerDelta(state: LazyListState, index: Int): Float {
    val info = state.layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return 0f
    val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
    return (item.offset + item.size / 2f) - center
}

/** 0 = 偏离中心一格以上，1 = 正对中心；只在绘制阶段调用。 */
private fun highlightOf(state: LazyListState, index: Int): Float {
    val info = state.layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return 0f
    val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
    val distance = abs((item.offset + item.size / 2f) - center) / item.size
    return (1f - distance).coerceIn(0f, 1f)
}

/** 离视口中心最近的那一格；停稳后据此回写选中值。 */
private fun centeredIndex(state: LazyListState): Int? {
    val info = state.layoutInfo
    val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.minByOrNull { abs((it.offset + it.size / 2) - center) }?.index
}

/** 每行倾斜角度：越大圆柱越「弯」，三行布局下 26° 左右比较接近 iOS。 */
private val ANGLE_PER_ROW_RAD = (24f * PI / 180.0).toFloat()
private const val CAMERA_DISTANCE_FACTOR = 5f
private const val RADIUS_ROWS = 2.5f
private const val FIRST_YEAR = 1900
private const val LAST_YEAR = 2100
private val MONTH_COUNT = (LAST_YEAR - FIRST_YEAR + 1) * 12
private val CELL_HEIGHT = 56.dp

private fun monthAt(index: Int): YearMonth =
    YearMonth.of(FIRST_YEAR + index / 12, index % 12 + 1)

private fun monthIndexOf(month: YearMonth): Int =
    (month.year - FIRST_YEAR) * 12 + month.monthValue - 1
