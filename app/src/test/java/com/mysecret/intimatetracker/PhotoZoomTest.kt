package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.domain.PhotoZoom
import com.mysecret.intimatetracker.domain.ZoomPanResult
import com.mysecret.intimatetracker.domain.ZoomPoint
import com.mysecret.intimatetracker.domain.ZoomRect
import com.mysecret.intimatetracker.domain.ZoomSize
import com.mysecret.intimatetracker.domain.ZoomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 全屏照片查看器缩放纯数学：
 * - 1× 适配矩形（ContentScale.Fit 居中）；
 * - 缩放映射 `c + offset + (p - c) * s`，捏合保持 centroid 下的内容点跟手；
 * - 平移夹紧：放大后边缘贴住视口、不露缝；仍比视口窄的轴居中；1× 偏移恒 0；
 * - 双击 1× → 2× 锚定 tap、已放大（> 1.01×）一律复位；越界量符号（负 = 向左 / 向上，正 = 向右 / 向下）；
 * - 零 / 负 / NaN / 无穷尺寸与极端长宽比不产生 NaN 或异常。
 */
class PhotoZoomTest {

    private val portraitViewport = ZoomSize(400f, 800f)
    private val landscapeViewport = ZoomSize(800f, 400f)
    private val squareViewport = ZoomSize(1000f, 1000f)

    /** 与竖屏视口同比例：1× 恰好铺满 400×800。 */
    private val portraitImage = ZoomSize(400f, 800f)

    /** 方图放进竖屏：1× 适配为 400×400，上下各 200 黑边。 */
    private val squareImage = ZoomSize(1000f, 1000f)

    /** 竖长图放进横屏：1× 适配为 200×400，左右各 300 黑边。 */
    private val tallImage = ZoomSize(1000f, 2000f)

    // ---- fitRect ----

    @Test
    fun fitRect_portraitImageInLandscapeViewport_isLetterboxedHorizontally() {
        val rect = PhotoZoom.fitRect(viewport = landscapeViewport, image = tallImage)

        assertRect(ZoomRect(left = 300f, top = 0f, right = 500f, bottom = 400f), rect)
        assertEquals(200f, rect.width, EPS)
        assertEquals(400f, rect.height, EPS)
        assertEquals("照片应水平居中", 400f, (rect.left + rect.right) / 2f, EPS)
    }

    @Test
    fun fitRect_landscapeImageInPortraitViewport_isLetterboxedVertically() {
        val landscape = PhotoZoom.fitRect(portraitViewport, ZoomSize(2000f, 1000f))
        assertRect(ZoomRect(left = 0f, top = 300f, right = 400f, bottom = 500f), landscape)
        assertEquals(400f, landscape.width, EPS)
        assertEquals(200f, landscape.height, EPS)

        // 方图放进竖屏：400×400，上下各 200 黑边。
        val square = PhotoZoom.fitRect(portraitViewport, squareImage)
        assertRect(ZoomRect(left = 0f, top = 200f, right = 400f, bottom = 600f), square)
        assertEquals("照片应垂直居中", 400f, (square.top + square.bottom) / 2f, EPS)
    }

    @Test
    fun fitRect_squareAndMatchingAspect_coverTheViewportExactly() {
        assertRect(ZoomRect(0f, 0f, 1000f, 1000f), PhotoZoom.fitRect(squareViewport, ZoomSize(500f, 500f)))
        assertRect(ZoomRect(0f, 0f, 400f, 800f), PhotoZoom.fitRect(portraitViewport, portraitImage))
        assertRect(ZoomRect(0f, 0f, 800f, 400f), PhotoZoom.fitRect(landscapeViewport, ZoomSize(1000f, 500f)))
    }

    @Test
    fun fitRect_smallerImage_isScaledUpToFit() {
        assertRect(ZoomRect(0f, 0f, 400f, 800f), PhotoZoom.fitRect(portraitViewport, ZoomSize(100f, 200f)))
        assertRect(ZoomRect(0f, 300f, 400f, 500f), PhotoZoom.fitRect(portraitViewport, ZoomSize(200f, 100f)))
    }

    @Test
    fun fitRect_invalidImage_fallsBackToWholeViewport() {
        val invalidImages = listOf(
            ZoomSize(0f, 0f),
            ZoomSize(0f, 100f),
            ZoomSize(100f, 0f),
            ZoomSize(-1f, 100f),
            ZoomSize(100f, -1f),
            ZoomSize(Float.NaN, 100f),
            ZoomSize(100f, Float.POSITIVE_INFINITY),
        )
        invalidImages.forEach { image ->
            assertRect(
                expected = ZoomRect(0f, 0f, 400f, 800f),
                actual = PhotoZoom.fitRect(portraitViewport, image),
                message = "无效图片 $image 应回退为整视口",
            )
        }
    }

    @Test
    fun fitRect_invalidViewport_returnsEmptyRect() {
        val invalidViewports = listOf(
            ZoomSize(0f, 0f),
            ZoomSize(0f, 800f),
            ZoomSize(400f, 0f),
            ZoomSize(-400f, 800f),
            ZoomSize(400f, -800f),
            ZoomSize(Float.NaN, 800f),
            ZoomSize(400f, Float.POSITIVE_INFINITY),
        )
        invalidViewports.forEach { viewport ->
            val rect = PhotoZoom.fitRect(viewport, portraitImage)
            assertEquals("无效视口 $viewport 应返回空矩形", ZoomRect(0f, 0f, 0f, 0f), rect)
        }
        // 视口与图片都无效时同样是空矩形，而不是回退到 NaN 视口。
        assertEquals(ZoomRect(0f, 0f, 0f, 0f), PhotoZoom.fitRect(ZoomSize(0f, 0f), ZoomSize(0f, 0f)))
    }

    @Test
    fun fitRect_extremeAspectRatios_stayFiniteAndInsideViewport() {
        val wide = PhotoZoom.fitRect(ZoomSize(1080f, 1920f), ZoomSize(1_000_000f, 1f))
        assertFinite(wide, "极扁图")
        assertEquals(1080f, wide.width, EPS)
        assertTrue("极扁图高度应很小但为正: ${wide.height}", wide.height > 0f && wide.height < 0.01f)
        assertEquals(0f, wide.left, EPS)
        assertEquals(1080f, wide.right, EPS)
        assertEquals(960f, wide.top, EPS)
        assertEquals(960f, wide.bottom, EPS)
        assertTrue(
            "极扁图必须完整落在视口内: $wide",
            wide.left >= 0f && wide.right <= 1080f && wide.top >= 0f && wide.bottom <= 1920f,
        )

        val tall = PhotoZoom.fitRect(ZoomSize(1000f, 1000f), ZoomSize(1f, 1_000_000f))
        assertFinite(tall, "极细高图")
        assertEquals(1000f, tall.height, EPS)
        assertTrue("极细高图宽度应很小但为正: ${tall.width}", tall.width > 0f && tall.width < 0.01f)
        assertEquals(0f, tall.top, EPS)
        assertEquals(1000f, tall.bottom, EPS)
        assertEquals(500f, tall.left, EPS)
        assertEquals(500f, tall.right, EPS)
        assertTrue(
            "极细高图必须完整落在视口内: $tall",
            tall.left >= 0f && tall.right <= 1000f && tall.top >= 0f && tall.bottom <= 1000f,
        )
    }

    // ---- clamp ----

    @Test
    fun clamp_atOneX_alwaysCentersWithZeroOffsets() {
        assertEquals(
            ZoomState(1f, 0f, 0f),
            PhotoZoom.clamp(ZoomState(1f, 123f, -456f), portraitViewport, squareImage),
        )
        assertEquals(
            ZoomState(1f, 0f, 0f),
            PhotoZoom.clamp(ZoomState(1f, -9999f, 9999f), landscapeViewport, tallImage),
        )
    }

    @Test
    fun clamp_scaleIsClampedToMinAndMax() {
        val belowMin = PhotoZoom.clamp(ZoomState(0.2f, 30f, 40f), portraitViewport, squareImage)
        assertEquals(ZoomState(1f, 0f, 0f), belowMin)

        val aboveMax = PhotoZoom.clamp(ZoomState(12f, 5000f, -5000f), portraitViewport, squareImage)
        assertZoom(ZoomState(6f, 1000f, -800f), aboveMax)
        assertClamped(aboveMax, portraitViewport, squareImage)
    }

    @Test
    fun clamp_offsetsStopAtScaledPhotoEdges() {
        // 3×：400×400 的方图变为 1200×1200；视口 400×800 → 横向余量 ±400，纵向 ±200。
        val atEdge = PhotoZoom.clamp(ZoomState(3f, 400f, 200f), portraitViewport, squareImage)
        assertZoom(ZoomState(3f, 400f, 200f), atEdge, "恰好贴边应允许")
        val over = PhotoZoom.clamp(ZoomState(3f, 401f, 201f), portraitViewport, squareImage)
        assertZoom(ZoomState(3f, 400f, 200f), over, "越过边界应收紧")
        val negative = PhotoZoom.clamp(ZoomState(3f, -999f, -999f), portraitViewport, squareImage)
        assertZoom(ZoomState(3f, -400f, -200f), negative, "负方向越界应收紧")
        val inside = PhotoZoom.clamp(ZoomState(3f, 123f, -77f), portraitViewport, squareImage)
        assertZoom(ZoomState(3f, 123f, -77f), inside, "边界内应保持")

        listOf(atEdge, over, negative, inside).forEach { assertClamped(it, portraitViewport, squareImage) }
    }

    @Test
    fun clamp_axisStillNarrowerThanViewport_isCentered() {
        // 1.5× 宽 600 > 400（横向余量 ±100），高 600 < 800（纵向恒居中）。
        val mid = PhotoZoom.clamp(ZoomState(1.5f, 500f, 300f), portraitViewport, squareImage)
        assertZoom(ZoomState(1.5f, 100f, 0f), mid)
        assertClamped(mid, portraitViewport, squareImage)

        // 2× 时方图高 800 恰等于视口高 → 纵向余量仍为 0；横向余量 ±200。
        val twoX = PhotoZoom.clamp(ZoomState(2f, 500f, 300f), portraitViewport, squareImage)
        assertZoom(ZoomState(2f, 200f, 0f), twoX)
        assertClamped(twoX, portraitViewport, squareImage)

        // 横屏 800×400 中的竖长图 1× 为 200×400；2× 为 400×800 → 横向仍窄恒居中，纵向可平移 ±200。
        val narrowX = PhotoZoom.clamp(ZoomState(2f, 150f, -300f), landscapeViewport, tallImage)
        assertZoom(ZoomState(2f, 0f, -200f), narrowX)
        assertClamped(narrowX, landscapeViewport, tallImage)

        // 6× 时横向也超过视口（1200 > 800）→ 两轴都能平移：横向 ±200，纵向 ±1000。
        val sixX = PhotoZoom.clamp(ZoomState(6f, 999f, -999f), landscapeViewport, tallImage)
        assertZoom(ZoomState(6f, 200f, -999f), sixX)
        assertClamped(sixX, landscapeViewport, tallImage)
    }

    @Test
    fun clamp_nonFiniteOffsets_fallBackToBoundsOrCenter() {
        val nanState = PhotoZoom.clamp(ZoomState(Float.NaN, Float.NaN, Float.NaN), portraitViewport, portraitImage)
        assertEquals(ZoomState(1f, 0f, 0f), nanState)

        // ±∞ 偏移按同号极大值夹到边界：2× 满幅竖图横向 ±200、纵向 ±400。
        val infState = PhotoZoom.clamp(
            ZoomState(2f, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
            portraitViewport,
            portraitImage,
        )
        assertZoom(ZoomState(2f, 200f, -400f), infState)
        assertFinite(infState, "±∞ 偏移夹紧后")
        assertClamped(infState, portraitViewport, portraitImage)

        // +∞ 倍率夹到最大倍率；-∞ 夹到最小倍率（1× → 偏移归零）。
        val infScale = PhotoZoom.clamp(ZoomState(Float.POSITIVE_INFINITY, 0f, 0f), portraitViewport, portraitImage)
        assertZoom(ZoomState(6f, 0f, 0f), infScale)
        val negInfScale = PhotoZoom.clamp(ZoomState(Float.NEGATIVE_INFINITY, 50f, 50f), portraitViewport, portraitImage)
        assertEquals(ZoomState(1f, 0f, 0f), negInfScale)
    }

    @Test
    fun clamp_invalidViewport_zerosOffsetsAndKeepsClampedScale() {
        val invalidViewports = listOf(
            ZoomSize(0f, 0f),
            ZoomSize(0f, 800f),
            ZoomSize(400f, 0f),
            ZoomSize(Float.NaN, 800f),
            ZoomSize(400f, Float.POSITIVE_INFINITY),
        )
        invalidViewports.forEach { viewport ->
            assertEquals(
                "无效视口 $viewport 应保留倍率并归零偏移",
                ZoomState(2f, 0f, 0f),
                PhotoZoom.clamp(ZoomState(2f, 100f, -100f), viewport, portraitImage),
            )
            assertEquals(
                "无效视口 $viewport 下倍率仍夹到最大",
                ZoomState(6f, 0f, 0f),
                PhotoZoom.clamp(ZoomState(12f, 10f, 10f), viewport, portraitImage),
            )
        }
    }

    @Test
    fun clamp_invalidImage_fallsBackToWholeViewport() {
        // 图片无效 → fitRect 回退整视口 400×800，因此 2× 的平移范围按整视口算：±200 / ±400。
        val clamped = PhotoZoom.clamp(ZoomState(2f, 500f, -500f), portraitViewport, ZoomSize(0f, 0f))
        assertZoom(ZoomState(2f, 200f, -400f), clamped)
        assertClamped(clamped, portraitViewport, ZoomSize(0f, 0f))
    }

    // ---- transformByZoom ----

    @Test
    fun transformByZoom_keepsContentUnderCentroidAnchoredWhenUnclamped() {
        val before = ZoomState(2f, 80f, -120f)
        val centroid = ZoomPoint(280f, 350f)
        val pan = ZoomPoint(-6f, 4f)

        val after = PhotoZoom.transformByZoom(
            state = before,
            zoom = 1.5f,
            pan = pan,
            centroid = centroid,
            viewport = portraitViewport,
            image = portraitImage,
        )

        // p=(0,35) → newScale=3 → newOffset=(280-6-200, 350+4-400-35*3)=(74,-151)。
        assertZoom(ZoomState(3f, 74f, -151f), after)
        assertAnchorPreserved(before, after, centroid, pan, portraitViewport)
        assertClamped(after, portraitViewport, portraitImage)
    }

    @Test
    fun transformByZoom_fromOneX_isAnchoredAtPinchCentroid() {
        val before = ZoomState()
        val centroid = ZoomPoint(250f, 300f)
        val pan = ZoomPoint(10f, -5f)

        val after = PhotoZoom.transformByZoom(
            state = before,
            zoom = 2f,
            pan = pan,
            centroid = centroid,
            viewport = portraitViewport,
            image = portraitImage,
        )

        // p=(50,-100) → newOffset=(250+10-200-100, 300-5-400+200)=(-40,95)。
        assertZoom(ZoomState(2f, -40f, 95f), after)
        assertAnchorPreserved(before, after, centroid, pan, portraitViewport)
        assertClamped(after, portraitViewport, portraitImage)
    }

    @Test
    fun transformByZoom_zoomOut_keepsAnchorAndClampsAtOneX() {
        val before = ZoomState(3f, 150f, -220f)
        val centroid = ZoomPoint(200f, 350f)
        val noPan = ZoomPoint(0f, 0f)

        val after = PhotoZoom.transformByZoom(
            state = before,
            zoom = 0.5f,
            pan = noPan,
            centroid = centroid,
            viewport = portraitViewport,
            image = portraitImage,
        )

        // p=(-50, 170/3) → newScale=1.5 → newOffset=(75,-135)，未夹紧。
        assertZoom(ZoomState(1.5f, 75f, -135f), after)
        assertAnchorPreserved(before, after, centroid, noPan, portraitViewport)
        assertClamped(after, portraitViewport, portraitImage)

        // 继续缩过 1×：倍率夹到 1，偏移必须归零（即使锚点公式会算出非零原始偏移）。
        val reset = PhotoZoom.transformByZoom(
            state = before,
            zoom = 0.1f,
            pan = noPan,
            centroid = centroid,
            viewport = portraitViewport,
            image = portraitImage,
        )
        assertEquals(ZoomState(1f, 0f, 0f), reset)
    }

    @Test
    fun transformByZoom_zoomOne_appliesOnlyPan() {
        val before = ZoomState(2f, 100f, 50f)
        val centroid = ZoomPoint(250f, 300f)
        val pan = ZoomPoint(20f, -30f)

        val after = PhotoZoom.transformByZoom(
            state = before,
            zoom = 1f,
            pan = pan,
            centroid = centroid,
            viewport = portraitViewport,
            image = portraitImage,
        )

        // p=(-25,-75) → newOffset=(250+20-200+50, 300-30-400+150)=(120,20)。
        assertZoom(ZoomState(2f, 120f, 20f), after)
        assertAnchorPreserved(before, after, centroid, pan, portraitViewport)
        assertClamped(after, portraitViewport, portraitImage)
    }

    @Test
    fun transformByZoom_clampsScaleToMinAndMax() {
        val minClamped = PhotoZoom.transformByZoom(
            state = ZoomState(),
            zoom = 0.5f,
            pan = ZoomPoint(0f, 0f),
            centroid = ZoomPoint(200f, 400f),
            viewport = portraitViewport,
            image = portraitImage,
        )
        assertEquals(ZoomState(1f, 0f, 0f), minClamped)

        // 2× 已偏移 (100,100)，在 (300,500) 处捏合放大 10×：锚点恰在偏移后的内容点上，封顶 6× 后保持 (100,100)。
        val before = ZoomState(2f, 100f, 100f)
        val maxClamped = PhotoZoom.transformByZoom(
            state = before,
            zoom = 10f,
            pan = ZoomPoint(0f, 0f),
            centroid = ZoomPoint(300f, 500f),
            viewport = portraitViewport,
            image = portraitImage,
        )
        assertZoom(ZoomState(6f, 100f, 100f), maxClamped)
        assertClamped(maxClamped, portraitViewport, portraitImage)

        // 从 1× 直接放大 100× 也一样封顶在 6×。
        val huge = PhotoZoom.transformByZoom(
            state = ZoomState(),
            zoom = 100f,
            pan = ZoomPoint(0f, 0f),
            centroid = ZoomPoint(200f, 400f),
            viewport = portraitViewport,
            image = portraitImage,
        )
        assertEquals(ZoomState(6f, 0f, 0f), huge)
    }

    @Test
    fun transformByZoom_zeroZoomClampsToMin_andNaNZoomIsNoOp() {
        val before = ZoomState(2f, 100f, 50f)
        val center = ZoomPoint(200f, 400f)

        // scale *= 0 → 0 → 夹到 MIN_SCALE = 1×，偏移归零。
        val zeroZoom = PhotoZoom.transformByZoom(before, 0f, ZoomPoint(0f, 0f), center, portraitViewport, portraitImage)
        assertEquals(ZoomState(1f, 0f, 0f), zeroZoom)

        // NaN 倍率按 1（不缩放）处理；centroid 在视口中心、pan=0，状态保持原样。
        val nanZoom = PhotoZoom.transformByZoom(before, Float.NaN, ZoomPoint(0f, 0f), center, portraitViewport, portraitImage)
        assertZoom(before, nanZoom)
        assertFinite(nanZoom, "NaN zoom")
    }

    @Test
    fun transformByZoom_customScaleBounds_areHonored() {
        val center = ZoomPoint(200f, 400f)

        val zoomIn = PhotoZoom.transformByZoom(
            state = ZoomState(),
            zoom = 10f,
            pan = ZoomPoint(0f, 0f),
            centroid = center,
            viewport = portraitViewport,
            image = portraitImage,
            minScale = 0.5f,
            maxScale = 4f,
        )
        assertZoom(ZoomState(4f, 0f, 0f), zoomIn)

        // 自定义下界 0.5 允许缩到 1× 以下；此时照片比视口小，两轴都居中。
        val zoomOut = PhotoZoom.transformByZoom(
            state = ZoomState(),
            zoom = 0.1f,
            pan = ZoomPoint(0f, 0f),
            centroid = center,
            viewport = portraitViewport,
            image = portraitImage,
            minScale = 0.5f,
            maxScale = 4f,
        )
        assertZoom(ZoomState(0.5f, 0f, 0f), zoomOut)
        assertFinite(zoomOut, "自定义下界")

        // 自定义上界 3 同样生效，不会被 clamp 的固定上界 6 覆盖。
        val capThree = PhotoZoom.transformByZoom(
            state = ZoomState(2f, 0f, 0f),
            zoom = 5f,
            pan = ZoomPoint(0f, 0f),
            centroid = center,
            viewport = portraitViewport,
            image = portraitImage,
            maxScale = 3f,
        )
        assertZoom(ZoomState(3f, 0f, 0f), capThree)
    }

    @Test
    fun transformByZoom_clampsOffsetAtEdgesAfterZoom() {
        // 1× → 3×，在照片内偏右下 (300,550) 捏合：原始偏移 (100,150) 会算出 (-200,-300)；
        // 3× 时纵向余量只有 ±200，所以 Y 夹到 -200，X 仍在 ±400 内保持 -200。
        val after = PhotoZoom.transformByZoom(
            state = ZoomState(),
            zoom = 3f,
            pan = ZoomPoint(0f, 0f),
            centroid = ZoomPoint(300f, 550f),
            viewport = portraitViewport,
            image = squareImage,
        )
        assertZoom(ZoomState(3f, -200f, -200f), after)
        assertClamped(after, portraitViewport, squareImage)

        // 已在 2× 边缘 (200,400) 继续拖拽：偏移停在边界，不越界。
        val dragged = PhotoZoom.transformByZoom(
            state = ZoomState(2f, 200f, 400f),
            zoom = 1f,
            pan = ZoomPoint(100f, 100f),
            centroid = ZoomPoint(350f, 700f),
            viewport = portraitViewport,
            image = portraitImage,
        )
        assertZoom(ZoomState(2f, 200f, 400f), dragged)
        assertClamped(dragged, portraitViewport, portraitImage)
    }

    @Test
    fun transformByZoom_invalidViewportOrImage_isSafe() {
        val invalidViewport = PhotoZoom.transformByZoom(
            state = ZoomState(2f, 100f, 100f),
            zoom = 2f,
            pan = ZoomPoint(10f, 20f),
            centroid = ZoomPoint(50f, 50f),
            viewport = ZoomSize(0f, 0f),
            image = portraitImage,
        )
        assertEquals(ZoomState(4f, 0f, 0f), invalidViewport)

        val nanViewport = PhotoZoom.transformByZoom(
            state = ZoomState(),
            zoom = 2f,
            pan = ZoomPoint(0f, 0f),
            centroid = ZoomPoint(200f, 400f),
            viewport = ZoomSize(Float.NaN, 800f),
            image = portraitImage,
        )
        assertEquals(ZoomState(2f, 0f, 0f), nanViewport)

        // 图片无效 → 按整视口图片处理；与满幅竖图的结果一致。
        val zeroImage = PhotoZoom.transformByZoom(
            state = ZoomState(),
            zoom = 2f,
            pan = ZoomPoint(10f, -5f),
            centroid = ZoomPoint(250f, 300f),
            viewport = portraitViewport,
            image = ZoomSize(0f, 0f),
        )
        assertZoom(ZoomState(2f, -40f, 95f), zeroImage)
        assertFinite(zeroImage, "无效图片")
        assertClamped(zeroImage, portraitViewport, ZoomSize(0f, 0f))
    }

    // ---- pan ----

    @Test
    fun pan_withinBounds_movesByDeltaWithNoOvershoot() {
        val result = PhotoZoom.pan(
            state = ZoomState(3f, 0f, 0f),
            delta = ZoomPoint(120f, -80f),
            viewport = portraitViewport,
            image = squareImage,
        )

        assertPan(ZoomState(3f, 120f, -80f), 0f, 0f, result)
        assertClamped(result.state, portraitViewport, squareImage)
    }

    @Test
    fun pan_atPositiveEdges_clampsAndReportsPositiveOvershoot() {
        // 3× 方图：横向 ±400、纵向 ±200；正越界 → 向右 / 向下拉过头（X 正 → 上一张）。
        val right = PhotoZoom.pan(ZoomState(3f, 350f, 0f), ZoomPoint(100f, 0f), portraitViewport, squareImage)
        assertPan(ZoomState(3f, 400f, 0f), expectedOvershootX = 50f, expectedOvershootY = 0f, actual = right)
        assertClamped(right.state, portraitViewport, squareImage)

        val bottom = PhotoZoom.pan(ZoomState(3f, 0f, 120f), ZoomPoint(0f, 150f), portraitViewport, squareImage)
        assertPan(ZoomState(3f, 0f, 200f), 0f, 70f, bottom)
        assertClamped(bottom.state, portraitViewport, squareImage)
    }

    @Test
    fun pan_atNegativeEdges_clampsAndReportsNegativeOvershoot() {
        // 负越界 = 继续向左 / 向上拉过边界（X 负 → 下一张）。
        val left = PhotoZoom.pan(ZoomState(3f, -350f, 0f), ZoomPoint(-100f, 0f), portraitViewport, squareImage)
        assertPan(ZoomState(3f, -400f, 0f), -50f, 0f, left)
        assertClamped(left.state, portraitViewport, squareImage)

        val top = PhotoZoom.pan(ZoomState(3f, 0f, -120f), ZoomPoint(0f, -150f), portraitViewport, squareImage)
        assertPan(ZoomState(3f, 0f, -200f), 0f, -70f, top)
        assertClamped(top.state, portraitViewport, squareImage)
    }

    @Test
    fun pan_overshootIsOnlyTheExcessBeyondTheEdge() {
        // raw=(480,-250) → clamped=(400,-200)：越界量是超出的 (80,-50)，不是整段拖动量。
        val result = PhotoZoom.pan(ZoomState(3f, 380f, -150f), ZoomPoint(100f, -100f), portraitViewport, squareImage)

        assertPan(ZoomState(3f, 400f, -200f), 80f, -50f, result)
        assertClamped(result.state, portraitViewport, squareImage)
    }

    @Test
    fun pan_atOneX_hasZeroRangeAndReportsDragDirectionAsOvershoot() {
        val result = PhotoZoom.pan(ZoomState(), ZoomPoint(-30f, 12f), portraitViewport, portraitImage)
        assertEquals(ZoomState(1f, 0f, 0f), result.state)
        assertEquals("向左拖（负）应报告负 overshoot", -30f, result.overshootX, EPS)
        assertEquals("向下拖（正）应报告正 overshoot", 12f, result.overshootY, EPS)

        // 反方向同理：向右 / 向上为正 / 负的原样越界量。
        val reverse = PhotoZoom.pan(ZoomState(), ZoomPoint(30f, -12f), portraitViewport, portraitImage)
        assertEquals(ZoomState(1f, 0f, 0f), reverse.state)
        assertEquals(30f, reverse.overshootX, EPS)
        assertEquals(-12f, reverse.overshootY, EPS)
    }

    @Test
    fun pan_onNarrowAxis_keepsCenteredAndReportsFullOvershoot() {
        // 横屏 800×400 中的竖长图 2× 为 400×800：横向仍比视口窄 → 恒居中，横向拖动整段越界；
        // 纵向 800 > 400，可平移 ±200，-50 在边界内，无纵向越界。
        val narrowX = PhotoZoom.pan(ZoomState(2f, 0f, 0f), ZoomPoint(100f, -50f), landscapeViewport, tallImage)
        assertPan(ZoomState(2f, 0f, -50f), 100f, 0f, narrowX)
        assertClamped(narrowX.state, landscapeViewport, tallImage)

        // 竖屏中的方图 2× 高 800 恰等于视口高 → 纵向恒居中，任何纵向拖动都越界。
        val centeredY = PhotoZoom.pan(ZoomState(2f, 0f, 0f), ZoomPoint(0f, 25f), portraitViewport, squareImage)
        assertPan(ZoomState(2f, 0f, 0f), 0f, 25f, centeredY)
        assertClamped(centeredY.state, portraitViewport, squareImage)
    }

    @Test
    fun pan_clampsScaleAndSanitizesNonFiniteInputs() {
        val overMax = PhotoZoom.pan(ZoomState(10f, 0f, 0f), ZoomPoint(0f, 0f), portraitViewport, portraitImage)
        assertPan(ZoomState(6f, 0f, 0f), 0f, 0f, overMax)
        assertClamped(overMax.state, portraitViewport, portraitImage)

        val nan = PhotoZoom.pan(
            ZoomState(Float.NaN, Float.NaN, Float.NaN),
            ZoomPoint(Float.NaN, Float.NaN),
            portraitViewport,
            portraitImage,
        )
        assertEquals(ZoomState(1f, 0f, 0f), nan.state)
        assertEquals(0f, nan.overshootX, EPS)
        assertEquals(0f, nan.overshootY, EPS)

        // +∞ / -∞ 拖动量按 0 处理，不应产生 NaN / 无穷，也不应把有限状态改坏。
        val infDelta = PhotoZoom.pan(
            ZoomState(2f, 50f, 50f),
            ZoomPoint(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
            portraitViewport,
            portraitImage,
        )
        assertZoom(ZoomState(2f, 50f, 50f), infDelta.state)
        assertTrue(infDelta.overshootX.isFinite() && infDelta.overshootY.isFinite())
    }

    @Test
    fun pan_hugeDelta_stillReturnsFiniteOvershoot() {
        val result = PhotoZoom.pan(
            state = ZoomState(2f, 0f, 0f),
            delta = ZoomPoint(Float.MAX_VALUE, -Float.MAX_VALUE),
            viewport = portraitViewport,
            image = portraitImage,
        )

        assertZoom(ZoomState(2f, 200f, -400f), result.state)
        assertTrue("正越界量应收敛为有限值: ${result.overshootX}", result.overshootX.isFinite() && result.overshootX > 0f)
        assertTrue("负越界量应收敛为有限值: ${result.overshootY}", result.overshootY.isFinite() && result.overshootY < 0f)
    }

    // ---- doubleTapTarget ----

    @Test
    fun doubleTap_fromOneX_zoomsToTwoXAnchoredAtTap() {
        val before = ZoomState()

        val first = PhotoZoom.doubleTapTarget(before, ZoomPoint(250f, 300f), portraitViewport, portraitImage)
        // p=(50,-100) → newOffset=(50-100, -100+200)=(-50,100)。
        assertZoom(ZoomState(2f, -50f, 100f), first)
        assertAnchorPreserved(before, first, ZoomPoint(250f, 300f), ZoomPoint(0f, 0f), portraitViewport)
        assertClamped(first, portraitViewport, portraitImage)

        val second = PhotoZoom.doubleTapTarget(before, ZoomPoint(100f, 620f), portraitViewport, portraitImage)
        // p=(-100,220) → newOffset=(-100+200, 220-440)=(100,-220)。
        assertZoom(ZoomState(2f, 100f, -220f), second)
        assertAnchorPreserved(before, second, ZoomPoint(100f, 620f), ZoomPoint(0f, 0f), portraitViewport)
        assertClamped(second, portraitViewport, portraitImage)
    }

    @Test
    fun doubleTap_tapNearEdgeOrInLetterbox_isClampedToAllowedBounds() {
        // 竖屏里的方图：1× 上下各 200 黑边；2× 高 800 恰等于视口高 → 纵向无余量、恒居中。
        // 点在左上黑边 (5,5)：p=(-195,-395) → newOffset=(195,395)，Y 夹到 0，X 保持 195。
        val letterboxTap = PhotoZoom.doubleTapTarget(ZoomState(), ZoomPoint(5f, 5f), portraitViewport, squareImage)
        assertZoom(ZoomState(2f, 195f, 0f), letterboxTap)
        assertClamped(letterboxTap, portraitViewport, squareImage)

        // 点在照片内靠边 (100,300)：p=(-100,-100) → newOffset=(100,100)，Y 同样夹到 0。
        val insideTap = PhotoZoom.doubleTapTarget(ZoomState(), ZoomPoint(100f, 300f), portraitViewport, squareImage)
        assertZoom(ZoomState(2f, 100f, 0f), insideTap)
        assertClamped(insideTap, portraitViewport, squareImage)

        // 横屏 800×400 中的竖长图 2× 宽 400 < 800 → 横向恒居中；近右边缘 (790,30) 的横向偏移夹到 0，纵向 170 保留。
        val landscapeTap = PhotoZoom.doubleTapTarget(ZoomState(), ZoomPoint(790f, 30f), landscapeViewport, tallImage)
        assertZoom(ZoomState(2f, 0f, 170f), landscapeTap)
        assertClamped(landscapeTap, landscapeViewport, tallImage)
    }

    @Test
    fun doubleTap_fromTwoX_resetsToOneXWithZeroOffset() {
        val before = ZoomState(2f, 120f, -80f)

        assertEquals(
            ZoomState(1f, 0f, 0f),
            PhotoZoom.doubleTapTarget(before, ZoomPoint(300f, 250f), portraitViewport, portraitImage),
        )
    }

    @Test
    fun doubleTap_fromArbitraryPinchScale_resetsToOneX() {
        // 3.7× 捏合 + 非零偏移：双击一律回到 1× 且偏移归零，而不是缩回 2×。
        val pinched = ZoomState(3.7f, 77f, -123f)
        assertEquals(
            ZoomState(1f, 0f, 0f),
            PhotoZoom.doubleTapTarget(pinched, ZoomPoint(180f, 420f), portraitViewport, squareImage),
        )

        listOf(2.1f, 2.5f, 3.7f, 6f, 1.011f, 10f).forEach { scale ->
            val target = PhotoZoom.doubleTapTarget(
                ZoomState(scale, 0f, 0f),
                ZoomPoint(123f, 456f),
                portraitViewport,
                squareImage,
            )
            assertEquals("scale=$scale 应复位到 1×", ZoomState(1f, 0f, 0f), target)
        }
    }

    @Test
    fun doubleTap_threshold_matchesIsZoomed() {
        // 恰好 1.01× 不算已放大：双击仍放大到 2×（点在视口中心 → 零偏移）。
        val atThreshold = ZoomState(1.01f, 0f, 0f)
        assertFalse(PhotoZoom.isZoomed(atThreshold))
        val zoomIn = PhotoZoom.doubleTapTarget(atThreshold, ZoomPoint(200f, 400f), portraitViewport, portraitImage)
        assertZoom(ZoomState(2f, 0f, 0f), zoomIn)

        // 严格大于 1.01× → 已放大 → 双击复位。
        val justAbove = ZoomState(1.011f, 0f, 0f)
        assertTrue(PhotoZoom.isZoomed(justAbove))
        assertEquals(
            ZoomState(1f, 0f, 0f),
            PhotoZoom.doubleTapTarget(justAbove, ZoomPoint(200f, 400f), portraitViewport, portraitImage),
        )
    }

    // ---- isZoomed ----

    @Test
    fun isZoomed_isTrueOnlyStrictlyAboveThreshold() {
        assertFalse(PhotoZoom.isZoomed(ZoomState()))
        assertFalse(PhotoZoom.isZoomed(ZoomState(1f, 100f, 100f)))
        assertFalse(PhotoZoom.isZoomed(ZoomState(0.5f)))
        assertFalse(PhotoZoom.isZoomed(ZoomState(1.01f)))
        assertTrue(PhotoZoom.isZoomed(ZoomState(1.011f)))
        assertTrue(PhotoZoom.isZoomed(ZoomState(1.02f)))
        assertTrue(PhotoZoom.isZoomed(ZoomState(2f)))
        assertTrue(PhotoZoom.isZoomed(ZoomState(3.7f)))
        assertTrue(PhotoZoom.isZoomed(ZoomState(6f)))
        assertFalse("NaN 倍率不算已放大", PhotoZoom.isZoomed(ZoomState(Float.NaN)))
    }

    // ---- refit ----

    @Test
    fun refit_equalsClampAndHandlesViewportRotation() {
        val before = ZoomState(2f, 200f, 400f)

        // 400×800 满幅竖图 2×：两轴都在最大边界。
        assertZoom(ZoomState(2f, 200f, 400f), PhotoZoom.refit(before, portraitViewport, portraitImage))

        // 旋转到 800×400：同一张竖图适配为 200×400，2× 后 400×800 → 横向仍窄恒居中，纵向余量 ±200。
        val rotated = PhotoZoom.refit(before, landscapeViewport, portraitImage)
        assertZoom(ZoomState(2f, 0f, 200f), rotated)
        assertClamped(rotated, landscapeViewport, portraitImage)

        // refit 与 clamp 完全一致（1× 归零、越界夹紧、无效视口、NaN 状态）。
        listOf(
            ZoomState(1f, 50f, 50f),
            ZoomState(2f, -500f, 500f),
            ZoomState(9f, 0f, 0f),
            ZoomState(Float.NaN, Float.NaN, Float.NaN),
        ).forEach { state ->
            assertEquals(
                "state=$state 时 refit 应等于 clamp",
                PhotoZoom.clamp(state, portraitViewport, squareImage),
                PhotoZoom.refit(state, portraitViewport, squareImage),
            )
            assertEquals(
                "无效视口下 state=$state 时 refit 应等于 clamp",
                PhotoZoom.clamp(state, ZoomSize(0f, 0f), portraitImage),
                PhotoZoom.refit(state, ZoomSize(0f, 0f), portraitImage),
            )
        }
    }

    // ---- 零 / 无效尺寸与极端输入 ----

    @Test
    fun zeroOrInvalidViewport_everyOperationIsFiniteAndZeroOffset() {
        val invalidViewports = listOf(
            ZoomSize(0f, 0f),
            ZoomSize(0f, 800f),
            ZoomSize(400f, 0f),
            ZoomSize(-400f, 800f),
            ZoomSize(Float.NaN, 800f),
            ZoomSize(400f, Float.POSITIVE_INFINITY),
        )

        invalidViewports.forEach { viewport ->
            assertRect(ZoomRect(0f, 0f, 0f, 0f), PhotoZoom.fitRect(viewport, portraitImage), "fitRect($viewport)")
            assertZeroOffset(PhotoZoom.clamp(ZoomState(2f, 100f, -100f), viewport, portraitImage), 2f, "clamp($viewport)")
            assertZeroOffset(PhotoZoom.refit(ZoomState(2f, 100f, -100f), viewport, portraitImage), 2f, "refit($viewport)")
            assertZeroOffset(
                PhotoZoom.transformByZoom(
                    state = ZoomState(2f, 100f, -100f),
                    zoom = 1.5f,
                    pan = ZoomPoint(10f, 20f),
                    centroid = ZoomPoint(30f, 40f),
                    viewport = viewport,
                    image = portraitImage,
                ),
                3f,
                "transformByZoom($viewport)",
            )
            assertZeroOffset(
                PhotoZoom.doubleTapTarget(ZoomState(), ZoomPoint(250f, 300f), viewport, portraitImage),
                2f,
                "doubleTapTarget 1×($viewport)",
            )
            assertEquals(
                "已放大时双击应复位 ($viewport)",
                ZoomState(1f, 0f, 0f),
                PhotoZoom.doubleTapTarget(ZoomState(2f, 0f, 0f), ZoomPoint(250f, 300f), viewport, portraitImage),
            )

            val panned = PhotoZoom.pan(ZoomState(2f, 50f, 50f), ZoomPoint(20f, -10f), viewport, portraitImage)
            assertZeroOffset(panned.state, 2f, "pan.state($viewport)")
            assertTrue("pan overshoot 应为有限值 ($viewport)", panned.overshootX.isFinite() && panned.overshootY.isFinite())
            // 无效视口下没有可平移空间，原始偏移 (70, 40) 全部计入越界量。
            assertEquals(70f, panned.overshootX, EPS)
            assertEquals(40f, panned.overshootY, EPS)
        }
    }

    @Test
    fun invalidImage_everyOperationFallsBackToWholeViewport() {
        val invalidImages = listOf(
            ZoomSize(0f, 0f),
            ZoomSize(0f, 800f),
            ZoomSize(400f, 0f),
            ZoomSize(-1f, 100f),
            ZoomSize(Float.NaN, 100f),
            ZoomSize(100f, Float.POSITIVE_INFINITY),
        )

        invalidImages.forEach { image ->
            // 回退整视口 400×800 → 2× 平移范围按整视口算：±200 / ±400。
            assertRect(ZoomRect(0f, 0f, 400f, 800f), PhotoZoom.fitRect(portraitViewport, image), "fitRect($image)")
            val clamped = PhotoZoom.clamp(ZoomState(2f, 500f, -500f), portraitViewport, image)
            assertZoom(ZoomState(2f, 200f, -400f), clamped, "clamp($image)")
            assertClamped(clamped, portraitViewport, image)

            val zoomed = PhotoZoom.transformByZoom(
                state = ZoomState(),
                zoom = 2f,
                pan = ZoomPoint(10f, -5f),
                centroid = ZoomPoint(250f, 300f),
                viewport = portraitViewport,
                image = image,
            )
            assertZoom(ZoomState(2f, -40f, 95f), zoomed, "transformByZoom($image)")
            assertClamped(zoomed, portraitViewport, image)

            val tapped = PhotoZoom.doubleTapTarget(ZoomState(), ZoomPoint(250f, 300f), portraitViewport, image)
            assertZoom(ZoomState(2f, -50f, 100f), tapped, "doubleTapTarget($image)")
            assertClamped(tapped, portraitViewport, image)

            val panned = PhotoZoom.pan(ZoomState(2f, 200f, -400f), ZoomPoint(10f, -10f), portraitViewport, image)
            assertPan(ZoomState(2f, 200f, -400f), 10f, -10f, panned, "pan($image)")
            assertClamped(panned.state, portraitViewport, image)
        }
    }

    @Test
    fun invalidInputsAcrossOperations_neverReturnNaN() {
        val states = listOf(
            ZoomState(Float.NaN, Float.NaN, Float.NaN),
            ZoomState(0f, 0f, 0f),
            ZoomState(-3f, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
            ZoomState(Float.POSITIVE_INFINITY, Float.NaN, 5f),
            ZoomState(100f, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
        )
        val badPoint = ZoomPoint(Float.NaN, Float.POSITIVE_INFINITY)

        states.forEach { state ->
            assertFinite(PhotoZoom.clamp(state, portraitViewport, squareImage), "clamp($state)")
            assertFinite(PhotoZoom.refit(state, portraitViewport, squareImage), "refit($state)")
            assertFinite(
                PhotoZoom.transformByZoom(state, Float.NaN, badPoint, badPoint, portraitViewport, squareImage),
                "transformByZoom($state)",
            )
            assertFinite(
                PhotoZoom.doubleTapTarget(state, badPoint, portraitViewport, squareImage),
                "doubleTapTarget($state)",
            )

            val panned = PhotoZoom.pan(state, badPoint, portraitViewport, squareImage)
            assertFinite(panned.state, "pan.state($state)")
            assertTrue(
                "pan overshoot 应为有限值 ($state): ${panned.overshootX}, ${panned.overshootY}",
                panned.overshootX.isFinite() && panned.overshootY.isFinite(),
            )

            val tappedAgain = PhotoZoom.doubleTapTarget(state, ZoomPoint(100f, 300f), portraitViewport, squareImage)
            assertFinite(tappedAgain, "doubleTapTarget 有效点($state)")
        }
    }

    @Test
    fun extremeAspect_clampAndPanStayFinite() {
        val wideViewport = ZoomSize(1080f, 1920f)
        val wideImage = ZoomSize(1_000_000f, 1f)

        // 极扁图 1× 为 1080×0.00108；3× 宽 3240 > 1080（横向余量 ±1080），高 0.00324 < 1920（纵向恒居中）。
        val wideClamped = PhotoZoom.clamp(ZoomState(3f, 5000f, 5000f), wideViewport, wideImage)
        assertZoom(ZoomState(3f, 1080f, 0f), wideClamped)
        assertClamped(wideClamped, wideViewport, wideImage)

        val wideMax = PhotoZoom.clamp(ZoomState(6f, 5000f, -5000f), wideViewport, wideImage)
        assertZoom(ZoomState(6f, 2700f, 0f), wideMax)
        assertClamped(wideMax, wideViewport, wideImage)

        // 极细高图放进方视口：1× 为 0.001×1000；3× 高 3000 > 1000（纵向余量 ±1000），宽 0.003 < 1000（横向恒居中）。
        val tallViewport = ZoomSize(1000f, 1000f)
        val tallImg = ZoomSize(1f, 1_000_000f)
        val tallClamped = PhotoZoom.clamp(ZoomState(3f, 500f, -5000f), tallViewport, tallImg)
        assertZoom(ZoomState(3f, 0f, -1000f), tallClamped)
        assertClamped(tallClamped, tallViewport, tallImg)

        // 极扁图上从中心捏合放大：锚点在中心，偏移 0；再拖到横向边界。
        val widePinched = PhotoZoom.transformByZoom(
            state = ZoomState(),
            zoom = 3f,
            pan = ZoomPoint(0f, 0f),
            centroid = ZoomPoint(540f, 960f),
            viewport = wideViewport,
            image = wideImage,
        )
        assertZoom(ZoomState(3f, 0f, 0f), widePinched)
        assertFinite(widePinched, "极扁图捏合")
        assertClamped(widePinched, wideViewport, wideImage)

        val widePanned = PhotoZoom.pan(widePinched, ZoomPoint(5000f, 5000f), wideViewport, wideImage)
        assertZoom(ZoomState(3f, 1080f, 0f), widePanned.state)
        assertEquals("横向越界 = 5000 - 1080", 3920f, widePanned.overshootX, EPS)
        assertEquals("纵向恒居中 → 5000 全部越界", 5000f, widePanned.overshootY, EPS)
        assertClamped(widePanned.state, wideViewport, wideImage)
    }

    // ---- 断言辅助 ----

    private fun assertZoom(expected: ZoomState, actual: ZoomState, message: String = "") {
        val prefix = if (message.isEmpty()) "" else "$message: "
        assertEquals("${prefix}scale", expected.scale, actual.scale, EPS)
        assertEquals("${prefix}offsetX", expected.offsetX, actual.offsetX, EPS)
        assertEquals("${prefix}offsetY", expected.offsetY, actual.offsetY, EPS)
    }

    private fun assertRect(expected: ZoomRect, actual: ZoomRect, message: String = "") {
        val prefix = if (message.isEmpty()) "" else "$message: "
        assertEquals("${prefix}left", expected.left, actual.left, EPS)
        assertEquals("${prefix}top", expected.top, actual.top, EPS)
        assertEquals("${prefix}right", expected.right, actual.right, EPS)
        assertEquals("${prefix}bottom", expected.bottom, actual.bottom, EPS)
    }

    private fun assertPan(
        expectedState: ZoomState,
        expectedOvershootX: Float,
        expectedOvershootY: Float,
        actual: ZoomPanResult,
        message: String = "",
    ) {
        val prefix = if (message.isEmpty()) "" else "$message: "
        assertZoom(expectedState, actual.state, message)
        assertEquals("${prefix}overshootX", expectedOvershootX, actual.overshootX, EPS)
        assertEquals("${prefix}overshootY", expectedOvershootY, actual.overshootY, EPS)
    }

    private fun assertFinite(state: ZoomState, message: String = "") {
        val prefix = if (message.isEmpty()) "" else "$message: "
        assertTrue("${prefix}scale 应为有限值: ${state.scale}", state.scale.isFinite())
        assertTrue("${prefix}offsetX 应为有限值: ${state.offsetX}", state.offsetX.isFinite())
        assertTrue("${prefix}offsetY 应为有限值: ${state.offsetY}", state.offsetY.isFinite())
    }

    private fun assertFinite(rect: ZoomRect, message: String = "") {
        val prefix = if (message.isEmpty()) "" else "$message: "
        assertTrue("${prefix}left 应为有限值: ${rect.left}", rect.left.isFinite())
        assertTrue("${prefix}top 应为有限值: ${rect.top}", rect.top.isFinite())
        assertTrue("${prefix}right 应为有限值: ${rect.right}", rect.right.isFinite())
        assertTrue("${prefix}bottom 应为有限值: ${rect.bottom}", rect.bottom.isFinite())
    }

    /** 无效视口下的期望：倍率仍夹紧，偏移必须精确为 0，其余字段有限。 */
    private fun assertZeroOffset(state: ZoomState, expectedScale: Float, message: String = "") {
        val prefix = if (message.isEmpty()) "" else "$message: "
        assertFinite(state, message)
        assertEquals("${prefix}scale", expectedScale, state.scale, EPS)
        assertEquals("${prefix}offsetX 应为 0", 0f, state.offsetX, 0f)
        assertEquals("${prefix}offsetY 应为 0", 0f, state.offsetY, 0f)
    }

    /**
     * 校验平移夹紧不变量（视口有效、状态有限）：
     * - 倍率在 [MIN_SCALE]..[MAX_SCALE]；
     * - 缩放后某轴尺寸 <= 视口时：该轴 offset = 0 且照片完整落在视口内；
     * - 缩放后某轴尺寸 > 视口时：照片铺满该轴（两边不露缝）且偏移不超过边界。
     */
    private fun assertClamped(state: ZoomState, viewport: ZoomSize, image: ZoomSize) {
        assertFinite(state, "夹紧后状态")
        assertTrue("倍率应在 [1, 6]: ${state.scale}", state.scale >= 1f && state.scale <= 6f)

        val fit = PhotoZoom.fitRect(viewport, image)
        val cx = viewport.width / 2f
        val cy = viewport.height / 2f
        val scaledWidth = fit.width * state.scale
        val scaledHeight = fit.height * state.scale
        val left = cx + state.offsetX - scaledWidth / 2f
        val right = cx + state.offsetX + scaledWidth / 2f
        val top = cy + state.offsetY - scaledHeight / 2f
        val bottom = cy + state.offsetY + scaledHeight / 2f

        if (scaledWidth <= viewport.width + EPS) {
            assertEquals("横向不足以铺满视口时必须居中", 0f, state.offsetX, EPS)
            assertTrue("横向照片不得露出视口: [$left, $right]", left >= -EPS && right <= viewport.width + EPS)
        } else {
            assertTrue("横向放大后必须铺满视口: [$left, $right]", left <= EPS && right >= viewport.width - EPS)
            assertTrue(
                "横向偏移超出边界: ${state.offsetX}",
                abs(state.offsetX) <= (scaledWidth - viewport.width) / 2f + EPS,
            )
        }
        if (scaledHeight <= viewport.height + EPS) {
            assertEquals("纵向不足以铺满视口时必须居中", 0f, state.offsetY, EPS)
            assertTrue("纵向照片不得露出视口: [$top, $bottom]", top >= -EPS && bottom <= viewport.height + EPS)
        } else {
            assertTrue("纵向放大后必须铺满视口: [$top, $bottom]", top <= EPS && bottom >= viewport.height - EPS)
            assertTrue(
                "纵向偏移超出边界: ${state.offsetY}",
                abs(state.offsetY) <= (scaledHeight - viewport.height) / 2f + EPS,
            )
        }
    }

    /**
     * 未触发夹紧时，操作前位于 [centroid] 下的内容点，操作后应位于 `centroid + pan`。
     * 内容点以视口中心为原点：`p = (centroid - center - before.offset) / before.scale`；
     * 映射回视口：`center + after.offset + p * after.scale`。
     */
    private fun assertAnchorPreserved(
        before: ZoomState,
        after: ZoomState,
        centroid: ZoomPoint,
        pan: ZoomPoint,
        viewport: ZoomSize,
        message: String = "",
    ) {
        val cx = viewport.width / 2f
        val cy = viewport.height / 2f
        val pX = (centroid.x - cx - before.offsetX) / before.scale
        val pY = (centroid.y - cy - before.offsetY) / before.scale
        val mappedX = cx + after.offsetX + pX * after.scale
        val mappedY = cy + after.offsetY + pY * after.scale
        val prefix = if (message.isEmpty()) "" else "$message: "
        assertEquals("${prefix}锚点 X 应跟到 centroid + pan", centroid.x + pan.x, mappedX, EPS)
        assertEquals("${prefix}锚点 Y 应跟到 centroid + pan", centroid.y + pan.y, mappedY, EPS)
    }

    private companion object {
        const val EPS = 0.01f
    }
}
