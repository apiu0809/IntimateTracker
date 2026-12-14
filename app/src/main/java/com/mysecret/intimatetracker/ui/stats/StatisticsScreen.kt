package com.mysecret.intimatetracker.ui.stats

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mysecret.intimatetracker.R
import com.mysecret.intimatetracker.data.db.PartnerEntity
import kotlinx.coroutines.launch
import com.mysecret.intimatetracker.data.repo.MonthPoint
import com.mysecret.intimatetracker.data.repo.NamedCount
import com.mysecret.intimatetracker.data.repo.StatsSnapshot
import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.domain.StatsPeriod
import com.mysecret.intimatetracker.domain.WHO_SELECTION_LIMIT
import com.mysecret.intimatetracker.domain.WhoSelection
import com.mysecret.intimatetracker.ui.component.AppBottomSheet
import com.mysecret.intimatetracker.ui.component.EmptyState
import com.mysecret.intimatetracker.ui.component.ScreenScaffold
import com.mysecret.intimatetracker.ui.component.WhoFilterSection
import com.mysecret.intimatetracker.ui.component.pressScale
import com.mysecret.intimatetracker.ui.component.rememberAnimationsEnabled
import java.util.Locale
import kotlin.math.roundToInt

private data class StatsTab(val labelRes: Int)

private val tabs = listOf(
    StatsTab(R.string.stats_tab_overview),
    StatsTab(R.string.stats_tab_type),
    StatsTab(R.string.stats_tab_location),
    StatsTab(R.string.stats_tab_position),
    StatsTab(R.string.stats_tab_toy),
    StatsTab(R.string.stats_tab_initiator),
    StatsTab(R.string.stats_tab_activity),
    StatsTab(R.string.stats_tab_orgasm),
    StatsTab(R.string.stats_tab_duration),
)

/** 期间下拉的中文标签；顺序与 [StatsPeriod.entries] 一致（最近7天 → 全部时间）。 */
private fun StatsPeriod.label(): String = when (this) {
    StatsPeriod.LAST_7 -> "最近7天"
    StatsPeriod.LAST_30 -> "最近30天"
    StatsPeriod.MONTH_COMPARE -> "逐月比较"
    StatsPeriod.YEAR_COMPARE -> "逐年比较"
    StatsPeriod.CUSTOM -> "自订比较"
    StatsPeriod.ALL -> "全部时间"
}

@Composable
fun StatisticsScreen(viewModel: StatisticsViewModel = hiltViewModel()) {
    val statsData by viewModel.data.collectAsStateWithLifecycle()
    val snapshot = statsData.current
    val partners by viewModel.partners.collectAsStateWithLifecycle()
    var showCustomRange by remember { mutableStateOf(false) }
    var showWhoFilter by remember { mutableStateOf(false) }
    val pagerState = rememberPagerState(pageCount = { tabs.size })
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    // 本地时间 module：自订比较的默认日期与 DatePicker 桥接都走同一个时区口径。
    val time = remember { LocalTime.system() }

    ScreenScaffold(title = stringResource(R.string.stats_title)) { modifier ->
        Column(modifier = modifier.fillMaxSize()) {
            // 可滚动主标签：选中指示器改为粗胶囊，位移/宽度与切换滚动都交给主题 motionScheme
            PrimaryScrollableTabRow(
                selectedTabIndex = pagerState.currentPage,
                edgePadding = 12.dp,
                containerColor = MaterialTheme.colorScheme.background,
                indicator = {
                    TabRowDefaults.PrimaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(
                            selectedTabIndex = pagerState.currentPage,
                            matchContentSize = true,
                        ),
                        width = Dp.Unspecified,
                        height = 4.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = CircleShape,
                    )
                },
            ) {
                tabs.forEachIndexed { index, tab ->
                    Tab(
                        selected = pagerState.currentPage == index,
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(
                                    page = index,
                                    animationSpec = motion.defaultSpatialSpec(),
                                )
                            }
                        },
                        text = {
                            Text(
                                text = stringResource(tab.labelRes),
                                style = MaterialTheme.typography.labelLargeEmphasized,
                            )
                        },
                    )
                }
            }
            FilterRow(
                period = viewModel.period,
                who = viewModel.who,
                onPeriod = { picked ->
                    if (picked == StatsPeriod.CUSTOM) showCustomRange = true else viewModel.selectPeriod(picked)
                },
                onWho = { showWhoFilter = true },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) { page ->
                when (page) {
                    0 -> OverviewTab(snapshot, statsData.previous)
                    1 -> RankTab(snapshot.total, snapshot.filledTypes, snapshot.types)
                    2 -> RankTab(snapshot.total, snapshot.filledLocations, snapshot.locations)
                    3 -> RankTab(snapshot.total, snapshot.filledPositions, snapshot.positions)
                    4 -> RankTab(snapshot.total, snapshot.filledToys, snapshot.toys)
                    5 -> InitiatorTab(snapshot)
                    6 -> BarTab(snapshot.monthActivities, total = snapshot.total)
                    7 -> BarTab(snapshot.monthOrgasms, total = snapshot.myOrgasm)
                    8 -> BarTab(snapshot.monthDurations, total = snapshot.totalDuration)
                }
            }
        }
    }

    if (showCustomRange) {
        CustomRangeDialog(
            time = time,
            onDismiss = { showCustomRange = false },
            onConfirm = { start, end ->
                viewModel.setCustomRange(start, end)
                showCustomRange = false
            },
        )
    }

    if (showWhoFilter) {
        WhoFilterSheet(
            viewModel = viewModel,
            partners = partners,
            onDismiss = { showWhoFilter = false },
        )
    }
}

@Composable
private fun FilterRow(
    period: StatsPeriod,
    who: WhoSelection,
    onPeriod: (StatsPeriod) -> Unit,
    onWho: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FilterChipBox(
            caption = "期间",
            label = period.label(),
            modifier = Modifier.weight(1f),
        ) { dismiss ->
            StatsPeriod.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label()) },
                    onClick = {
                        onPeriod(option)
                        dismiss()
                    },
                )
            }
        }
        // 「和谁」与日历 / 历史共用多选模型：无选择显示「全部」，有选择显示「已选 X/5」；
        // 点击打开底部面板，不再用单选下拉。
        FilterBox(
            caption = "和谁",
            label = if (who.isActive) {
                stringResource(R.string.calendar_filter_selected, who.activeCount, WHO_SELECTION_LIMIT)
            } else {
                stringResource(R.string.stats_partner_all)
            },
            active = who.isActive,
            onClick = onWho,
            modifier = Modifier.weight(1f),
            trailing = {
                Icon(
                    imageVector = Icons.Outlined.FilterList,
                    contentDescription = null,
                    tint = if (who.isActive) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp),
                )
            },
        )
    }
}

/**
 * 筛选条目的外框：小字标题压在上边框，主体是 56dp 的圆角块；[trailing] 放箭头或图标。
 * 筛选生效时用 secondaryContainer 标出，与日历筛选按钮的激活态一致。
 */
@Composable
private fun FilterBox(
    caption: String,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    val interactionSource = remember { MutableInteractionSource() }
    val container = if (active) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val contentColor = if (active) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .pressScale(interactionSource)
                .clip(shape)
                .background(container, shape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = onClick,
                )
                .padding(start = 16.dp, end = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 24.dp),
            )
            Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
        }
        Text(
            text = caption,
            style = MaterialTheme.typography.labelSmallEmphasized,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .offset(x = 12.dp, y = (-7).dp)
                .background(MaterialTheme.colorScheme.background)
                .padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun FilterChipBox(
    caption: String,
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable (() -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val motion = MaterialTheme.motionScheme
    // 展开时箭头翻半圈，收起时回正，跟随主题动效曲线
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motion.defaultSpatialSpec(),
        label = "filterArrow",
    )
    Box(modifier = modifier) {
        FilterBox(
            caption = caption,
            label = label,
            active = false,
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
            trailing = {
                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.graphicsLayer { rotationZ = arrowRotation },
                )
            },
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            content { expanded = false }
        }
    }
}

/** 统计的「和谁」底部面板：与日历 / 历史共用 [WhoFilterSection]，无选择 = 全部。 */
@Composable
private fun WhoFilterSheet(
    viewModel: StatisticsViewModel,
    partners: List<PartnerEntity>,
    onDismiss: () -> Unit,
) {
    val who = viewModel.who
    AppBottomSheet(
        title = stringResource(R.string.stats_filter_title),
        onDismiss = onDismiss,
        actionLabel = stringResource(R.string.calendar_filter_clear),
        onAction = viewModel::clearWho,
        actionEnabled = who.isActive,
    ) {
        WhoFilterSection(
            who = who,
            partners = partners,
            onTogglePartner = viewModel::togglePartner,
            onToggleSolo = viewModel::toggleOnlySolo,
        )
    }
}

@Composable
private fun OverviewTab(snapshot: StatsSnapshot, previous: StatsSnapshot?) {
    if (snapshot.total == 0) {
        EmptyState(text = stringResource(R.string.stats_empty))
        return
    }

    fun diff(cur: Double, pre: Double?, decimals: Boolean = false): String? {
        if (pre == null) return null
        val shown = if (decimals) String.format(Locale.US, "%.1f", pre) else pre.roundToInt().toString()
        val pct = if (pre == 0.0) null else ((cur - pre) / pre * 100).roundToInt()
        return when {
            pct == null && cur == 0.0 -> "$shown · 0%"
            pct == null -> "$shown · 新增"
            pct >= 0 -> "$shown · ↑ +$pct%"
            else -> "$shown · ↓ $pct%"
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val cards = listOf(
                    Triple(
                        stringResource(R.string.stats_card_activity),
                        snapshot.total.toString(),
                        diff(snapshot.total.toDouble(), previous?.total?.toDouble()),
                    ),
                    Triple(
                        stringResource(R.string.stats_card_partners),
                        snapshot.partnerCount.toString(),
                        diff(snapshot.partnerCount.toDouble(), previous?.partnerCount?.toDouble()),
                    ),
                    Triple(
                        stringResource(R.string.stats_card_solo),
                        snapshot.solo.toString(),
                        diff(snapshot.solo.toDouble(), previous?.solo?.toDouble()),
                    ),
                    Triple(
                        stringResource(R.string.stats_card_satisfaction),
                        if (snapshot.avgSatisfaction == 0.0) "—" else String.format(Locale.US, "%.1f", snapshot.avgSatisfaction),
                        diff(snapshot.avgSatisfaction, previous?.avgSatisfaction, decimals = true),
                    ),
                    Triple(
                        stringResource(R.string.stats_card_avg_duration),
                        "${snapshot.avgDuration} 分钟",
                        diff(snapshot.avgDuration.toDouble(), previous?.avgDuration?.toDouble()),
                    ),
                    Triple(
                        stringResource(R.string.stats_card_total_duration),
                        "${snapshot.totalDuration} 分钟",
                        diff(snapshot.totalDuration.toDouble(), previous?.totalDuration?.toDouble()),
                    ),
                    Triple(
                        stringResource(R.string.stats_card_protection),
                        // 有伴侣关联的记录才进防护分母；伴侣行全部被彻底删除时 partnerCount 会是 0，
                        // 但记录仍不是「一个人」，不能据此把防护卡显示成「—」。
                        if (snapshot.solo == snapshot.total) "—" else "${snapshot.protectionRate.roundToInt()}%",
                        diff(snapshot.protectionRate, previous?.protectionRate),
                    ),
                    Triple(
                        stringResource(R.string.stats_card_orgasm),
                        snapshot.myOrgasm.toString(),
                        diff(snapshot.myOrgasm.toDouble(), previous?.myOrgasm?.toDouble()),
                    ),
                    Triple(
                        stringResource(R.string.stats_card_orgasm_partner),
                        snapshot.partnerOrgasm.toString(),
                        diff(snapshot.partnerOrgasm.toDouble(), previous?.partnerOrgasm?.toDouble()),
                    ),
                    Triple(
                        stringResource(R.string.stats_card_avg_orgasm),
                        String.format(Locale.US, "%.1f", snapshot.avgMyOrgasm),
                        diff(snapshot.avgMyOrgasm, previous?.avgMyOrgasm, decimals = true),
                    ),
                    Triple(
                        stringResource(R.string.stats_card_avg_orgasm_partner),
                        String.format(Locale.US, "%.1f", snapshot.avgPartnerOrgasm),
                        diff(snapshot.avgPartnerOrgasm, previous?.avgPartnerOrgasm, decimals = true),
                    ),
                )
                cards.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pair.forEach { (label, value, secondary) ->
                            StatCard(
                                label = label,
                                value = value,
                                secondary = secondary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // 「和谁」排行：伴侣 + 一个人。一个人按「没有伴侣关联」统计，没有伴侣记录时也要显示，
        // 否则筛到「一个人」时这一块会整个消失。
        if (snapshot.partnerActivities.isNotEmpty() || snapshot.solo > 0) {
            item { SectionTitle(stringResource(R.string.stats_partner_rank)) }
            items(snapshot.partnerActivities) { item ->
                RankRow(item = item)
            }
            if (snapshot.solo > 0) {
                item {
                    RankRow(
                        item = NamedCount(
                            name = stringResource(R.string.filter_solo),
                            count = snapshot.solo,
                            percent = snapshot.solo * 100.0 / snapshot.total,
                        ),
                    )
                }
            }
        }

        item { SectionTitle(stringResource(R.string.stats_weekday)) }
        item { WeekdayChart(snapshot.weekdays) }
    }
}

@Composable
private fun StatCard(
    label: String,
    value: String,
    secondary: String?,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMediumEmphasized,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (secondary != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = secondary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }
            Spacer(Modifier.height(6.dp))
            // 数值切换保留计数翻牌，淡入淡出与位移改由主题动效曲线驱动
            AnimatedContent(
                targetState = value,
                transitionSpec = {
                    (fadeIn(animationSpec = motion.defaultEffectsSpec()) +
                        slideInVertically(animationSpec = motion.fastSpatialSpec()) { it / 3 }) togetherWith
                        (fadeOut(animationSpec = motion.fastEffectsSpec()) +
                            slideOutVertically(animationSpec = motion.fastSpatialSpec()) { -it / 3 })
                },
                label = "statValue",
            ) { shown ->
                Text(
                    text = shown,
                    style = MaterialTheme.typography.headlineMedium.copy(fontSize = 26.sp, lineHeight = 32.sp),
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmallEmphasized,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun RankTab(total: Int, filled: Int, items: List<NamedCount>) {
    if (items.isEmpty()) {
        EmptyState(text = stringResource(R.string.stats_empty))
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column {
                Text(
                    text = stringResource(R.string.stats_filled_header, total, filled),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.stats_percent_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(items) { item -> RankRow(item) }
    }
}

@Composable
private fun RankRow(item: NamedCount) {
    val motion = MaterialTheme.motionScheme
    val animationsEnabled = rememberAnimationsEnabled()
    var appeared by remember { mutableStateOf(!animationsEnabled) }
    LaunchedEffect(Unit) { appeared = true }
    val targetProgress = (item.percent / 100.0).toFloat().coerceIn(0f, 1f)
    val progress by animateFloatAsState(
        targetValue = if (appeared) targetProgress else 0f,
        animationSpec = motion.defaultSpatialSpec(),
        label = "rankProgress",
    )
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(item.name, style = MaterialTheme.typography.bodyLargeEmphasized)
            Text(
                text = "${item.count} · ${item.percent.roundToInt()}%",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(10.dp).clip(CircleShape),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            strokeCap = StrokeCap.Round,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun InitiatorTab(snapshot: StatsSnapshot) {
    if (snapshot.initiators.isEmpty()) {
        EmptyState(text = stringResource(R.string.stats_empty))
        return
    }
    val total = snapshot.initiators.sumOf { it.count }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.small),
            ) {
                snapshot.initiators.forEachIndexed { index, item ->
                    val weight = (item.count.toFloat() / total).coerceAtLeast(0.02f)
                    Box(
                        modifier = Modifier
                            .weight(weight)
                            .fillMaxSize()
                            .padding(1.dp)
                            .background(
                                color = initiatorColor(index),
                                shape = MaterialTheme.shapes.extraSmall,
                            ),
                    )
                }
            }
        }
        items(snapshot.initiators) { item -> RankRow(item) }
    }
}

@Composable
private fun initiatorColor(index: Int) = when (index % 4) {
    0 -> MaterialTheme.colorScheme.primary
    1 -> MaterialTheme.colorScheme.tertiary
    2 -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.primaryContainer
}

@Composable
private fun BarTab(points: List<MonthPoint>, total: Int) {
    if (points.isEmpty()) {
        EmptyState(text = stringResource(R.string.stats_empty))
        return
    }
    val max = points.maxOf { it.value }.coerceAtLeast(1)
    val motion = MaterialTheme.motionScheme
    val animationsEnabled = rememberAnimationsEnabled()
    var appeared by remember { mutableStateOf(!animationsEnabled) }
    LaunchedEffect(Unit) { appeared = true }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 112.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.stats_total, total),
                style = MaterialTheme.typography.titleSmallEmphasized,
            )
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                points.forEach { point ->
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        Text(
                            text = point.value.toString(),
                            style = MaterialTheme.typography.labelSmallEmphasized,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val targetFraction = point.value.toFloat() / max
                        val heightFraction by animateFloatAsState(
                            targetValue = if (appeared) targetFraction else 0f,
                            animationSpec = motion.defaultSpatialSpec(),
                            label = "monthBarHeight",
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((160 * heightFraction).dp.coerceAtLeast(4.dp))
                                .background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.extraSmall),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = point.label.takeLast(2),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekdayChart(counts: List<Int>) {
    val labels = listOf("一", "二", "三", "四", "五", "六", "日")
    val max = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
    val motion = MaterialTheme.motionScheme
    val animationsEnabled = rememberAnimationsEnabled()
    var appeared by remember { mutableStateOf(!animationsEnabled) }
    LaunchedEffect(Unit) { appeared = true }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        counts.forEachIndexed { index, value ->
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = value.toString(),
                    style = MaterialTheme.typography.labelSmallEmphasized,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val targetFraction = value.toFloat() / max
                val fraction by animateFloatAsState(
                    targetValue = if (appeared) targetFraction else 0f,
                    animationSpec = motion.defaultSpatialSpec(),
                    label = "weekdayBarHeight",
                )
                Box(
                    modifier = Modifier
                        .width(20.dp)
                        .height((110 * fraction).dp.coerceAtLeast(2.dp))
                        .background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.extraSmall),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = labels[index],
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun CustomRangeDialog(
    time: LocalTime,
    onDismiss: () -> Unit,
    onConfirm: (java.time.LocalDate, java.time.LocalDate) -> Unit,
) {
    var start by remember(time) { mutableStateOf(time.today().minusDays(29)) }
    var end by remember(time) { mutableStateOf(time.today()) }
    var picking by remember { mutableIntStateOf(0) }
    val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy年M月d日")

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自订比较") },
        text = {
            Column {
                Text(
                    text = "选一段日期，统计会与它前面等长的一段对比。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { picking = 1 }.padding(vertical = 12.dp),
                ) {
                    Text("开始", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(start.format(fmt), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { picking = 2 }.padding(vertical = 12.dp),
                ) {
                    Text("结束", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(end.format(fmt), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (end.isBefore(start)) onConfirm(end, start) else onConfirm(start, end)
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )

    if (picking != 0) {
        val state = androidx.compose.material3.rememberDatePickerState(
            initialSelectedDateMillis = time.dateToPickerMillis(if (picking == 1) start else end),
        )
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { picking = 0 },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { millis ->
                        val picked = time.pickerMillisToDate(millis)
                        if (picking == 1) start = picked else end = picked
                    }
                    picking = 0
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { picking = 0 }) { Text("取消") } },
        ) {
            androidx.compose.material3.DatePicker(state = state)
        }
    }
}
