package com.mysecret.intimatetracker.ui.theme

import android.app.WallpaperManager
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 从当前壁纸里取「主 / 次 / 第三」三个代表色，交给 [SeedScheme] 生成整套配色。
 *
 * 为什么不用系统的 `dynamicLightColorScheme`：那套颜色读的是框架层的 `system_accent*` 资源，
 * 而「这些资源跟不跟壁纸走」完全由 ROM 决定。实测这台 HyperOS 把
 * `com.miui.wallpaper.overlay.customize` 关着 —— 壁纸是洋红，系统给的却是一套固定的蓝紫，
 * 换多少张壁纸都不会动。改用 [WallpaperManager.getWallpaperColors] 直接问系统「这张壁纸的
 * 代表色是什么」：不需要任何权限，取到的颜色再交给本项目已有的种子引擎推导 ——
 * 换壁纸就真换色，任何 ROM、任何 API 级别（minSdk 26）都成立。
 *
 * **不是所有 ROM 都做颜色提取**：`dumpsys wallpaper` 里 `isColorExtracted=false` 的机型
 * （同样是这台 HyperOS）会让 `getWallpaperColors()` 恒为 null。此时自动跟随无解 ——
 * 应用既没有读壁纸文件的权限（`getDrawable()` 要 `READ_EXTERNAL_STORAGE`），也不该为了
 * 换个颜色去要相册权限。所以给一条显式兜底：[importWallpaperPalette] 让用户用系统照片选择器
 * 挑一张壁纸图片，由应用自己抽色（照片选择器不需要任何权限），结果优先于系统配色。
 */
data class WallpaperPalette(
    val primary: Int,
    val secondary: Int? = null,
    val tertiary: Int? = null,
    /** true = 用户手动从图片抽的色；系统配色可用时也不覆盖它。 */
    val fromImage: Boolean = false,
)

private const val PREFS = "theme"
private const val KEY_PRIMARY = "wallpaper_seed"
private const val KEY_SECONDARY = "wallpaper_secondary"
private const val KEY_TERTIARY = "wallpaper_tertiary"
private const val KEY_FROM_IMAGE = "wallpaper_from_image"
private const val TAG = "WallpaperSeed"

/** 上次算出来的壁纸配色。同步读，冷启动第一帧就能用，避免先闪一下别的配色。 */
fun cachedWallpaperPalette(context: Context): WallpaperPalette? {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val primary = prefs.getInt(KEY_PRIMARY, 0).takeIf { it != 0 } ?: return null
    return WallpaperPalette(
        primary = primary,
        secondary = prefs.getInt(KEY_SECONDARY, 0).takeIf { it != 0 },
        tertiary = prefs.getInt(KEY_TERTIARY, 0).takeIf { it != 0 },
        fromImage = prefs.getBoolean(KEY_FROM_IMAGE, false),
    )
}

/** 只要主色时的便捷读法（设置页的色调预览用）。 */
fun cachedWallpaperSeed(context: Context): Int? = cachedWallpaperPalette(context)?.primary

/** 是否已有用户手动从图片抽的配色。 */
fun hasImportedWallpaperPalette(context: Context): Boolean =
    cachedWallpaperPalette(context)?.fromImage == true

/**
 * 这台 ROM 是否会随壁纸换色。
 *
 * false 意味着「跟随壁纸」不会自动生效（系统从不做颜色提取），设置页据此给出
 * 「选一张壁纸图片」的兜底入口，而不是让用户以为功能坏了。
 */
suspend fun systemWallpaperColorsAvailable(context: Context): Boolean = withContext(Dispatchers.IO) {
    runCatching { readSystemPalette(context) != null }
        .onFailure { Log.w(TAG, "读取系统壁纸配色失败", it) }
        .getOrDefault(false)
}

/** 重新问一次系统（后台线程），拿到颜色就顺手更新缓存。 */
suspend fun resolveWallpaperPalette(context: Context): WallpaperPalette? = withContext(Dispatchers.IO) {
    val cached = cachedWallpaperPalette(context)
    // 用户显式从图片取的颜色优先：系统配色在部分 ROM 上是不随壁纸变的固定值，
    // 别把它盖掉，否则用户刚挑好的图片取色会在下次回前台时又被冲掉。
    if (cached?.fromImage == true) return@withContext cached

    val system = runCatching { readSystemPalette(context) }
        .onFailure { Log.w(TAG, "读取壁纸配色失败，回落到系统配色", it) }
        .getOrNull()
    if (system == null) {
        Log.i(TAG, "系统未提供壁纸配色（ROM 未做颜色提取），沿用缓存 ${cached?.primary?.toHex()}")
        return@withContext cached
    }
    Log.i(
        TAG,
        "系统壁纸配色 P=${system.primary.toHex()} S=${system.secondary?.toHex()} T=${system.tertiary?.toHex()}",
    )
    save(context, system)
    system
}

/**
 * 用户挑了一张壁纸图片：由应用自己抽色并缓存。
 *
 * 走系统照片选择器，**不需要任何存储/相册权限**；只在用户主动点击时读这一张图。
 *
 * @return 抽到的配色；图片读不出来或整张没有彩色时返回 null
 */
suspend fun importWallpaperPalette(context: Context, uri: Uri): WallpaperPalette? =
    withContext(Dispatchers.IO) {
        val bitmap = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }
            .onFailure { Log.w(TAG, "读取所选图片失败", it) }
            .getOrNull() ?: return@withContext null

        val palette = try {
            val width = bitmap.width
            val height = bitmap.height
            Log.i(TAG, "所选图片 ${uri} 解码为 ${width}x${height}")
            if (width <= 0 || height <= 0) return@withContext null
            val argb = IntArray(width * height)
            bitmap.getPixels(argb, 0, width, 0, 0, width, height)
            SeedScheme.dominantPalette(argb)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        } ?: run {
            Log.w(TAG, "图片里没有可用的彩色像素")
            return@withContext null
        }

        Log.i(
            TAG,
            "图片取色 P=${palette.primary.toHex()} S=${palette.secondary?.toHex()} T=${palette.tertiary?.toHex()}",
        )
        save(context, palette)
        palette
    }

/** 清掉手动取色，回到「系统给什么就用什么」。 */
fun clearImportedWallpaperPalette(context: Context) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .edit()
        .remove(KEY_PRIMARY)
        .remove(KEY_SECONDARY)
        .remove(KEY_TERTIARY)
        .remove(KEY_FROM_IMAGE)
        .apply()
}

private fun readSystemPalette(context: Context): WallpaperPalette? {
    // getWallpaperColors / WallpaperColors 都是 API 27；低版本明确返回「不可用」。
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null
    val manager = WallpaperManager.getInstance(context)
    // 先看主屏壁纸，再看锁屏：有的 ROM 只给其中一种（锁屏单独设置时，主屏那套可能是旧值）。
    for (which in intArrayOf(WallpaperManager.FLAG_SYSTEM, WallpaperManager.FLAG_LOCK)) {
        val colors = manager.getWallpaperColors(which) ?: continue
        return WallpaperPalette(
            primary = colors.primaryColor.toArgb(),
            secondary = colors.secondaryColor?.toArgb(),
            tertiary = colors.tertiaryColor?.toArgb(),
        )
    }
    return null
}

private fun save(context: Context, palette: WallpaperPalette) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .edit()
        .putInt(KEY_PRIMARY, palette.primary)
        .putInt(KEY_SECONDARY, palette.secondary ?: 0)
        .putInt(KEY_TERTIARY, palette.tertiary ?: 0)
        .putBoolean(KEY_FROM_IMAGE, palette.fromImage)
        .apply()
}

/** 大图按 2 的幂降采样，长边约 512px 就够统计颜色了。 */
private fun sampleSize(width: Int, height: Int): Int {
    if (width <= 0 || height <= 0) return 8
    var sample = 1
    while (maxOf(width, height) / sample > 512) sample *= 2
    return sample
}

private fun Int.toHex(): String = String.format(Locale.US, "#%06X", this and 0xFFFFFF)
