package com.mysecret.intimatetracker.domain

import kotlin.math.min

/**
 * 全屏照片查看器的缩放状态。
 *
 * 坐标单位是像素，原点在视口左上角；[offsetX] / [offsetY] 是照片相对居中位置的平移量。
 * 设视口中心 c = (w/2, h/2)，缩放倍率 s = [scale]：1× 时照片按 ContentScale.Fit 居中
 * （矩形见 [PhotoZoom.fitRect]）；放大到 s 后，1× 视口坐标中的点 p 映射到
 *
 *     c + offset + (p - c) * s
 *
 * 即缩放以视口中心为不动点，再叠加平移量。
 */
data class ZoomState(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
)

/** 视口或照片的像素尺寸；任一维非正或非有限即视为无效。 */
data class ZoomSize(
    val width: Float,
    val height: Float,
)

/** 视口坐标中的一点（像素，原点视口左上角）。 */
data class ZoomPoint(
    val x: Float,
    val y: Float,
)

/** 1× 时按 ContentScale.Fit 居中后的照片矩形（视口坐标，像素）。 */
data class ZoomRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * [PhotoZoom.pan] 的结果：[state] 是夹紧后的状态，[overshootX] / [overshootY] 是越界量
 * （原始偏移 - 夹紧后偏移）。
 *
 * X 为负表示用户把照片继续向左拉过边界（想切下一张），为正表示向右拉过边界（想切上一张）；
 * Y 同理（负 = 向上，正 = 向下）。是否据此翻页 / 关闭由调用方决定。
 */
data class ZoomPanResult(
    val state: ZoomState,
    val overshootX: Float,
    val overshootY: Float,
)

/**
 * 全屏照片查看器的缩放 / 双击 / 平移纯数学（只依赖 kotlin 标准库，无 Android / Compose 依赖）。
 *
 * 约定：
 * - 坐标单位像素，原点视口左上角；视口中心 c = (w/2, h/2)。
 * - 1× 时照片按 ContentScale.Fit 居中，范围即 [fitRect]；倍率 s、偏移 offset 下，
 *   1× 视口坐标中的点 p 映射到 `c + offset + (p - c) * s`（等价于 Compose `graphicsLayer`
 *   以视口中心缩放整层）。
 * - 平移夹紧：设 1× 适配矩形宽高为 fw / fh，缩放后宽高为 fw*s / fh*s。
 *   - fw*s > w：offsetX ∈ [-(fw*s - w)/2, +(fw*s - w)/2]。照片可拖到左 / 右边缘贴住视口边缘，
 *     但不能往里露出缝隙（正偏移把照片往右推，最大时左边缘贴住视口左边缘；负偏移反之）；
 *   - fw*s <= w：该轴居中，offsetX = 0（照片比视口窄时不会被拖到一边）；
 *   - Y 轴同理；1× 时两轴允许范围都是 0（偏移恒为 0）。
 * - 无效输入（NaN / 无穷 / 非正尺寸）不抛异常、不返回 NaN：无效图片尺寸回退为整视口；
 *   无效视口按空视口处理（偏移归零）；[clamp] 把 ±∞ 偏移夹到同号边界，其余操作把非有限
 *   平移 / 锚点 / 拖动量按 0 处理；非有限倍率按各自的回退规则处理（见各函数说明）。
 */
object PhotoZoom {
    /** 最小倍率（1×：整张照片适配视口）。 */
    const val MIN_SCALE = 1f

    /** 最大倍率。 */
    const val MAX_SCALE = 6f

    /** 双击放大到的倍率。 */
    const val DOUBLE_TAP_SCALE = 2f

    /** 「已放大」阈值：严格大于 1.01× 才算已放大（[isZoomed] 与双击复位共用）。 */
    private const val ZOOMED_THRESHOLD = 1.01f

    /**
     * 1× 时照片在视口中的 ContentScale.Fit 居中矩形。
     *
     * 图片尺寸无效（任一维 <= 0 或非有限）时回退为整个视口；视口尺寸无效时返回空矩形
     * (0, 0, 0, 0)。结果恒为有限值，且照片在两条轴上至少有一条恰好贴满视口。
     */
    fun fitRect(viewport: ZoomSize, image: ZoomSize): ZoomRect {
        if (!viewport.isValid()) return ZoomRect(0f, 0f, 0f, 0f)
        if (!image.isValid()) return ZoomRect(0f, 0f, viewport.width, viewport.height)
        val vw = viewport.width.toDouble()
        val vh = viewport.height.toDouble()
        val iw = image.width.toDouble()
        val ih = image.height.toDouble()
        val fit = min(vw / iw, vh / ih)
        // 用 Double 计算再收紧到视口，避免极端长宽比下 Float 舍入把矩形推出视口。
        val width = min(iw * fit, vw)
        val height = min(ih * fit, vh)
        val left = (vw - width) / 2.0
        val top = (vh - height) / 2.0
        return ZoomRect(
            left = left.toFloat(),
            top = top.toFloat(),
            right = (left + width).toFloat(),
            bottom = (top + height).toFloat(),
        )
    }

    /**
     * 把状态夹到合法范围。
     *
     * - 倍率夹到 [MIN_SCALE]..[MAX_SCALE]；NaN 回退到 1×，±∞ 夹到对应边界；
     * - 偏移按「缩放后的照片不露出视口」夹紧；缩放后比视口窄（或等宽）的轴居中（offset = 0）；
     * - 夹紧后为 1× 时偏移恒为 0；
     * - 视口无效时保留夹紧后的倍率、偏移归零；偏移 NaN 归零，±∞ 夹到同号边界。
     *
     * 结果所有字段均为有限值，并满足 [transformByZoom] / [pan] / [doubleTapTarget] / [refit]
     * 所依赖的边界不变量。
     */
    fun clamp(state: ZoomState, viewport: ZoomSize, image: ZoomSize): ZoomState =
        clampTo(state, viewport, image, MIN_SCALE, MAX_SCALE)

    /**
     * 处理一次双指缩放 / 拖动事件（Compose `calculateZoom` + `calculatePan` + `calculateCentroid`）。
     *
     * - 倍率：`newScale = state.scale * zoom` 夹到 [minScale]..[maxScale]；
     *   [zoom] 为 NaN 时按 1（不缩放）处理；0 / 负数按乘积夹到 minScale，±∞ 夹到上 / 下界；
     * - 锚点：取当前位于 [centroid] 下的内容点（以视口中心为原点的居中坐标）
     *   `p = (centroid - center - state.offset) / state.scale`；
     * - 新偏移：`newOffset = centroid + pan - center - p * newScale`，
     *   使内容点 p 在缩放并跟随 [pan] 移动后仍位于 `centroid + pan` 下；
     * - 最后按新倍率做边缘夹紧：被夹紧时锚点不再保持，但照片不会拖出视口。
     *
     * [minScale] / [maxScale] 允许调用方自定义倍率范围（非正或非有限值回退到默认边界，
     * 上下界传反时自动对调）。[pan] / [centroid] 的非有限分量及状态里非有限的平移量按 0 处理；
     * 状态倍率非正或非有限时按 1× 计算锚点。视口无效时返回夹紧后的倍率与零偏移。
     */
    fun transformByZoom(
        state: ZoomState,
        zoom: Float,
        pan: ZoomPoint,
        centroid: ZoomPoint,
        viewport: ZoomSize,
        image: ZoomSize,
        minScale: Float = MIN_SCALE,
        maxScale: Float = MAX_SCALE,
    ): ZoomState {
        val (low, high) = scaleBounds(minScale, maxScale)
        val baseScale = finitePositiveOr(state.scale, 1f)
        val factor = if (zoom.isNaN()) 1f else zoom
        val newScale = clampScale(baseScale * factor, low, high)
        if (!viewport.isValid()) return ZoomState(newScale, 0f, 0f)

        val cx = viewport.width / 2f
        val cy = viewport.height / 2f
        val centroidX = finiteOrZero(centroid.x)
        val centroidY = finiteOrZero(centroid.y)
        val panX = finiteOrZero(pan.x)
        val panY = finiteOrZero(pan.y)

        // 锚点 p 以视口中心为原点：p = (centroid - center - offset) / scale。
        val pX = (centroidX - cx - finiteOrZero(state.offsetX)) / baseScale
        val pY = (centroidY - cy - finiteOrZero(state.offsetY)) / baseScale

        // newOffset = centroid + pan - center - p * newScale。
        val newOffsetX = centroidX + panX - cx - pX * newScale
        val newOffsetY = centroidY + panY - cy - pY * newScale
        return clampTo(
            state = ZoomState(newScale, newOffsetX, newOffsetY),
            viewport = viewport,
            image = image,
            minScale = low,
            maxScale = high,
        )
    }

    /**
     * 单指拖动：在 [state] 上叠加 [delta] 后夹紧，并给出越界量。
     *
     * `overshootX = rawOffsetX - clampedOffsetX`：
     * - 负值：用户把照片继续向左拉过边界 → 想切下一张；
     * - 正值：用户把照片继续向右拉过边界 → 想切上一张；
     *
     * `overshootY` 同号规则（负 = 向上拉过边界，正 = 向下）。1× 时两轴允许范围都是 0，
     * 因此任意方向的拖动都会产生同向 overshoot，可用于翻页 / 关闭手势；放大后若某轴仍比
     * 视口窄，该轴同样恒居中，于是该轴上的拖动整段计入 overshoot。
     *
     * 只改变偏移并夹紧倍率（[MIN_SCALE]..[MAX_SCALE]），不会改变缩放倍率本身。
     * 状态偏移与 [delta] 的非有限分量按 0 处理；结果均为有限值。
     */
    fun pan(state: ZoomState, delta: ZoomPoint, viewport: ZoomSize, image: ZoomSize): ZoomPanResult {
        val scale = clampScale(state.scale, MIN_SCALE, MAX_SCALE)
        val rawX = finiteOrZero(state.offsetX).toDouble() + finiteOrZero(delta.x).toDouble()
        val rawY = finiteOrZero(state.offsetY).toDouble() + finiteOrZero(delta.y).toDouble()
        val clamped = clampTo(
            state = ZoomState(
                scale = scale,
                offsetX = rawX.toFloat(),
                offsetY = rawY.toFloat(),
            ),
            viewport = viewport,
            image = image,
            minScale = MIN_SCALE,
            maxScale = MAX_SCALE,
        )
        return ZoomPanResult(
            state = clamped,
            overshootX = toOvershoot(rawX - clamped.offsetX.toDouble()),
            overshootY = toOvershoot(rawY - clamped.offsetY.toDouble()),
        )
    }

    /**
     * 双击后的目标状态。
     *
     * - 当前已放大（`state.scale > 1.01f`，与 [isZoomed] 同阈值）：无论此前是双击的 2×
     *   还是任意捏合倍率（如 3.7×），一律重置为 1× 且偏移归零（`ZoomState()`）；
     * - 当前未放大（1×）：放大到 [DOUBLE_TAP_SCALE]，以 [tap] 处内容为锚点。
     *   设 p = (tap - center - state.offset) / state.scale（以视口中心为原点的内容坐标），
     *   则 `newOffset = tap - center - p * DOUBLE_TAP_SCALE`，最后按 2× 夹紧；
     *   所以点在黑边 / 靠近边缘时偏移会被夹到允许范围（例如仍比视口窄的轴恒居中）。
     *
     * [tap] 的非有限分量与状态里非有限的平移量按 0 处理；无效视口下未放大时返回
     * (2×, 0, 0)，已放大时仍返回 (1×, 0, 0)。
     */
    fun doubleTapTarget(
        state: ZoomState,
        tap: ZoomPoint,
        viewport: ZoomSize,
        image: ZoomSize,
    ): ZoomState {
        if (state.scale > ZOOMED_THRESHOLD) return ZoomState()
        val baseScale = finitePositiveOr(state.scale, 1f)
        if (!viewport.isValid()) return ZoomState(DOUBLE_TAP_SCALE, 0f, 0f)
        val cx = viewport.width / 2f
        val cy = viewport.height / 2f
        val tapX = finiteOrZero(tap.x)
        val tapY = finiteOrZero(tap.y)
        // p 以视口中心为原点：p = (tap - center - offset) / scale。
        val pX = (tapX - cx - finiteOrZero(state.offsetX)) / baseScale
        val pY = (tapY - cy - finiteOrZero(state.offsetY)) / baseScale
        // newOffset = tap - center - p * DOUBLE_TAP_SCALE。
        val newOffsetX = tapX - cx - pX * DOUBLE_TAP_SCALE
        val newOffsetY = tapY - cy - pY * DOUBLE_TAP_SCALE
        return clamp(
            ZoomState(scale = DOUBLE_TAP_SCALE, offsetX = newOffsetX, offsetY = newOffsetY),
            viewport = viewport,
            image = image,
        )
    }

    /** 是否处于放大状态：`scale > 1.01f`（恰好 1.01× 不算；0× 与 NaN 为 false，+∞ 为 true）。 */
    fun isZoomed(state: ZoomState): Boolean = state.scale > ZOOMED_THRESHOLD

    /**
     * 视口 / 图片尺寸变化（旋转、分屏、图片加载完成）后重新夹紧当前状态：等价于 [clamp]。
     * 保留倍率（夹到 [MIN_SCALE]..[MAX_SCALE]），平移量按新尺寸重新夹紧；1× 归零。
     */
    fun refit(state: ZoomState, viewport: ZoomSize, image: ZoomSize): ZoomState =
        clamp(state, viewport, image)

    // ---- 内部实现 ----

    private fun clampTo(
        state: ZoomState,
        viewport: ZoomSize,
        image: ZoomSize,
        minScale: Float,
        maxScale: Float,
    ): ZoomState {
        val (low, high) = scaleBounds(minScale, maxScale)
        val scale = clampScale(state.scale, low, high)
        if (!viewport.isValid()) return ZoomState(scale, 0f, 0f)
        // 1× 恒居中；同时避免 fit 尺寸的浮点尾数在 1× 留出极小的可偏移量。
        if (scale == 1f) return ZoomState(1f, 0f, 0f)
        val fit = fitRect(viewport, image)
        val maxX = maxOffset(viewport.width, fit.width, scale)
        val maxY = maxOffset(viewport.height, fit.height, scale)
        return ZoomState(
            scale = scale,
            offsetX = clampOffset(state.offsetX, maxX),
            offsetY = clampOffset(state.offsetY, maxY),
        )
    }

    /**
     * 单轴允许的最大绝对偏移：缩放后尺寸大于视口时为 `(scaled - viewport) / 2`，
     * 否则为 0（该轴居中）。用 Double 计算，避免极端尺寸下溢出。
     */
    private fun maxOffset(viewportDim: Float, fitDim: Float, scale: Float): Float {
        val raw = (fitDim.toDouble() * scale.toDouble() - viewportDim.toDouble()) / 2.0
        if (!raw.isFinite() || raw <= 0.0) return 0f
        return raw.coerceAtMost(Float.MAX_VALUE.toDouble()).toFloat()
    }

    private fun clampOffset(value: Float, maxAbs: Float): Float {
        if (value.isNaN() || maxAbs <= 0f || !maxAbs.isFinite()) return 0f
        val clamped = value.coerceIn(-maxAbs, maxAbs)
        return if (clamped == 0f) 0f else clamped
    }

    private fun clampScale(scale: Float, low: Float, high: Float): Float =
        if (scale.isNaN()) 1f.coerceIn(low, high) else scale.coerceIn(low, high)

    /** 归一化倍率边界：非正 / 非有限的边界回退到默认值；上下界传反时自动对调。 */
    private fun scaleBounds(minScale: Float, maxScale: Float): Pair<Float, Float> {
        val low = finitePositiveOr(minScale, MIN_SCALE)
        val high = finitePositiveOr(maxScale, MAX_SCALE)
        return if (low <= high) low to high else high to low
    }

    /** 把 Double 越界量收成有限 Float；0 归一化为 +0，避免 -0.0 比较 / 相等陷阱。 */
    private fun toOvershoot(value: Double): Float {
        if (value == 0.0 || value.isNaN()) return 0f
        return value.coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble()).toFloat()
    }

    private fun ZoomSize.isValid(): Boolean =
        width.isFinite() && height.isFinite() && width > 0f && height > 0f

    private fun finiteOrZero(value: Float): Float = if (value.isFinite()) value else 0f

    private fun finitePositiveOr(value: Float, fallback: Float): Float =
        if (value.isFinite() && value > 0f) value else fallback
}
