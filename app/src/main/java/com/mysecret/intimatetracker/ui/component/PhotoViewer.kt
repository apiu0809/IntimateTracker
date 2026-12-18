package com.mysecret.intimatetracker.ui.component

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.mysecret.intimatetracker.R
import com.mysecret.intimatetracker.domain.LocalTime
import com.mysecret.intimatetracker.domain.PhotoZoom
import com.mysecret.intimatetracker.domain.ZoomPoint
import com.mysecret.intimatetracker.domain.ZoomSize
import com.mysecret.intimatetracker.domain.ZoomState
import com.mysecret.intimatetracker.ui.theme.LocalAppDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.absoluteValue
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 全屏查看用的一张照片。底部日期统一取 [timestamp]（记录日期），与相册分组口径一致。 */
data class ViewerPhoto(
    val id: String,
    val relPath: String,
    val recordId: String,
    val timestamp: Long,
    val width: Int? = null,
    val height: Int? = null,
)

/**
 * 打开查看器的请求：由 AppNav 持有并渲染全屏浮层，HistoryScreen / RecordDetailScreen 负责构造。
 *
 * - [sourceBounds]：从某张缩略图进入 / 返回时的窗口坐标（用于 hero 过渡），找不到时退化为淡入淡出；
 * - [onPageSettled]：查看器翻到某一页后回调；相册据此把该照片的缩略图滚到可见，保证关闭时能飞回当前这张；
 * - [sourceCornerPx]：缩略图的圆角（相册方形格为 0，记录详情照片条为 26dp）。
 */
data class PhotoViewerRequest(
    val photos: List<ViewerPhoto>,
    val startIndex: Int,
    val showRecordButton: Boolean,
    val sourceCornerPx: Float = 0f,
    val sourceBounds: (String) -> Rect? = { null },
    val onPageSettled: (Int) -> Unit = {},
    val onOpenRecord: ((String) -> Unit)? = null,
    /** 浮层真正关闭后回调（清掉相册里「当前查看照片」的定位目标，避免下次切 tab 回来时还滚到旧位置）。 */
    val onDismissed: () -> Unit = {},
)

private val viewerDate = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.SIMPLIFIED_CHINESE)

private val TOP_BAR_HEIGHT = 60.dp

/** 底部日期区高度（日期文本 + 24dp 余量）；用于底部渐变蒙层与双击命中区，不再裁剪照片视口。 */
private val DATE_AREA_HEIGHT = 72.dp

/** 顶部 / 底部悬浮 UI 的渐变蒙层向照片里多淡出的距离。 */
private val TOP_SCRIM_EXTRA = 44.dp
private val BOTTOM_SCRIM_EXTRA = 40.dp

/** 放大后拖到图片边缘，继续同向拖过这个距离就翻到相邻一张。 */
private const val EDGE_FLIP_DP = 72f

/** 解码上限：存储的图片最长边最多 2048，这里留足余量；超长旧图才降采样，避免 OOM。 */
private const val MAX_DECODE_EDGE = 3072

// ---------------------------------------------------------------------------
// 图片解码：查看器不用 Coil 的布局图片，而是自己持有解码后的 ImageBitmap。
// 这样加载态 / 失败重试 / hero 的矩阵过渡用的是同一张位图，不会有第二次解码的闪动。
// ---------------------------------------------------------------------------

internal sealed interface ViewerImageState {
    data object Loading : ViewerImageState
    data class Ready(val image: ImageBitmap, val width: Int, val height: Int) : ViewerImageState
    data object Failed : ViewerImageState
}

private object ViewerImageDecoder {
    suspend fun decode(context: Context, photo: ViewerPhoto): ViewerImageState =
        withContext(Dispatchers.IO) {
            val file = File(context.filesDir, photo.relPath)
            if (!file.isFile) return@withContext ViewerImageState.Failed
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                val longest = max(bounds.outWidth, bounds.outHeight)
                if (longest > MAX_DECODE_EDGE) {
                    while (longest / sample > MAX_DECODE_EDGE) sample *= 2
                }
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                val bitmap = BitmapFactory.decodeFile(file.absolutePath, options)
                    ?: error("decode failed")
                ViewerImageState.Ready(bitmap.asImageBitmap(), bitmap.width, bitmap.height)
            }.getOrElse { ViewerImageState.Failed }
        }
}

private fun viewerImageSize(state: ViewerImageState?, photo: ViewerPhoto): IntSize {
    if (state is ViewerImageState.Ready) return IntSize(state.width, state.height)
    val w = photo.width ?: 0
    val h = photo.height ?: 0
    return if (w > 0 && h > 0) IntSize(w, h) else IntSize(0, 0)
}

// ---------------------------------------------------------------------------
// 缩放控制器：把 PhotoZoom 的纯数学接到 Compose Animatable 上。
// 双指 / 拖动的事件里直接 snapTo（跟手），双击与复位走弹簧动画。
// ---------------------------------------------------------------------------

@Stable
private class ViewerZoomController(private val animationsEnabled: Boolean) {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    private var animationJob: Job? = null

    val isZoomed: Boolean get() = scale > 1.01f

    fun currentState(): ZoomState = ZoomState(scale = scale, offsetX = offset.x, offsetY = offset.y)

    private fun applyValues(scale: Float, offset: Offset) {
        this.scale = scale
        this.offset = offset
    }

    /**
     * 手势 / 翻页复位时立即生效并取消进行中的缩放动画。
     * 注意：awaitEachGesture 的受限挂起作用域里不能直接调 Animatable 的 suspend 方法，
     * 所以跟手更新走这个普通函数；动画由 [animateTo] 在外部 scope 里驱动。
     */
    fun setState(state: ZoomState) {
        animationJob?.cancel()
        animationJob = null
        applyValues(state.scale, Offset(state.offsetX, state.offsetY))
    }

    fun snapReset() = setState(ZoomState())

    fun refit(viewport: ZoomSize, image: ZoomSize) {
        setState(PhotoZoom.refit(currentState(), viewport, image))
    }

    /** 双击：1× → 2×（以点击处为锚点）；任意放大态 → 1×。 */
    fun doubleTap(tap: ZoomPoint, viewport: ZoomSize, image: ZoomSize, scope: CoroutineScope) {
        val target = PhotoZoom.doubleTapTarget(currentState(), tap, viewport, image)
        animateTo(target, scope)
    }

    fun animateTo(target: ZoomState, scope: CoroutineScope) {
        animationJob?.cancel()
        val start = currentState()
        if (!animationsEnabled || start == target) {
            animationJob = null
            applyValues(target.scale, Offset(target.offsetX, target.offsetY))
            return
        }
        animationJob = scope.launch {
            animateValues(start, target)
        }
    }

    private suspend fun animateValues(start: ZoomState, target: ZoomState) {
        val progress = Animatable(0f)
        progress.animateTo(1f, zoomSpring) {
            val p = value
            applyValues(
                scale = start.scale + (target.scale - start.scale) * p,
                offset = Offset(
                    start.offsetX + (target.offsetX - start.offsetX) * p,
                    start.offsetY + (target.offsetY - start.offsetY) * p,
                ),
            )
        }
    }

    /** 关闭前把缩放复位到 1× 并等待动画结束，再开始 hero 退场。 */
    suspend fun animateResetAndWait() {
        animationJob?.cancel()
        animationJob = null
        val start = currentState()
        if (!animationsEnabled || start == ZoomState()) {
            applyValues(1f, Offset.Zero)
            return
        }
        animateValues(start, ZoomState())
    }

    private companion object {
        val zoomSpring = spring<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        )
    }
}

// ---------------------------------------------------------------------------
// 全屏浮层
// ---------------------------------------------------------------------------

/**
 * 全屏照片查看器（同一窗口内的覆盖层，不再是跨窗口 Dialog）。
 *
 * - 常规态：主题背景；状态栏下 60dp 工具栏（× / 页码 / 打开记录 / 分享）+ 中间全宽照片 + 底部日期；
 * - 沉浸态：单击隐藏 App UI 与系统栏，背景纯黑、照片铺满整屏；再单击恢复；
 * - 双击 1×↔2×（点击处为锚点，放大态一律回 1×）；双指 1×–6×；放大后可平移、到边续拉翻页；
 * - 首尾帧从缩略图位置 hero 进出；关闭时飞回当前正在看的那张缩略图。
 */
@Composable
fun PhotoViewerOverlay(
    request: PhotoViewerRequest,
    onDismiss: () -> Unit,
) {
    val photos = request.photos
    if (photos.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }

    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val animations = rememberAnimationsEnabled()
    val darkTheme = LocalAppDarkTheme.current
    val time = remember { LocalTime.system() }
    val scope = rememberCoroutineScope()

    val start = request.startIndex.coerceIn(0, photos.lastIndex)
    val startPhoto = photos[start]
    val pagerState = rememberPagerState(initialPage = start, pageCount = { photos.size })
    val zoom = remember { ViewerZoomController(animations) }

    val activity = remember(context) { context.findActivity() }
    val window = activity?.window
    val insetsController = remember(window, view) {
        if (window == null) {
            null
        } else {
            WindowCompat.getInsetsController(window, view).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    fun applySystemBars(show: Boolean) {
        val controller = insetsController ?: return
        if (show) {
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    // 系统栏尺寸：隐藏后 WindowInsets 会归零，所以只在看到非零值时更新，布局用「最后一次可见」的值。
    val liveStatusTop = WindowInsets.statusBars.getTop(density)
    val liveNavBottom = WindowInsets.navigationBars.getBottom(density)
    var safeStatusTopPx by remember { mutableIntStateOf(liveStatusTop) }
    var safeNavBottomPx by remember { mutableIntStateOf(liveNavBottom) }
    LaunchedEffect(liveStatusTop, liveNavBottom) {
        if (liveStatusTop > 0) safeStatusTopPx = liveStatusTop
        if (liveNavBottom > 0) safeNavBottomPx = liveNavBottom
    }

    var immersive by remember { mutableStateOf(false) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    val themeBackground = MaterialTheme.colorScheme.background
    val topBarPx = with(density) { TOP_BAR_HEIGHT.toPx() }
    val dateAreaPx = with(density) { DATE_AREA_HEIGHT.toPx() }
    // 照片视口永远是整屏：常规态 / 沉浸态只切换上层 UI 与背景色，照片不 re-fit、不位移。
    // 这样单击切换不会出现缩放 / 抖动，也保证两种状态「一样贴边」（与参考的相册查看器一致）。
    val background by animateColorAsState(
        targetValue = if (immersive) Color.Black else themeBackground,
        animationSpec = tween(240),
        label = "viewerBackground",
    )
    val chromeBase by animateFloatAsState(
        targetValue = if (immersive) 0f else 1f,
        animationSpec = tween(220),
        label = "viewerChrome",
    )

    // ---- 图片缓存：当前页 ±1 预取；其余淘汰 ----
    val imageStates = remember { mutableStateMapOf<String, ViewerImageState>() }

    fun loadImage(photo: ViewerPhoto) {
        val existing = imageStates[photo.id]
        if (existing is ViewerImageState.Ready || existing is ViewerImageState.Loading) return
        imageStates[photo.id] = ViewerImageState.Loading
        scope.launch {
            imageStates[photo.id] = ViewerImageDecoder.decode(context, photo)
        }
    }

    LaunchedEffect(pagerState.currentPage) {
        val center = pagerState.currentPage.coerceIn(0, photos.lastIndex)
        for (i in (center - 1)..(center + 1)) {
            if (i in photos.indices) loadImage(photos[i])
        }
        val keep = buildSet {
            for (i in (center - 1)..(center + 1)) {
                if (i in photos.indices) add(photos[i].id)
            }
        }
        imageStates.keys.filter { it !in keep }.forEach { imageStates.remove(it) }
    }

    fun imageSizeFor(photo: ViewerPhoto): IntSize = viewerImageSize(imageStates[photo.id], photo)

    fun screenRectFor(photo: ViewerPhoto, viewport: IntSize): Rect? {
        if (viewport.width <= 0 || viewport.height <= 0) return null
        val intrinsic = imageSizeFor(photo)
        val imgW = if (intrinsic.width > 0 && intrinsic.height > 0) intrinsic.width else viewport.width
        val imgH = if (intrinsic.width > 0 && intrinsic.height > 0) intrinsic.height else viewport.height
        val r = PhotoZoom.fitRect(
            ZoomSize(viewport.width.toFloat(), viewport.height.toFloat()),
            ZoomSize(imgW.toFloat(), imgH.toFloat()),
        )
        if (r.width <= 0f || r.height <= 0f) return null
        return Rect(r.left, r.top, r.right, r.bottom)
    }

    // ---- 进入 / 离开动画状态 ----
    val startSource = remember(request) {
        request.sourceBounds(startPhoto.id)?.takeIf { it.width > 1f && it.height > 1f }
    }
    val enterProgress = remember { Animatable(if (animations) 0f else 1f) }
    var enterDone by remember { mutableStateOf(!animations) }

    val closingState = remember { mutableStateOf(false) }
    val closeProgress = remember { Animatable(0f) }
    val closingPhotoState = remember { mutableStateOf<ViewerPhoto?>(null) }
    val closeFromState = remember { mutableStateOf<Rect?>(null) }
    val closeToState = remember { mutableStateOf<Rect?>(null) }

    val startState = imageStates[startPhoto.id]
    val enterTargetRect = if (
        viewportSize.width > 0 && viewportSize.height > 0 && startState is ViewerImageState.Ready
    ) {
        screenRectFor(startPhoto, viewportSize)
    } else {
        null
    }

    LaunchedEffect(animations, enterDone, viewportSize, startState) {
        if (!animations || enterDone) return@LaunchedEffect
        if (viewportSize.width <= 0 || viewportSize.height <= 0) return@LaunchedEffect
        if (startSource != null && startState !is ViewerImageState.Ready && startState !is ViewerImageState.Failed) {
            // 首图还没解码完：先保持底层页面可见，解码好后从缩略图位置 hero 放大；解码失败则淡入错误态。
            return@LaunchedEffect
        }
        val hero = startSource != null && startState is ViewerImageState.Ready
        enterProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = if (hero) 320 else 260, easing = FastOutSlowInEasing),
        )
        enterDone = true
    }

    val interactive = enterDone && !closingState.value

    // 视口尺寸变化（切换沉浸态、旋转）后重新夹紧缩放状态。
    LaunchedEffect(viewportSize) {
        if (viewportSize.width <= 0 || viewportSize.height <= 0) return@LaunchedEffect
        val photo = photos[pagerState.currentPage.coerceIn(0, photos.lastIndex)]
        val intrinsic = imageSizeFor(photo).let {
            if (it.width > 0 && it.height > 0) it else viewportSize
        }
        zoom.refit(
            ZoomSize(viewportSize.width.toFloat(), viewportSize.height.toFloat()),
            ZoomSize(intrinsic.width.toFloat(), intrinsic.height.toFloat()),
        )
    }

    // 翻页落定后通知相册 / 记录详情把当前缩略图滚到可见；首帧不回调（点开的缩略图本来就可见，
    // 也避免在 hero 起始帧挪动缩略图）。
    LaunchedEffect(pagerState) {
        var first = true
        snapshotFlow { pagerState.settledPage }.collect { page ->
            zoom.snapReset()
            if (first) {
                first = false
            } else {
                request.onPageSettled(page)
            }
        }
    }

    fun closeViewer() {
        if (closingState.value || !enterDone) return
        closingState.value = true
        scope.launch {
            // 沉浸态关闭：先把系统栏还给底层页面；浮层仍停在原布局里做 hero 退出。
            applySystemBars(true)
            if (zoom.isZoomed) zoom.animateResetAndWait()
            val index = pagerState.currentPage.coerceIn(0, photos.lastIndex)
            val photo = photos[index]
            closingPhotoState.value = photo
            val state = imageStates[photo.id]
            val source = request.sourceBounds(photo.id)?.takeIf { it.width > 1f && it.height > 1f }
            val from = screenRectFor(photo, viewportSize)
            if (animations && source != null && from != null && state is ViewerImageState.Ready) {
                closeFromState.value = from
                closeToState.value = source
                closeProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(300, easing = FastOutSlowInEasing),
                )
            } else {
                closeProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = if (animations) 200 else 0),
                )
            }
            request.onDismissed()
            onDismiss()
        }
    }

    BackHandler {
        if (interactive) closeViewer()
    }

    LaunchedEffect(immersive, darkTheme) {
        applySystemBars(show = !immersive)
    }

    DisposableEffect(insetsController) {
        onDispose {
            applySystemBars(true)
        }
    }

    val closingPhoto = closingPhotoState.value
    val closingImage = closingPhoto?.let { imageStates[it.id] as? ViewerImageState.Ready }
    val closingFrom = closeFromState.value
    val closingTo = closeToState.value
    val closingHasHero = closingState.value && closingImage != null && closingFrom != null && closingTo != null

    val pageLayerAlpha = when {
        closingState.value -> if (closingHasHero) 0f else 1f - closeProgress.value
        enterDone -> 1f
        animations && startSource != null ->
            if (startState is ViewerImageState.Failed) enterProgress.value else 0f
        else -> enterProgress.value
    }
    val bgLayerAlpha = when {
        closingState.value -> 1f - closeProgress.value
        !enterDone && animations -> enterProgress.value
        else -> 1f
    }
    val chromeAlpha = chromeBase *
        (if (!enterDone && animations) enterProgress.value else 1f) *
        (if (closingState.value) 1f - closeProgress.value else 1f)
    val showChrome = !immersive || chromeBase > 0.001f

    val shareCurrentPhoto: () -> Unit = {
        val photo = photos[pagerState.currentPage.coerceIn(0, photos.lastIndex)]
        runCatching {
            val file = File(context.filesDir, photo.relPath)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "分享照片"))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(interactive) {
                if (!interactive) return@pointerInput
                detectTapGestures(
                    onTap = {
                        // 与双击消歧：有 onDoubleTap 时，单击要等系统的双击判定窗口（约 300ms）才回调。
                        immersive = !immersive
                    },
                    onDoubleTap = { position ->
                        val photo = photos[pagerState.currentPage.coerceIn(0, photos.lastIndex)]
                        val vp = viewportSize
                        if (vp.width > 0 && vp.height > 0) {
                            val intrinsic = imageSizeFor(photo).let {
                                if (it.width > 0 && it.height > 0) it else vp
                            }
                            // 常规态双击只认照片可见区（工具栏下方到日期区上方）；沉浸态整屏都是照片。
                            // 工具条 / 日期区空白处的单击仍可显隐 UI。
                            val topLimit = if (immersive) 0f else safeStatusTopPx + topBarPx
                            val bottomLimit = if (immersive) vp.height.toFloat() else vp.height - safeNavBottomPx - dateAreaPx
                            if (position.y in topLimit..bottomLimit) {
                                zoom.doubleTap(
                                    tap = ZoomPoint(position.x, position.y),
                                    viewport = ZoomSize(vp.width.toFloat(), vp.height.toFloat()),
                                    image = ZoomSize(intrinsic.width.toFloat(), intrinsic.height.toFloat()),
                                    scope = scope,
                                )
                            }
                        }
                    },
                )
            },
    ) {
        // 背景层：常规态 = 主题背景；沉浸态 = 纯黑；进出场时整层淡出，露出底层页面。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = bgLayerAlpha }
                .background(background),
        )

        // 照片视口：两种状态都铺满整屏，Fit 始终相对整屏计算。
        // 常规态的工具栏 / 日期只是悬浮在照片上层的 UI，不改变照片的位置或大小 → 单击切换无抖动。
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { viewportSize = it }
                .graphicsLayer { alpha = pageLayerAlpha },
            userScrollEnabled = interactive && !zoom.isZoomed,
            beyondViewportPageCount = 1,
            key = { photos[it].id },
        ) { page ->
            val photo = photos[page]
            val state = imageStates[photo.id]
            val intrinsic = viewerImageSize(state, photo).let {
                if (it.width > 0 && it.height > 0) it else viewportSize
            }
            ViewerPage(
                photo = photo,
                page = page,
                pagerState = pagerState,
                zoom = zoom,
                viewportSize = viewportSize,
                imageState = state,
                imageSize = intrinsic,
                onRetry = ::loadImage,
                interactive = interactive,
                immersive = immersive,
            )
        }

        // hero 层画在 UI 层下面：飞行中的照片不会盖住悬浮工具栏 / 蒙层。
        // hero 进场：缩略图矩形 → 整屏 fit 照片矩形（crop 覆盖 → fit 完整显示，连续矩阵插值）。
        if (
            !enterDone && animations && startSource != null &&
            startState is ViewerImageState.Ready && enterTargetRect != null
        ) {
            HeroPhotoLayer(
                image = startState.image,
                imageWidth = startState.width,
                imageHeight = startState.height,
                from = startSource,
                to = enterTargetRect,
                fromCornerPx = request.sourceCornerPx,
                toCornerPx = 0f,
                progress = enterProgress.value,
            )
        }

        // hero 退场：当前正在看的这张 → 它的缩略图（相册会自动把该缩略图滚到视口内）。
        if (closingState.value && closingImage != null && closingFrom != null && closingTo != null) {
            HeroPhotoLayer(
                image = closingImage.image,
                imageWidth = closingImage.width,
                imageHeight = closingImage.height,
                from = closingFrom,
                to = closingTo,
                fromCornerPx = 0f,
                toCornerPx = request.sourceCornerPx,
                progress = closeProgress.value,
            )
        }

        if (showChrome) {
            // 顶部悬浮层：主题色渐变蒙层 + 工具栏，盖在照片上面一层（不占照片布局）。
            // 顶部保持主题底色（状态栏图标可读），向下淡出，像参考图那样让照片从 UI 下方透出来。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(with(density) { safeStatusTopPx.toDp() } + TOP_BAR_HEIGHT + TOP_SCRIM_EXTRA)
                    .graphicsLayer { alpha = chromeAlpha }
                    .background(
                        Brush.verticalGradient(
                            0f to themeBackground,
                            0.45f to themeBackground,
                            0.72f to themeBackground.copy(alpha = 0.62f),
                            1f to themeBackground.copy(alpha = 0f),
                        )
                    ),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = with(density) { safeStatusTopPx.toDp() })
                    .height(TOP_BAR_HEIGHT)
                    .padding(horizontal = 12.dp)
                    .graphicsLayer { alpha = chromeAlpha },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val contentColor = MaterialTheme.colorScheme.onBackground
                IconButton(onClick = { closeViewer() }) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = contentColor,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "${pagerState.currentPage + 1} / ${photos.size}",
                    color = contentColor,
                    style = MaterialTheme.typography.titleMediumEmphasized,
                )
                Spacer(Modifier.weight(1f))
                if (request.showRecordButton && request.onOpenRecord != null) {
                    IconButton(onClick = {
                        val photo = photos[pagerState.currentPage.coerceIn(0, photos.lastIndex)]
                        request.onDismissed()
                        onDismiss()
                        request.onOpenRecord.invoke(photo.recordId)
                    }) {
                        Icon(
                            imageVector = Icons.Outlined.CalendarMonth,
                            contentDescription = "打开记录",
                            tint = contentColor,
                        )
                    }
                }
                IconButton(onClick = shareCurrentPhoto) {
                    Icon(
                        imageVector = Icons.Filled.Share,
                        contentDescription = "分享",
                        tint = contentColor,
                    )
                }
            }

            val currentPhoto = photos[pagerState.currentPage.coerceIn(0, photos.lastIndex)]
            // 底部悬浮层：渐变托底 + 日期；照片延伸到最底也不会糊掉日期文字。
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(
                        with(density) { safeNavBottomPx.toDp() } + DATE_AREA_HEIGHT + BOTTOM_SCRIM_EXTRA,
                    )
                    .graphicsLayer { alpha = chromeAlpha }
                    .background(
                        Brush.verticalGradient(
                            0f to themeBackground.copy(alpha = 0f),
                            0.32f to themeBackground.copy(alpha = 0.45f),
                            0.58f to themeBackground.copy(alpha = 0.92f),
                            1f to themeBackground,
                        )
                    ),
            )
            Text(
                text = viewerDate.format(time.localDate(currentPhoto.timestamp)),
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(
                        start = 20.dp,
                        bottom = with(density) { safeNavBottomPx.toDp() } + 24.dp,
                    )
                    .graphicsLayer { alpha = chromeAlpha },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 单页：照片 + 缩放 / 拖动 / 边缘续拉手势
// ---------------------------------------------------------------------------

@Composable
private fun ViewerPage(
    photo: ViewerPhoto,
    page: Int,
    pagerState: PagerState,
    zoom: ViewerZoomController,
    viewportSize: IntSize,
    imageState: ViewerImageState?,
    imageSize: IntSize,
    onRetry: (ViewerPhoto) -> Unit,
    interactive: Boolean,
    immersive: Boolean,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val state = imageState ?: ViewerImageState.Loading
    val loaded = state is ViewerImageState.Ready
    val imageAlpha by animateFloatAsState(
        targetValue = if (loaded) 1f else 0f,
        animationSpec = tween(200),
        label = "viewerImageAlpha",
    )
    val placeholderColor = if (immersive) Color(0xFF181818) else MaterialTheme.colorScheme.surfaceContainerHigh
    val contentColor = if (immersive) Color.White else MaterialTheme.colorScheme.onSurface
    val fit = remember(viewportSize, imageSize) {
        if (viewportSize.width > 0 && viewportSize.height > 0) {
            PhotoZoom.fitRect(
                ZoomSize(viewportSize.width.toFloat(), viewportSize.height.toFloat()),
                ZoomSize(imageSize.width.toFloat(), imageSize.height.toFloat()),
            )
        } else {
            null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                    .absoluteValue.coerceIn(0f, 1f)
                val s = 1f - 0.06f * pageOffset
                scaleX = s
                scaleY = s
                alpha = 1f - 0.35f * pageOffset
            }
            .pointerInput(photo.id, viewportSize, imageSize, interactive) {
                if (
                    !interactive || viewportSize.width <= 0 || viewportSize.height <= 0 ||
                    imageSize.width <= 0 || imageSize.height <= 0
                ) {
                    return@pointerInput
                }
                val viewport = ZoomSize(viewportSize.width.toFloat(), viewportSize.height.toFloat())
                val image = ZoomSize(imageSize.width.toFloat(), imageSize.height.toFloat())
                val threshold = EDGE_FLIP_DP.dp.toPx()

                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var event = awaitPointerEvent()
                    var overshoot = 0f
                    var flipped = false
                    while (!flipped && event.changes.any { it.pressed }) {
                        val pointers = event.changes.count { it.pressed }
                        val pan = event.calculatePan()
                        if (pointers > 1) {
                            // 双指捏合：跟手缩放 + 平移，锚点 = 上一帧质心（再叠加质心位移 pan）。
                            val factor = event.calculateZoom()
                            val previousCentroid = event.calculateCentroid(useCurrent = false)
                            val next = PhotoZoom.transformByZoom(
                                state = zoom.currentState(),
                                zoom = factor,
                                pan = ZoomPoint(pan.x, pan.y),
                                centroid = ZoomPoint(previousCentroid.x, previousCentroid.y),
                                viewport = viewport,
                                image = image,
                            )
                            zoom.setState(next)
                            overshoot = 0f
                            event.changes.forEach { it.consume() }
                        } else if (zoom.isZoomed) {
                            if (pan != Offset.Zero) {
                                val result = PhotoZoom.pan(
                                    state = zoom.currentState(),
                                    delta = ZoomPoint(pan.x, pan.y),
                                    viewport = viewport,
                                    image = image,
                                )
                                zoom.setState(result.state)
                                val over = result.overshootX
                                overshoot = when {
                                    over == 0f -> 0f
                                    overshoot != 0f && (overshoot > 0f) != (over > 0f) -> over
                                    else -> overshoot + over
                                }
                                // 负 overshoot = 继续往左拖，想翻下一张；正 = 想翻上一张。
                                val direction = when {
                                    overshoot <= -threshold -> 1
                                    overshoot >= threshold -> -1
                                    else -> 0
                                }
                                if (direction != 0) {
                                    val target = pagerState.currentPage + direction
                                    if (target in 0 until pagerState.pageCount) {
                                        event.changes.forEach { it.consume() }
                                        flipped = true
                                        overshoot = 0f
                                        scope.launch {
                                            zoom.snapReset()
                                            pagerState.animateScrollToPage(target)
                                        }
                                        break
                                    }
                                }
                                event.changes.forEach { it.consume() }
                            }
                        }
                        event = awaitPointerEvent()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // 缩放层：1× 时就是 ContentScale.Fit；放大后围绕视口中心缩放并叠加平移。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = zoom.scale
                    scaleX = s
                    scaleY = s
                    translationX = zoom.offset.x
                    translationY = zoom.offset.y
                },
        ) {
            if (fit != null && (!loaded || imageAlpha < 1f)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(
                            width = with(density) { fit.width.toDp() },
                            height = with(density) { fit.height.toDp() },
                        )
                        .background(placeholderColor),
                )
            }
            if (state is ViewerImageState.Ready) {
                Image(
                    bitmap = state.image,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(imageAlpha),
                )
            }
        }

        if (!loaded && state !is ViewerImageState.Failed) {
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                color = if (immersive) Color.White.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant,
                strokeWidth = 2.dp,
            )
        }

        if (state is ViewerImageState.Failed) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.photo_load_failed),
                    color = contentColor,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { onRetry(photo) }) {
                    Text(
                        text = stringResource(R.string.action_retry),
                        color = contentColor,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// hero 层：一张位图从 from 矩形（cover 裁切）连续过渡到 to 矩形（fit 完整显示）
// ---------------------------------------------------------------------------

@Composable
private fun HeroPhotoLayer(
    image: ImageBitmap,
    imageWidth: Int,
    imageHeight: Int,
    from: Rect,
    to: Rect,
    fromCornerPx: Float,
    toCornerPx: Float,
    progress: Float,
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        if (imageWidth <= 0 || imageHeight <= 0) return@Canvas
        val p = progress.coerceIn(0f, 1f)
        val rect = lerpRect(from, to, p)
        if (rect.width <= 0f || rect.height <= 0f) return@Canvas

        val corner = (fromCornerPx + (toCornerPx - fromCornerPx) * p).coerceAtLeast(0f)
        // 起始帧 = 缩略图的 cover 裁切；结束帧 = 查看器里的 fit 完整显示；中间线性插值矩阵。
        val startScale = max(from.width / imageWidth, from.height / imageHeight)
        val endScale = min(to.width / imageWidth, to.height / imageHeight)
        val scale = startScale + (endScale - startScale) * p
        val fromCenterX = from.left + from.width / 2f
        val fromCenterY = from.top + from.height / 2f
        val toCenterX = to.left + to.width / 2f
        val toCenterY = to.top + to.height / 2f
        val centerX = fromCenterX + (toCenterX - fromCenterX) * p
        val centerY = fromCenterY + (toCenterY - fromCenterY) * p
        val drawW = (imageWidth * scale).coerceAtLeast(1f)
        val drawH = (imageHeight * scale).coerceAtLeast(1f)
        val left = centerX - drawW / 2f
        val top = centerY - drawH / 2f

        val clip = Path().apply {
            addRoundRect(
                RoundRect(rect, CornerRadius(corner, corner)),
            )
        }
        clipPath(clip) {
            drawImage(
                image = image,
                dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                dstSize = IntSize(
                    drawW.roundToInt().coerceAtLeast(1),
                    drawH.roundToInt().coerceAtLeast(1),
                ),
                filterQuality = FilterQuality.High,
            )
        }
    }
}

private fun lerpRect(from: Rect, to: Rect, p: Float): Rect = Rect(
    left = from.left + (to.left - from.left) * p,
    top = from.top + (to.top - from.top) * p,
    right = from.right + (to.right - from.right) * p,
    bottom = from.bottom + (to.bottom - from.bottom) * p,
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
