package com.mysecret.intimatetracker.ui.history

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.mysecret.intimatetracker.data.db.PhotoEntity
import java.io.File
import com.mysecret.intimatetracker.R
import com.mysecret.intimatetracker.data.db.RecordListRow
import com.mysecret.intimatetracker.ui.component.AppBottomSheet
import com.mysecret.intimatetracker.ui.component.RecordRowItem
import com.mysecret.intimatetracker.ui.component.ScreenScaffold
import com.mysecret.intimatetracker.ui.component.filterLabel
import com.mysecret.intimatetracker.ui.component.rememberAnimationsEnabled
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

private val monthPattern = DateTimeFormatter.ofPattern("yyyy年M月", Locale.SIMPLIFIED_CHINESE)
private val dayPattern = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.SIMPLIFIED_CHINESE)

@Composable
fun HistoryScreen(
    onOpenRecord: (String) -> Unit,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    var showFilter by remember { mutableStateOf(false) }
    var viewerPhotos by remember { mutableStateOf<List<com.mysecret.intimatetracker.data.db.PhotoWithRecord>>(emptyList()) }
    var viewerIndex by remember { mutableIntStateOf(0) }
    var viewerOpen by remember { mutableStateOf(false) }
    val months by viewModel.months.collectAsStateWithLifecycle()
    val photos by viewModel.photos.collectAsStateWithLifecycle()

    val pagerState = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme

    ScreenScaffold(
        title = stringResource(R.string.history_title),
        actions = {
            // 筛选生效时给图标加角标：历史页没有别的地方能看出「正在筛选」
            BadgedBox(
                badge = {
                    val count = viewModel.filter.activeCount
                    if (count > 0) {
                        Badge { Text(count.toString()) }
                    }
                },
            ) {
                IconButton(onClick = { showFilter = true }) {
                    Icon(Icons.Outlined.FilterList, contentDescription = "筛选")
                }
            }
        },
    ) { modifier ->
        Column(modifier = modifier.fillMaxSize()) {
            // 活动 / 相册：expressive 分段选择（FilledTonalToggleButton 自带按压形变）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    stringResource(R.string.history_tab_activity),
                    stringResource(R.string.history_tab_album),
                ).forEachIndexed { index, label ->
                    FilledTonalToggleButton(
                        checked = pagerState.currentPage == index,
                        onCheckedChange = { checked ->
                            if (checked) scope.launch { pagerState.animateScrollToPage(index) }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLargeEmphasized,
                        )
                    }
                }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) { page ->
                if (page == 0) {
                    AnimatedContent(
                        targetState = months.isEmpty(),
                        transitionSpec = {
                            fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
                        },
                        modifier = Modifier.fillMaxSize(),
                        label = "historyActivity",
                    ) { empty ->
                        if (empty) {
                            ExpressiveEmptyState(
                                text = stringResource(R.string.history_empty),
                                icon = Icons.Outlined.FavoriteBorder,
                            )
                        } else {
                            ActivityList(months, onOpenRecord)
                        }
                    }
                } else {
                    AlbumGrid(
                        photos = photos,
                        emptyText = stringResource(
                            if (viewModel.filter.isActive) R.string.album_empty_filtered else R.string.album_empty,
                        ),
                        onClick = { index ->
                            viewerPhotos = photos
                            viewerIndex = index
                            viewerOpen = true
                        },
                    )
                }
            }
        }
    }

    if (viewerOpen && viewerPhotos.isNotEmpty()) {
        com.mysecret.intimatetracker.ui.component.PhotoViewer(
            photos = viewerPhotos.map {
                com.mysecret.intimatetracker.ui.component.ViewerPhoto(
                    id = it.photo.id,
                    relPath = it.photo.relPath,
                    recordId = it.photo.recordId,
                    timestamp = it.recordTimestamp,
                )
            },
            startIndex = viewerIndex,
            showRecordButton = true,
            onOpenRecord = { recordId ->
                viewerOpen = false
                onOpenRecord(recordId)
            },
            onDismiss = { viewerOpen = false },
        )
    }

    if (showFilter) {
        HistoryFilterSheet(viewModel = viewModel, onDismiss = { showFilter = false })
    }
}

/**
 * 空态：放大图标 + 强调体标题，图标与文字一起淡入 / 轻微放大。
 * 系统关掉动画时直接到位。
 */
@Composable
private fun ExpressiveEmptyState(text: String, icon: ImageVector) {
    val motion = MaterialTheme.motionScheme
    val animations = rememberAnimationsEnabled()
    val alpha = remember { Animatable(if (animations) 0f else 1f) }
    val scale = remember { Animatable(if (animations) 0.82f else 1f) }
    LaunchedEffect(Unit) {
        if (!animations) return@LaunchedEffect
        launch { alpha.animateTo(1f, motion.defaultEffectsSpec()) }
        scale.animateTo(1f, motion.defaultSpatialSpec())
    }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer {
                this.alpha = alpha.value
                scaleX = scale.value
                scaleY = scale.value
            },
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(64.dp),
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.titleMediumEmphasized,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ActivityList(months: List<HistoryMonth>, onOpenRecord: (String) -> Unit) {
    val motion = MaterialTheme.motionScheme
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        months.forEach { month ->
            item(key = "month-${month.month}") {
                Text(
                    text = monthPattern.format(month.month),
                    style = MaterialTheme.typography.headlineMediumEmphasized,
                    modifier = Modifier.padding(top = 16.dp, bottom = 6.dp),
                )
            }
            month.days.forEach { day ->
                item(key = "day-${day.date}") {
                    Text(
                        text = dayPattern.format(day.date),
                        style = MaterialTheme.typography.labelLargeEmphasized,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
                items(count = day.rows.size, key = { index -> day.rows[index].record.id }) { index ->
                    HistoryCard(
                        row = day.rows[index],
                        onClick = { onOpenRecord(day.rows[index].record.id) },
                        // 增删 / 换位的时长与曲线取自主题 motionScheme
                        modifier = Modifier.animateItem(
                            fadeInSpec = motion.fastEffectsSpec(),
                            placementSpec = motion.defaultSpatialSpec(),
                            fadeOutSpec = motion.fastEffectsSpec(),
                        ),
                    )
                }
            }
        }
    }

}

@Composable
private fun HistoryCard(row: RecordListRow, onClick: () -> Unit, modifier: Modifier = Modifier) {
    RecordRowItem(row = row, onClick = onClick, modifier = modifier)
}

@Composable
private fun AlbumGrid(
    photos: List<com.mysecret.intimatetracker.data.db.PhotoWithRecord>,
    emptyText: String,
    onClick: (Int) -> Unit,
) {
    if (photos.isEmpty()) {
        ExpressiveEmptyState(
            text = emptyText,
            icon = Icons.Outlined.Image,
        )
        return
    }
    val context = LocalContext.current
    val zone = java.time.ZoneId.systemDefault()
    val groups = photos.withIndex().groupBy { item ->
        java.time.Instant.ofEpochMilli(item.value.recordTimestamp).atZone(zone).toLocalDate()
            .let { java.time.YearMonth.of(it.year, it.monthValue) }
    }.toList()

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(bottom = 112.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        groups.forEach { (month, items) ->
            item(
                key = "header-$month",
                span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) },
            ) {
                Text(
                    text = "${month.year}年${month.monthValue}月",
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    modifier = Modifier.padding(start = 12.dp, top = 16.dp, bottom = 8.dp),
                )
            }
            items(items, key = { it.value.photo.id }) { item ->
                AsyncImage(
                    model = File(context.filesDir, item.value.photo.relPath),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.aspectRatio(1f).clickable { onClick(item.index) },
                )
            }
        }
    }
}
@Composable
private fun HistoryFilterSheet(
    viewModel: HistoryViewModel,
    onDismiss: () -> Unit,
) {
    val filter = viewModel.filter
    val partners by viewModel.partners.collectAsStateWithLifecycle()
    var pickingStart by remember { mutableStateOf(false) }
    var pickingEnd by remember { mutableStateOf(false) }
    val datePattern = java.time.format.DateTimeFormatter.ofPattern("yyyy年M月d日")

    AppBottomSheet(
        title = "筛选活动",
        onDismiss = onDismiss,
        actionLabel = "清除",
        onAction = viewModel::clearFilter,
    ) {
        Text(
            text = if (filter.isActive) "已筛选 ${filter.activeCount} 项" else "未筛选",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = "日期范围",
            style = MaterialTheme.typography.titleSmallEmphasized,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterDateRow(
                label = "开始",
                value = filter.start?.format(datePattern) ?: "不限日期",
                onClick = { pickingStart = true },
            )
            FilterDateRow(
                label = "结束",
                value = filter.end?.format(datePattern) ?: "不限日期",
                onClick = { pickingEnd = true },
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = "和谁一起",
            style = MaterialTheme.typography.titleSmallEmphasized,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // M3 1.5 的 FilterChip 按 ChipShapes 自动做「圆角 -> 全圆角」形变
            ExpressiveFilterChip(
                selected = filter.onlySolo,
                onClick = viewModel::toggleOnlySolo,
                label = stringResource(R.string.filter_solo),
            )
            partners.forEach { partner ->
                ExpressiveFilterChip(
                    selected = partner.id in filter.partnerIds,
                    onClick = { viewModel.togglePartner(partner.id) },
                    label = partner.filterLabel(),
                )
            }
        }
    }

    if (pickingStart || pickingEnd) {
        val initial = if (pickingStart) filter.start else filter.end
        val state = androidx.compose.material3.rememberDatePickerState(
            initialSelectedDateMillis = initial?.atStartOfDay(java.time.ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
        )
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { pickingStart = false; pickingEnd = false },
            confirmButton = {
                TextButton(onClick = {
                    val picked = state.selectedDateMillis?.let {
                        java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                    }
                    if (pickingStart) viewModel.setStart(picked) else viewModel.setEnd(picked)
                    pickingStart = false
                    pickingEnd = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { pickingStart = false; pickingEnd = false }) { Text("取消") }
            },
        ) {
            androidx.compose.material3.DatePicker(state = state)
        }
    }
}

/** 历史筛选 chip：沿用 FilterChip 的 expressive 形状形变，只强调标题字重。 */
@Composable
private fun ExpressiveFilterChip(selected: Boolean, onClick: () -> Unit, label: String) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLargeEmphasized,
            )
        },
    )
}

@Composable
private fun FilterDateRow(label: String, value: String, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = onClick,
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLargeEmphasized,
            )
        }
    }
}
