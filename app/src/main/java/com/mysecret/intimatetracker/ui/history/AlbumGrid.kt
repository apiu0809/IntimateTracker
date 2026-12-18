package com.mysecret.intimatetracker.ui.history

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mysecret.intimatetracker.data.db.PhotoWithRecord
import com.mysecret.intimatetracker.domain.AlbumTimeline
import com.mysecret.intimatetracker.domain.AlbumTimelinePhoto
import com.mysecret.intimatetracker.domain.AlbumZoom
import com.mysecret.intimatetracker.domain.AlbumZoomLevel
import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.ui.component.rememberAnimationsEnabled
import com.mysecret.intimatetracker.ui.component.pressScale
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/** 双指捏合换算成进度增量的灵敏度：手指距离缩小到约 1/e 时前进约 1.9 档。 */
private const val PINCH_SENSITIVITY = 1.9f

/** 松手吸附到最近档位的弹簧时长（ms）。 */
private const val SNAP_DURATION_MS = 240

/** 网格底部留白：给悬浮底部导航 / FAB 让位（沿用原相册）。 */
private val GRID_BOTTOM_PADDING = 112.dp

/**
 * 相册四档网格（日 4 列 ↔ 日 5 列 ↔ 月 8 列 ↔ 年 16 列）。
 *
 * - 双指捏合：跟手连续缩放（缩略图尺寸 / 列数随进度连续变化，分组与标题实时切换），
 *   松手吸附最近一档；以捏合处照片为锚点，换档时保持它在原视口位置附近；
 * - 视觉照参考图：满宽、无外边距、无圆角、1:1 裁切；间距随档位 2dp → 1dp → 0.75dp；
 * - 分组标题（今天 / 昨天 / 日期·星期 / 年·月 / 年）吸顶，主题背景遮住下方缩略图；
 * - 缩略图有按压反馈、占位 + 淡入；筛选 / 数据变化时用 animateItem 过渡；
 * - [boundsById] 记录每张缩略图在窗口中的矩形，供查看器做 hero 进出；
 * - [scrollTargetPhotoId] 变化时（查看器翻页落定）把对应缩略图滚到可见，关闭时才能飞回当前这张。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AlbumGrid(
    photos: List<PhotoWithRecord>,
    time: LocalTime,
    level: AlbumZoomLevel,
    onLevelChange: (AlbumZoomLevel) -> Unit,
    scrollTargetPhotoId: String?,
    boundsById: SnapshotStateMap<String, Rect>,
    onOpenPhoto: (index: Int) -> Unit,
    onPinchActiveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (photos.isEmpty()) return

    val density = LocalDensity.current
    val motion = MaterialTheme.motionScheme
    val animationsEnabled = rememberAnimationsEnabled()
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()

    // 连续进度（0 = 日 4 列，1 = 日 5 列，2 = 月 8 列，3 = 年 16 列）。
    var progress by remember { mutableFloatStateOf(AlbumZoom.progressOf(level)) }
    val columns = AlbumZoom.columnsForProgress(progress)
    val grouping = AlbumZoom.groupingForProgress(progress)
    val gapDp = AlbumZoom.gapDpForProgress(progress)

    val today = time.today()
    val timelinePhotos = remember(photos) {
        photos.mapIndexed { index, item ->
            AlbumTimelinePhoto(id = item.photo.id, index = index, timestamp = item.recordTimestamp)
        }
    }
    val sections = remember(timelinePhotos, grouping, time, today) {
        AlbumTimeline.sections(timelinePhotos, grouping, time, today)
    }

    // 扁平 item 下标（sticky header 也占一个 item），锚点 / 定位缩略图都靠它。
    val photoIndexById = remember(sections) {
        val map = HashMap<String, Int>(photos.size)
        var index = 0
        sections.forEach { section ->
            index++ // sticky header
            section.photos.forEach { photo ->
                map[photo.id] = index
                index++
            }
        }
        map
    }

    var pinching by remember { mutableStateOf(false) }
    var anchorPhotoId by remember { mutableStateOf<String?>(null) }
    var anchorOffsetPx by remember { mutableIntStateOf(0) }
    var snapJob by remember { mutableStateOf<Job?>(null) }
    var snapGeneration by remember { mutableIntStateOf(0) }

    // 懒布局里的长生命周期手势读最新数据（避免重组导致 pointerInput 重启 / 读到旧索引）。
    val indexByPhotoIdLatest = rememberUpdatedState(photoIndexById)
    val onLevelChangeLatest = rememberUpdatedState(onLevelChange)
    val onPinchActiveLatest = rememberUpdatedState(onPinchActiveChange)
    val onOpenPhotoLatest = rememberUpdatedState(onOpenPhoto)
    val gapDpLatest = rememberUpdatedState(gapDp)

    // 外部（如 ViewModel 恢复）档位变化时同步进度；自己捏合出的变化由收尾逻辑处理。
    LaunchedEffect(level) {
        val target = AlbumZoom.progressOf(level)
        if (snapJob?.isActive != true && abs(progress - target) > 0.001f) progress = target
    }

    // 换档（列数 / 分组变化）时把捏合锚点放回原来的视口纵向位置，避免跳到顶部。
    LaunchedEffect(columns, grouping, anchorPhotoId, pinching) {
        if (!pinching) return@LaunchedEffect
        val anchorId = anchorPhotoId ?: return@LaunchedEffect
        val targetIndex = indexByPhotoIdLatest.value[anchorId] ?: return@LaunchedEffect
        gridState.scrollToItem(targetIndex, -anchorOffsetPx)
    }

    // 查看器翻页落定：把当前照片的缩略图瞬移到视口中央附近（浮层盖着，看不见这步滚动），
    // 这样关闭时 hero 能准确飞回当前这张。
    LaunchedEffect(scrollTargetPhotoId, photoIndexById) {
        val targetId = scrollTargetPhotoId ?: return@LaunchedEffect
        val targetIndex = photoIndexById[targetId] ?: return@LaunchedEffect
        val info = gridState.layoutInfo
        if (info.viewportSize.width <= 0 || info.viewportSize.height <= 0) return@LaunchedEffect
        val visible = info.visibleItemsInfo.firstOrNull { it.key == photoKey(targetId) }
        val fullyVisible = visible != null &&
            visible.offset.y >= 0 &&
            visible.offset.y + visible.size.height <= info.viewportSize.height
        if (!fullyVisible) {
            val gapPx = with(density) { gapDpLatest.value.dp.toPx() }
            val cell = ((info.viewportSize.width - (columns - 1) * gapPx) / columns).coerceAtLeast(1f)
            val offset = -((info.viewportSize.height - cell) / 2f).roundToInt()
            gridState.scrollToItem(targetIndex, offset)
        }
    }

    // 组件销毁（切到活动页等）时确保把父级分页的捏合禁用状态复位。
    DisposableEffect(Unit) {
        onDispose { onPinchActiveLatest.value(false) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var event = awaitPointerEvent(PointerEventPass.Initial)
                    var pinchingLocal = false
                    var localProgress = progress
                    while (event.changes.any { it.pressed }) {
                        val pointers = event.changes.count { it.pressed }
                        if (pointers >= 2) {
                            if (!pinchingLocal) {
                                pinchingLocal = true
                                // 若上一轮的吸附动画还在跑，取消它（代际 +1，避免它的 finally 清掉新状态）。
                                snapGeneration += 1
                                snapJob?.cancel()
                                snapJob = null
                                pinching = true
                                onPinchActiveLatest.value(true)
                                localProgress = progress
                                // 锚点 = 初始双指质心下的那张缩略图；没有正好压中时退回最靠近顶部的。
                                // 注意：calculateCentroid 只统计「上一帧也按着」的指针，第二指刚落下时会
                                // 退化成第一指的位置；这里自己平均当前所有按下的指针。
                                val pressedChanges = event.changes.filter { it.pressed }
                                val centroid = Offset(
                                    pressedChanges.sumOf { it.position.x.toDouble() }.toFloat() /
                                        pressedChanges.size.coerceAtLeast(1),
                                    pressedChanges.sumOf { it.position.y.toDouble() }.toFloat() /
                                        pressedChanges.size.coerceAtLeast(1),
                                )
                                val visible = gridState.layoutInfo.visibleItemsInfo
                                val photoItems = visible.filter { it.key.isPhotoKey() }
                                val rowHit = photoItems.filter { item ->
                                    centroid.y >= item.offset.y &&
                                        centroid.y <= item.offset.y + item.size.height
                                }
                                val spacing = gridState.layoutInfo.mainAxisItemSpacing
                                val hit = rowHit.firstOrNull { item ->
                                    val left = item.column * (item.size.width + spacing)
                                    centroid.x >= left && centroid.x <= left + item.size.width
                                } ?: rowHit.firstOrNull()
                                // 捏在标题 / 缝隙上时，取离双指质心最近的那张（而不是跳回顶部）。
                                val anchor = hit ?: photoItems.minByOrNull { item ->
                                    val left = item.column * (item.size.width + spacing)
                                    val right = left + item.size.width
                                    val dx = when {
                                        centroid.x < left -> left - centroid.x
                                        centroid.x > right -> centroid.x - right
                                        else -> 0f
                                    }
                                    val bottom = item.offset.y + item.size.height
                                    val dy = when {
                                        centroid.y < item.offset.y -> item.offset.y - centroid.y
                                        centroid.y > bottom -> centroid.y - bottom
                                        else -> 0f
                                    }
                                    dx + dy
                                }
                                if (anchor != null) {
                                    anchorPhotoId = anchor.photoId()
                                    anchorOffsetPx = anchor.offset.y
                                }
                            }
                            val factor = event.calculateZoom()
                            if (factor.isFinite() && factor > 0f && factor != 1f) {
                                localProgress = (localProgress - ln(factor) * PINCH_SENSITIVITY)
                                    .coerceIn(0f, AlbumZoom.MAX_PROGRESS)
                                progress = localProgress
                            }
                            event.changes.forEach { it.consume() }
                        }
                        event = awaitPointerEvent(PointerEventPass.Initial)
                    }
                    if (pinchingLocal) {
                        val targetProgress = AlbumZoom.snapProgress(progress)
                        val targetLevel = AlbumZoom.snapLevel(progress)
                        val generation = snapGeneration
                        if (!animationsEnabled || abs(progress - targetProgress) < 0.001f) {
                            progress = targetProgress
                            onLevelChangeLatest.value(targetLevel)
                            pinching = false
                            onPinchActiveLatest.value(false)
                        } else {
                            snapJob = scope.launch {
                                try {
                                    val anim = Animatable(progress)
                                    anim.animateTo(
                                        targetValue = targetProgress,
                                        animationSpec = tween(SNAP_DURATION_MS, easing = FastOutSlowInEasing),
                                    ) {
                                        progress = value
                                    }
                                } finally {
                                    if (snapGeneration == generation) {
                                        progress = targetProgress
                                        onLevelChangeLatest.value(targetLevel)
                                        pinching = false
                                        onPinchActiveLatest.value(false)
                                    }
                                }
                            }
                        }
                    }
                }
            },
    ) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(columns),
            contentPadding = PaddingValues(bottom = GRID_BOTTOM_PADDING),
            horizontalArrangement = Arrangement.spacedBy(gapDp.dp),
            verticalArrangement = Arrangement.spacedBy(gapDp.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            val animateItems = !pinching
            sections.forEach { section ->
                stickyHeader(
                    key = "h:${section.key}",
                    contentType = "album-header",
                ) {
                    AlbumHeader(title = section.title)
                }
                items(
                    items = section.photos,
                    key = { photoKey(it.id) },
                ) { timelinePhoto ->
                    val item = photos.getOrNull(timelinePhoto.index) ?: return@items
                    val photoId = item.photo.id
                    val itemModifier = if (animateItems) {
                        Modifier.animateItem(
                            fadeInSpec = motion.fastEffectsSpec(),
                            placementSpec = motion.defaultSpatialSpec(),
                            fadeOutSpec = motion.fastEffectsSpec(),
                        )
                    } else {
                        Modifier
                    }
                    AlbumCell(
                        item = item,
                        boundsById = boundsById,
                        onClick = { onOpenPhotoLatest.value(timelinePhoto.index) },
                        modifier = itemModifier,
                    )
                }
            }
        }
    }
}

@Composable
private fun AlbumHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMediumEmphasized,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
    )
}

@Composable
private fun AlbumCell(
    item: PhotoWithRecord,
    boundsById: SnapshotStateMap<String, Rect>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val photoId = item.photo.id
    val interactionSource = remember(photoId) { MutableInteractionSource() }
    var loadState by remember(photoId) { mutableIntStateOf(0) } // 0 = 加载中, 1 = 成功, 2 = 失败
    val imageAlpha by animateFloatAsState(
        targetValue = if (loadState == 1) 1f else 0f,
        animationSpec = tween(200),
        label = "albumThumbAlpha",
    )

    DisposableEffect(photoId) {
        onDispose { boundsById.remove(photoId) }
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .onGloballyPositioned { coordinates ->
                boundsById[photoId] = coordinates.boundsInWindow()
            }
            .pressScale(interactionSource, pressedScale = 0.94f)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        AsyncImage(
            model = java.io.File(context.filesDir, item.photo.relPath),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .alpha(imageAlpha),
            onLoading = { loadState = 0 },
            onSuccess = { loadState = 1 },
            onError = { loadState = 2 },
        )
        if (loadState == 2) {
            // 失败不阻塞浏览：保留同色占位，点开查看器里还有重试入口。
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(8.dp),
            ) {
                Text(
                    text = "!",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun photoKey(id: String): String = "p:$id"

private fun Any?.isPhotoKey(): Boolean = this is String && startsWith("p:")

private fun androidx.compose.foundation.lazy.grid.LazyGridItemInfo.photoId(): String =
    (key as String).removePrefix("p:")
