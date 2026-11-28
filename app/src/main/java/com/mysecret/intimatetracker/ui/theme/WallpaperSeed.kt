package com.mysecret.intimatetracker.ui.theme

import android.app.WallpaperManager
import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
 * 主色定整套中性/主色的色相；次色与第三色若系统给了，就分别接管 secondary / tertiary 的色相，
 * 让配色更贴近壁纸本身的多色构成 —— 这是 M3 Expressive 里“颜色更丰富”的来源。
 * 取不到颜色时返回 null，调用方回落到系统动态配色 / 品牌种子。
 */
data class WallpaperPalette(
    val primary: Int,
    val secondary: Int? = null,
    val tertiary: Int? = null,
)

private const val PREFS = "theme"
private const val KEY_PRIMARY = "wallpaper_seed"
private const val KEY_SECONDARY = "wallpaper_secondary"
private const val KEY_TERTIARY = "wallpaper_tertiary"
private const val TAG = "WallpaperSeed"

/** 上次算出来的壁纸配色。同步读，冷启动第一帧就能用，避免先闪一下别的配色。 */
fun cachedWallpaperPalette(context: Context): WallpaperPalette? {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val primary = prefs.getInt(KEY_PRIMARY, 0).takeIf { it != 0 } ?: return null
    return WallpaperPalette(
        primary = primary,
        secondary = prefs.getInt(KEY_SECONDARY, 0).takeIf { it != 0 },
        tertiary = prefs.getInt(KEY_TERTIARY, 0).takeIf { it != 0 },
    )
}

/** 只要主色时的便捷读法（设置页的色调预览用）。 */
fun cachedWallpaperSeed(context: Context): Int? = cachedWallpaperPalette(context)?.primary

/** 重新问一次系统（后台线程），拿到颜色就顺手更新缓存。 */
suspend fun resolveWallpaperPalette(context: Context): WallpaperPalette? = withContext(Dispatchers.IO) {
    val palette = runCatching {
        val colors = WallpaperManager.getInstance(context)
            .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            ?: return@runCatching null
        WallpaperPalette(
            primary = colors.primaryColor.toArgb(),
            secondary = colors.secondaryColor?.toArgb(),
            tertiary = colors.tertiaryColor?.toArgb(),
        )
    }
        .onFailure { Log.w(TAG, "读取壁纸配色失败，回落到系统配色", it) }
        .getOrNull() ?: return@withContext null

    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .edit()
        .putInt(KEY_PRIMARY, palette.primary)
        .putInt(KEY_SECONDARY, palette.secondary ?: 0)
        .putInt(KEY_TERTIARY, palette.tertiary ?: 0)
        .apply()
    palette
}
