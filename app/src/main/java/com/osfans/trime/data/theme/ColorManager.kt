// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.theme

import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.NinePatch
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.NinePatchDrawable
import android.os.Build
import androidx.annotation.ColorInt
import androidx.annotation.RequiresApi
import androidx.collection.LruCache
import androidx.core.graphics.drawable.toDrawable
import androidx.core.math.MathUtils
import com.osfans.trime.BuildConfig
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.theme.model.ColorScheme
import com.osfans.trime.util.ColorUtils
import com.osfans.trime.util.NinePatchBitmapFactory
import com.osfans.trime.util.WeakHashSet
import com.osfans.trime.util.isNightMode
import timber.log.Timber
import java.io.File

object ColorManager {
    /** Lower bound for [bitmapCache] in KiB, so the background still fits on small heaps. */
    private const val MIN_BITMAP_CACHE_SIZE = 8 * 1024

    /** Longest side of the thumbnail averaged from an image colour value. */
    private const val AVERAGE_SAMPLE_SIZE = 32

    private lateinit var theme: Theme
    private val prefs = ThemeManager.prefs
    private var normalModeColor by prefs.normalModeColor
    private val followSystemDayNight by prefs.followSystemDayNight
    private val backgroundFolder get() = theme.generalStyle.backgroundFolder

    private var isNightMode = false

    private lateinit var _activeColorScheme: ColorScheme

    var activeColorScheme: ColorScheme
        get() = _activeColorScheme
        private set(value) {
            if (this::_activeColorScheme.isInitialized && _activeColorScheme == value) return
            _activeColorScheme = value
            fireChange()
        }

    private var lightModeColorScheme: ColorScheme? = null

    private var darkModeColorScheme: ColorScheme? = null

    private val BuiltinFallbackColors =
        mapOf(
            "candidate_text_color" to "text_color",
            "comment_text_color" to "candidate_text_color",
            "border_color" to "back_color",
            "candidate_separator_color" to "border_color",
            "hilited_text_color" to "text_color",
            "hilited_back_color" to "back_color",
            "hilited_candidate_text_color" to "hilited_text_color",
            "hilited_candidate_back_color" to "hilited_back_color",
            "hilited_candidate_button_color" to "hilited_candidate_back_color",
            "hilited_label_color" to "hilited_candidate_text_color",
            "hilited_comment_text_color" to "comment_text_color",
            "hilited_key_back_color" to "hilited_candidate_back_color",
            "hilited_key_border_color" to "key_border_color",
            "hilited_key_text_color" to "hilited_candidate_text_color",
            "hilited_key_symbol_color" to "hilited_comment_text_color",
            "hilited_off_key_back_color" to "hilited_key_back_color",
            "hilited_on_key_back_color" to "hilited_key_back_color",
            "hilited_off_key_border_color" to "hilited_key_border_color",
            "hilited_on_key_border_color" to "hilited_key_border_color",
            "hilited_off_key_text_color" to "hilited_key_text_color",
            "hilited_on_key_text_color" to "hilited_key_text_color",
            "hilited_off_key_symbol_color" to "hilited_key_symbol_color",
            "hilited_on_key_symbol_color" to "hilited_key_symbol_color",
            "key_back_color" to "back_color",
            "key_border_color" to "border_color",
            "key_text_color" to "candidate_text_color",
            "key_symbol_color" to "comment_text_color",
            "label_color" to "candidate_text_color",
            "off_key_back_color" to "key_back_color",
            "off_key_border_color" to "key_border_color",
            "off_key_text_color" to "key_text_color",
            "off_key_symbol_color" to "key_symbol_color",
            "on_key_back_color" to "hilited_key_back_color",
            "on_key_border_color" to "hilited_key_border_color",
            "on_key_text_color" to "hilited_key_text_color",
            "on_key_symbol_color" to "hilited_key_symbol_color",
            "preview_back_color" to "key_back_color",
            "preview_text_color" to "key_text_color",
            "popup_back_color" to "key_back_color",
            "popup_text_color" to "key_text_color",
            "hilited_popup_back_color" to "hilited_key_back_color",
            "hilited_popup_text_color" to "hilited_key_text_color",
            "shadow_color" to "border_color",
            "root_background" to "back_color",
            "candidate_background" to "back_color",
            "candidate_panel_background" to "candidate_background",
            "candidate_window_background" to "text_back_color",
            "keyboard_back_color" to "border_color",
            "keyboard_background" to "keyboard_back_color",
            "liquid_keyboard_background" to "keyboard_back_color",
            "text_back_color" to "back_color",
            "long_text_color" to "key_text_color",
            "long_text_back_color" to "key_back_color",
        )

    /**
     * Whether the built-in dynamic scheme is the active one.
     *
     * The one scheme that is not the theme's: it paints keys from its own palette by key *kind*
     * (see `KeyPalette`), so a key asks this to know that the colour keys the theme bound to it
     * no longer apply.
     */
    val isDynamicSchemeActive: Boolean
        get() = this::_activeColorScheme.isInitialized && _activeColorScheme.id == DynamicColorScheme.ID

    /**
     * Whether the active colour scheme is the dark one of its day/night pair.
     *
     * The pair relation is the one [evaluateActiveColorScheme] already works with: a scheme that
     * carries `dark_scheme` is the light variant, one that carries `light_scheme` is the dark
     * variant. A scheme carrying both (or neither) is not a variant itself, so the system flag
     * decides, which is also what happens for the dynamic scheme.
     */
    val isDarkSchemeActive: Boolean
        get() {
            if (!this::_activeColorScheme.isInitialized) return isNightMode
            val links = _activeColorScheme.colors
            val hasLight = !links["light_scheme"].isNullOrEmpty()
            val hasDark = !links["dark_scheme"].isNullOrEmpty()
            return when {
                hasLight && !hasDark -> true
                hasDark && !hasLight -> false
                else -> isNightMode
            }
        }

    /**
     * Everything the user can pick between: the theme's presets plus the built-in system dynamic
     * scheme.
     *
     * The dynamic scheme is not a preset, so it has to be appended here — that is what keeps it
     * in the list no matter what a theme's `preset_color_schemes` declares. It deliberately sorts
     * last, and a preset that happens to use its reserved id is dropped, so a theme can neither
     * hide it nor shadow it.
     */
    val availableColorSchemes: List<ColorScheme>
        get() = buildList {
            addAll(theme.colorSchemes)
            if (DynamicColorScheme.isSupported) add(dynamicColorScheme())
        }

    private var bitmapCache: LruCache<String, Bitmap>? = null

    /** Averaged colours of image values, keyed by resolved path; null means undecodable. */
    private val averageColorCache = HashMap<String, Int?>()

    fun interface OnColorChangeListener {
        fun onColorChange(theme: Theme)
    }

    private val onChangeListeners = WeakHashSet<OnColorChangeListener>()

    fun addOnChangedListener(listener: OnColorChangeListener) {
        onChangeListeners.add(listener)
    }

    fun removeOnChangedListener(listener: OnColorChangeListener) {
        onChangeListeners.remove(listener)
    }

    private fun fireChange() {
        onChangeListeners.forEach { it.onColorChange(theme) }
    }

    /**
     * The dynamic scheme for the current day/night state, layered on the theme's own scheme.
     *
     * The base is what keeps a theme's colour keys that the dynamic palette does not name — the
     * 同文风 theme's `bgn` / `bbs` / `benter` / `bkg`, a `candidate_border_color`, a background
     * image — from disappearing when the dynamic scheme is selected.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun dynamicColorScheme(): ColorScheme {
        val base = if (isNightMode) darkModeColorScheme else lightModeColorScheme
        return DynamicColorScheme.create(
            isNightMode,
            base ?: colorScheme("default") ?: theme.colorSchemes.first(),
        )
    }

    private fun colorScheme(id: String): ColorScheme? = if (id == DynamicColorScheme.ID && DynamicColorScheme.isSupported) {
        // 动态方案跟随系统深浅色，每次解析都按当前模式生成
        dynamicColorScheme()
    } else {
        theme.colorSchemes.find { it.id == id }
    }

    fun init(configuration: Configuration) {
        isNightMode = configuration.isNightMode()
        activeColorScheme = evaluateActiveColorScheme()

        // Entries are decoded at their drawn size now, so a smaller cap is
        // enough; the floor keeps the background from being evicted on small heaps.
        val maxMemory = Runtime.getRuntime().maxMemory() / 1024
        val cacheSize = maxOf(maxMemory / 16, MIN_BITMAP_CACHE_SIZE.toLong())
        bitmapCache =
            object : LruCache<String, Bitmap>(cacheSize.toInt()) {
                override fun sizeOf(
                    key: String,
                    value: Bitmap,
                ): Int = value.byteCount / 1024
            }
    }

    fun onSystemNightModeChange(isNight: Boolean) {
        isNightMode = isNight
        activeColorScheme = evaluateActiveColorScheme()
    }

    private fun evaluateActiveColorScheme(): ColorScheme {
        // 动态配色方案本身自适应深浅色，直接返回，跳过 light/dark 级联
        if (normalModeColor == DynamicColorScheme.ID && DynamicColorScheme.isSupported) {
            return dynamicColorScheme()
        }
        return when {
            followSystemDayNight -> {
                val defaultModeScheme = if (isNightMode) darkModeColorScheme else lightModeColorScheme

                fun resolveScheme(id: String?) = id?.let { colorScheme(it) } ?: defaultModeScheme

                colorScheme(normalModeColor)?.let { userScheme ->
                    val lightSchemeId = userScheme.colors["light_scheme"]
                    val darkSchemeId = userScheme.colors["dark_scheme"]

                    when {
                        lightSchemeId != null && darkSchemeId != null ->
                            // 如果两者都指定了，根据当前模式选择对应的配色
                            resolveScheme(if (isNightMode) darkSchemeId else lightSchemeId)

                        lightSchemeId != null ->
                            // 如果只指定了light_scheme，说明是暗色方案
                            if (isNightMode) userScheme else resolveScheme(lightSchemeId)

                        darkSchemeId != null ->
                            // 如果只指定了dark_scheme，说明是亮色方案
                            if (isNightMode) resolveScheme(darkSchemeId) else userScheme

                        else -> defaultModeScheme
                    }
                } ?: defaultModeScheme
            }

            else -> colorScheme(normalModeColor)
        } ?: colorScheme("default") ?: theme.colorSchemes.first()
    }

    /** 每次切换主题后，都要调用此函数，初始化配色 */
    fun switchTheme(theme: Theme) {
        bitmapCache?.evictAll()
        averageColorCache.clear()
        this.theme = theme
        val defaultScheme = colorScheme("default") ?: theme.colorSchemes.first()
        lightModeColorScheme = defaultScheme.colors["light_scheme"]?.let { colorScheme(it) }
        darkModeColorScheme = defaultScheme.colors["dark_scheme"]?.let { colorScheme(it) }
        activeColorScheme = evaluateActiveColorScheme()
    }

    fun setColorScheme(scheme: ColorScheme) {
        activeColorScheme = scheme
        normalModeColor = scheme.id
    }

    @ColorInt
    private fun resolveColor(key: String): Int {
        val color =
            try {
                resolveValue(key) { value ->
                    ColorUtils.parseColor(value)
                }
            } catch (_: IllegalArgumentException) {
                ColorUtils.parseColor(key)
            }
        return color
    }

    private fun resolveDrawable(
        key: String,
        targetWidth: Int = 0,
        targetHeight: Int = 0,
    ): Drawable? {
        val drawable =
            try {
                resolveValue(key) { value ->
                    parseDrawable(value, targetWidth, targetHeight)
                }
            } catch (_: IllegalArgumentException) {
                parseDrawable(key, targetWidth, targetHeight)
            }
        return drawable
    }

    private inline fun <T> resolveValue(
        key: String,
        parser: (String) -> T,
    ): T {
        var currentKey = key
        // 回退链来自主题配置，可能成环；没有访问集合时循环会卡死 UI 线程。
        val visited = mutableSetOf<String>()

        while (visited.add(currentKey)) {
            val target = activeColorScheme.colors[currentKey]
            if (!target.isNullOrEmpty()) {
                if (BuildConfig.DEBUG) Timber.d("current: $currentKey, origin: $key, target: $target")
                return parser(target)
            }
            val fallback = theme.fallbackColors[currentKey]
            if (!fallback.isNullOrEmpty()) {
                currentKey = fallback
                continue
            }
            val altFallback = BuiltinFallbackColors[currentKey]
            if (!altFallback.isNullOrEmpty()) {
                currentKey = altFallback
            } else {
                throw IllegalArgumentException("$key not found")
            }
        }
        throw IllegalArgumentException("$key not found")
    }

    private fun parseDrawable(
        value: String,
        targetWidth: Int = 0,
        targetHeight: Int = 0,
    ): Drawable? {
        if (value.isEmpty()) return null
        if (SUPPORTED_IMG_FORMATS.any { value.endsWith(it) }) {
            val path = resolveImageFilePath(value)
            val isNinePatch = path.endsWith(".9.png")
            // A nine-patch carries its slice geometry in the PNG itself, so it has
            // to keep its original resolution; sampling it would break the chunks.
            val bitmap =
                loadBitmap(
                    path,
                    if (isNinePatch) 0 else targetWidth,
                    if (isNinePatch) 0 else targetHeight,
                ) ?: return null
            if (isNinePatch) {
                val chunk = bitmap.ninePatchChunk
                return if (NinePatch.isNinePatchChunk(chunk)) {
                    // for compiled nine patch image
                    NinePatchDrawable(Resources.getSystem(), bitmap, chunk, Rect(), null)
                } else {
                    // for source nine patch image
                    NinePatchBitmapFactory.createNinePatchDrawable(Resources.getSystem(), bitmap)
                }
            }
            return bitmap.toDrawable(Resources.getSystem())
        } else {
            val color =
                try {
                    ColorUtils.parseColor(value)
                } catch (_: Exception) {
                    Color.TRANSPARENT
                }
            return GradientDrawable().apply { setColor(color) }
        }
    }

    /**
     * The decoded [path], sampled down to [targetWidth] x [targetHeight] when both
     * are positive. The cache key includes the size, so one file used as both the
     * background and a key background does not thrash a single entry.
     */
    private fun loadBitmap(
        path: String,
        targetWidth: Int,
        targetHeight: Int,
    ): Bitmap? {
        val scaled = targetWidth > 0 && targetHeight > 0
        val cacheKey = if (scaled) "$path@${targetWidth}x$targetHeight" else path
        bitmapCache?.get(cacheKey)?.let { return it }
        val file = File(path)
        if (!file.isFile) return null
        val bitmap =
            if (scaled) {
                runCatching { decodeScaledBitmap(file, targetWidth, targetHeight) }.getOrNull()
            } else {
                BitmapFactory.decodeFile(path)
            }
        if (bitmap == null) return null
        bitmapCache?.put(cacheKey, bitmap)
        return bitmap
    }

    /** Decodes [file] so that it still covers the target, matching `CENTER_CROP`; never upscales. */
    private fun decodeScaledBitmap(
        file: File,
        targetWidth: Int,
        targetHeight: Int,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val srcWidth = bounds.outWidth
        val srcHeight = bounds.outHeight
        if (srcWidth <= 0 || srcHeight <= 0) return null
        val (width, height) = BitmapSampling.coverSize(srcWidth, srcHeight, targetWidth, targetHeight)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ ->
                decoder.setTargetSize(width, height)
            }
        } else {
            val options =
                BitmapFactory.Options().apply {
                    inSampleSize =
                        BitmapSampling.calculateSampleSize(srcWidth, srcHeight, targetWidth, targetHeight)
                }
            val sampled = BitmapFactory.decodeFile(file.path, options) ?: return null
            if (sampled.width == width && sampled.height == height) {
                sampled
            } else {
                Bitmap.createScaledBitmap(sampled, width, height, true).also { scaled ->
                    if (scaled !== sampled) sampled.recycle()
                }
            }
        }
    }

    private fun resolveImageFilePath(value: String): String {
        val default = DataManager.userDataDir.resolve("backgrounds/$backgroundFolder/$value")
        if (!default.exists()) {
            val fallback = DataManager.userDataDir.resolve("backgrounds/$value")
            if (fallback.exists()) return fallback.absolutePath
        }
        return default.absolutePath
    }

    @ColorInt
    fun getColor(key: String): Int = resolveColor(key)

    /**
     * Resolves [key], decoding an image asset at [targetWidth] x [targetHeight]
     * when the caller knows the size it will be drawn at.
     */
    fun getDrawable(
        key: String,
        targetWidth: Int = 0,
        targetHeight: Int = 0,
    ): Drawable? = resolveDrawable(key, targetWidth, targetHeight)

    /**
     * 取主题键的代表纯色：纯色值原样解析；图片值则取缩略图的平均色。
     *
     * 键盘背景、按键背景在主题里都允许配置图片，只能铺纯色的容器（如剪贴板搜索
     * 面板）无法直接使用图片；退回与主题无关的系统表面色又会突兀，因此用图片自身
     * 的平均色调补齐，颜色仍随主题与配色方案变化。
     */
    @ColorInt
    fun getColorOrAverage(key: String): Int? {
        val value =
            try {
                resolveValue(key) { it }
            } catch (_: IllegalArgumentException) {
                return null
            }
        if (SUPPORTED_IMG_FORMATS.none { value.endsWith(it) }) {
            return runCatching { ColorUtils.parseColor(value) }.getOrNull()
        }
        return averageColor(resolveImageFilePath(value))
    }

    private fun averageColor(path: String): Int? {
        if (averageColorCache.containsKey(path)) return averageColorCache[path]
        val color = decodeAverageColor(path)
        averageColorCache[path] = color
        return color
    }

    /** Averages [path] at thumbnail size; transparent pixels are skipped. */
    private fun decodeAverageColor(path: String): Int? {
        val file = File(path)
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val srcWidth = bounds.outWidth
        val srcHeight = bounds.outHeight
        if (srcWidth <= 0 || srcHeight <= 0) return null
        val options =
            BitmapFactory.Options().apply {
                inSampleSize =
                    BitmapSampling.calculateSampleSize(
                        srcWidth,
                        srcHeight,
                        AVERAGE_SAMPLE_SIZE,
                        AVERAGE_SAMPLE_SIZE,
                    )
            }
        val bitmap =
            runCatching { BitmapFactory.decodeFile(file.path, options) }.getOrNull()
                ?: return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        bitmap.recycle()
        var red = 0L
        var green = 0L
        var blue = 0L
        var weight = 0L
        for (pixel in pixels) {
            val alpha = pixel ushr 24
            if (alpha == 0) continue
            red += ((pixel shr 16) and 0xFF) * alpha
            green += ((pixel shr 8) and 0xFF) * alpha
            blue += (pixel and 0xFF) * alpha
            weight += alpha
        }
        if (weight == 0L) return null
        return Color.rgb((red / weight).toInt(), (green / weight).toInt(), (blue / weight).toInt())
    }

    fun getDecorDrawable(
        colorKey: String,
        borderColorKey: String? = null,
        borderPx: Int = 0,
        cornerRadius: Float = 0f,
        alpha: Int = 255,
    ): Drawable? = when (val drawable = getDrawable(colorKey)) {
        is GradientDrawable ->
            drawable.also {
                it.cornerRadius = cornerRadius
                it.alpha = MathUtils.clamp(alpha, 0, 255)
                if (!borderColorKey.isNullOrEmpty()) {
                    try {
                        val borderColor = getColor(borderColorKey)
                        it.setStroke(borderPx, borderColor)
                    } catch (_: Exception) {
                    }
                }
            }

        else -> drawable?.also { it.alpha = MathUtils.clamp(alpha, 0, 255) }
    }

    private val SUPPORTED_IMG_FORMATS = arrayOf(".png", ".webp", ".jpg", ".gif")
}
