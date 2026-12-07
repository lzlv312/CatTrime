/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.KeyEvent
import androidx.core.graphics.withSave
import com.mikepenz.iconics.IconicsDrawable
import com.mikepenz.iconics.utils.sizeDp
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.FontManager
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.popup.PopupAction
import com.osfans.trime.ime.popup.PopupDelegate
import com.osfans.trime.util.sp
import splitties.dimensions.dp
import kotlin.math.roundToInt

@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class KeyView(
    context: Context,
    private val key: Key,
    private val keyboard: Keyboard,
    private val keyboardView: KeyboardView,
    private val keyboardActionListener: KeyboardActionListener,
) : GestureFrame(context) {

    private val service: TrimeInputMethodService
        get() = keyboardView.service

    private val popup: PopupDelegate
        get() = keyboardView.popup

    private val rime get() = RimeDaemon.getFirstSessionOrNull()!!

    private val deletedTextBuffer = ArrayDeque<String>()

    private var keyPressed = false
    override fun isPressed(): Boolean = keyPressed

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val symbolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    /**
     * 键内容的 sp 值按悬浮档位收缩（短边百分比），见 [Keyboard.contentScale]。
     * 贴底键盘系数为 1；偏移与字号必须走同一系数，否则缩小的键帽里内容仍会溢出。
     */
    private fun contentSp(value: Float): Float = sp(value) * keyboard.contentScale

    private var cachedIcon: IconicsDrawable? = null
    private var cachedIconName: String? = null

    private val labelFontMetrics = Paint.FontMetrics()
    private var labelMetricsSize = Float.NaN
    private var iconColorFilter: PorterDuffColorFilter? = null
    private var iconColorFilterColor = 0

    private val cachedLocation = intArrayOf(0, 0)
    private val cachedBounds = Rect()
    private val richTextTagRegex = Regex("<(/?b>|/?c(=|>)|/?s(=|>)|/?h(=|>)|/?l>|/?r>)")

    private fun hasRichText(text: String): Boolean = text.indexOf('<') >= 0 && richTextTagRegex.containsMatchIn(text)

    /**
     * 键在窗口坐标系中的可视矩形。
     *
     * 每次读取都重新计算：悬浮拖动/缩放只改 [KeyboardView] 的 translation 与 scale，
     * 不触发布局，缓存下来的矩形会停在移动前的位置，浮层预览和浮层键盘就会错位。
     * [getLocationInWindow] 只把原点变换到窗口坐标，宽高需要补上同一缩放。
     */
    val bounds: Rect
        get() {
            val (x, y) = cachedLocation.also { getLocationInWindow(it) }
            val scaleX = keyboardView.scaleX
            val scaleY = keyboardView.scaleY
            cachedBounds.set(
                x + (key.extraWidthLeft * scaleX).roundToInt(),
                y,
                x + (width * scaleX).roundToInt() - (key.extraWidthRight * scaleX).roundToInt(),
                y + (height * scaleY).roundToInt(),
            )
            return cachedBounds
        }

    init {
        setWillNotDraw(false)
        isRepeatable = key.click?.isRepeatable ?: false
        isSlideCursor = key.click?.isSlideCursor ?: false
        isSlideDelete = key.click?.isSlideDelete ?: false
        hasLongPress = key.hasAction(KeyBehavior.LONG_CLICK)
        hasDouble = key.hasAction(KeyBehavior.DOUBLE_CLICK)
        hasLazyDouble = key.hasAction(KeyBehavior.LAZY_DOUBLE_CLICK)
        hasPopup = key.popup.isNotEmpty()

        onPress = {
            if (keyboard.firstPressedKeyIndex == -1) keyboard.firstPressedKeyIndex = id
            setPressedState(true)
            key.getCode(KeyBehavior.CLICK).let { keyboardActionListener.onPress(it) }
            showPopupPreview()
        }

        onRelease = { behavior, isFromLongPress ->
            if (isFromLongPress) {
                if (hasPopup) {
                    val triggerAction = PopupAction.TriggerAction(id)
                    popup.listener.onPopupAction(triggerAction)
                    triggerAction.outAction?.let { action ->
                        keyboardActionListener.onAction(KeyAction(action))
                        dismissPopupPreview()
                    }
                    setPressedState(false)
                } else if (isRepeatable) {
                    key.getAction(KeyBehavior.CLICK)?.let { processKeyAction(it, KeyBehavior.CLICK) }
                }
            } else {
                when (behavior) {
                    KeyBehavior.CLICK -> {
                        val pressedIdx = keyboard.firstPressedKeyIndex
                        val actionBehavior = if (pressedIdx != -1 && pressedIdx != id) KeyBehavior.COMBO else behavior
                        key.getAction(actionBehavior)?.let { processKeyAction(it, actionBehavior) }
                    }

                    KeyBehavior.DOUBLE_CLICK, KeyBehavior.LAZY_DOUBLE_CLICK,
                    KeyBehavior.SWIPE_UP, KeyBehavior.SWIPE_DOWN, KeyBehavior.SWIPE_LEFT, KeyBehavior.SWIPE_RIGHT,
                    ->
                        key.getAction(behavior)?.let { processKeyAction(it, behavior) }

                    else -> {}
                }

                setPressedState(false)
                dismissPopupPreview()
            }
            if (keyboard.firstPressedKeyIndex == id) keyboard.firstPressedKeyIndex = -1
        }

        onSwipe = { direction ->
            setPressedState(true)
            showPopupPreview(direction)
        }

        onSlide = slide@{ delta, _, _ ->
            if (isSlideCursor) {
                when {
                    delta > 0 -> keyboardActionListener?.onAction(KeyAction("Right"))
                    delta < 0 -> keyboardActionListener?.onAction(KeyAction("Left"))
                }
            } else if (isSlideDelete) {
                // 搜索期间按键归搜索框：滑动删除同样作用于搜索框，不能直接改目标应用。
                if (service.isClipboardSearching) {
                    when {
                        delta < 0 -> {
                            service.deleteClipboardSearchBackward()?.let {
                                deletedTextBuffer.addFirst(it)
                            }
                        }

                        delta > 0 -> {
                            if (deletedTextBuffer.isNotEmpty()) {
                                service.appendClipboardSearchText(deletedTextBuffer.removeFirst())
                            }
                        }
                    }
                    return@slide
                }
                val ic = service.currentInputConnection
                if (ic != null) {
                    when {
                        delta < 0 -> {
                            val beforeText = ic.getTextBeforeCursor(1, 0) ?: ""
                            if (beforeText.isNotEmpty()) {
                                deletedTextBuffer.addFirst(beforeText.toString())
                                ic.deleteSurroundingText(1, 0)
                            }
                        }

                        delta > 0 -> {
                            if (deletedTextBuffer.isNotEmpty()) {
                                ic.commitText(deletedTextBuffer.removeFirst(), 1)
                            }
                        }
                    }
                }
            }
        }

        onLongClick = {
            if (key.popup.isNotEmpty()) {
                dismissPopupPreview()
                showPopupKeyboard()
            } else if (hasLongPress) {
                key.getAction(KeyBehavior.LONG_CLICK)?.let {
                    processKeyAction(it, KeyBehavior.LONG_CLICK)
                    setPressedState(false)
                    dismissPopupPreview()
                }
            }
        }

        onMove = { x, y, isLongPress ->
            if (isLongPress && hasPopup) {
                popup.listener.onPopupAction(PopupAction.ChangeFocusAction(id, x, y))
            }
        }

        onCancel = {
            deletedTextBuffer.clear()
            setPressedState(false)
            dismissPopupPreview()
        }
    }

    fun setPressedState(pressed: Boolean) {
        if (keyPressed != pressed) {
            keyPressed = pressed
            if (pressed) {
                key.onPressed()
            } else {
                key.onReleased()
            }
            invalidate()
        }
    }

    private fun processKeyAction(action: KeyAction, behavior: KeyBehavior) {
        if (action.isModifierKey) {
            keyboard.clickModifierKey(
                action.isShiftLock xor (behavior == KeyBehavior.LONG_CLICK),
                action.modifierKeyOnMask,
            )
            keyboardView.invalidateAllKeys()
            return
        }

        keyboardActionListener.onAction(action)

        val hookArrow = if (keyboardView.hookShiftArrow) {
            when (action.code) {
                in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT -> true
                KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END -> true
                else -> false
            }
        } else {
            false
        }

        if (!hookArrow) {
            if (keyboard.refreshModifier()) {
                keyboardView.invalidateAllKeys()
            }
        }
    }

    private fun showPopupKeyboard() {
        val popupKeys = key.popup
        if (popupKeys.isEmpty()) return

        popup.listener.onPopupAction(
            PopupAction.ShowKeyboardAction(id, popupKeys, bounds),
        )
    }

    private fun showPopupPreview(behavior: KeyBehavior = KeyBehavior.CLICK) {
        if (!keyboardView.popupOnKeyPress) return
        key.getPreviewText(behavior).takeIf { it.isNotEmpty() }?.let { previewText ->
            val context = if (previewText.isIconFont) {
                previewText
            } else {
                String(Character.toChars(previewText.codePointAt(0)))
            }
            popup.listener.onPopupAction(PopupAction.PreviewAction(id, context, bounds))
        }
    }

    private fun dismissPopupPreview() {
        popup.listener.onPopupAction(
            PopupAction.DismissAction(id),
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val totalWidth = key.width + key.extraWidthLeft + key.extraWidthRight
        val desiredWidth = totalWidth + paddingLeft + paddingRight
        val desiredHeight = key.height + paddingTop + paddingBottom

        setMeasuredDimension(
            resolveSize(desiredWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        drawBackground(canvas, key)

        val label = key.getLabel().let {
            if (it == "enter_labels") keyboardView.labelEnter else it
        }

        if (label.isNotEmpty()) {
            drawLabel(canvas, label)
        }

        val symbol = key.symbolLabel
        if (symbol.isNotEmpty()) {
            drawSymbol(canvas, symbol)
        }

        val hint = key.hint
        if (hint.isNotEmpty()) {
            drawSymbol(canvas, hint, isTop = false)
        }
    }

    private fun drawBackground(canvas: Canvas, k: Key) {
        val bg = k.getBackgroundDrawable() ?: return

        if (bg is GradientDrawable) {
            val scale = keyboard.contentScale
            (k.roundCorner ?: keyboard.roundCorner).takeIf { it > 0f }?.let { bg.cornerRadius = dp(it * scale) }
            (k.keyBorder ?: keyboard.keyBorder).takeIf { it > 0 }?.let { bg.setStroke(dp((it * scale).roundToInt()), k.getBorderColor()) }
        }

        bg.setBounds(
            paddingLeft,
            paddingTop,
            width - paddingRight,
            height - paddingBottom,
        )
        bg.draw(canvas)
    }

    private fun drawLabel(canvas: Canvas, label: String) {
        val textColor = key.getTextColor()
        // 键盘级字号已按 contentScale 缩放，逐键覆盖的字号在这里补上同一系数。
        val textSize =
            if (key.keyTextSize > 0) {
                contentSp(key.keyTextSize)
            } else {
                sp(if (label.length > 1 && !label.isIconFont) keyboardView.keyLongTextSize else keyboardView.keyTextSize)
            }

        if (label.isIconFont) {
            drawIcon(canvas, label, textSize.toInt(), textColor, key.keyTextOffsetX, key.keyTextOffsetY)
        } else {
            textPaint.apply {
                color = textColor
                this.textSize = textSize
                typeface = FontManager.getTypeface("key_font")
                clearShadowLayer()
            }

            val centerX = (width - paddingLeft - paddingRight) / 2f + paddingLeft
            val centerY = (height - paddingTop - paddingBottom) / 2f + paddingTop
            if (labelMetricsSize != textSize) {
                textPaint.getFontMetrics(labelFontMetrics)
                labelMetricsSize = textSize
            }
            val adjustmentY = -(labelFontMetrics.ascent + labelFontMetrics.descent) / 2f

            canvas.drawText(label, centerX + contentSp(key.keyTextOffsetX), centerY + adjustmentY + contentSp(key.keyTextOffsetY), textPaint)
        }
    }

    private fun drawIcon(
        canvas: Canvas,
        iconName: String,
        size: Int,
        color: Int,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        isTop: Boolean? = null,
    ) {
        val halfSize = size / 2

        val icon = if (cachedIconName == iconName) {
            cachedIcon!!
        } else {
            IconicsDrawable(context, iconName.toIconName()).apply {
                sizeDp = size
            }.also {
                cachedIcon = it
                cachedIconName = iconName
            }
        }

        if (iconColorFilterColor != color || iconColorFilter == null) {
            iconColorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            iconColorFilterColor = color
        }
        icon.colorFilter = iconColorFilter

        val centerX = (width - paddingLeft - paddingRight) / 2f + paddingLeft + contentSp(offsetX)

        val centerY = when (isTop) {
            true -> paddingTop + halfSize + contentSp(offsetY)
            false -> height - paddingBottom - size + contentSp(offsetY)
            null -> (height - paddingTop - paddingBottom) / 2f + paddingTop + contentSp(offsetY)
        }

        icon.setBounds(
            (centerX - halfSize).toInt(),
            (centerY - halfSize).toInt(),
            (centerX + halfSize).toInt(),
            (centerY + halfSize).toInt(),
        )
        icon.draw(canvas)
    }

    // 拆分、解析与量墨迹都会分配对象，而且每次绘制都要用；按源文本与字号缓存，
    // 键位标签或悬浮档位缩放变化时自然失效。
    private var symbolLinesSource: String? = null
    private var symbolLinesCache: List<String> = emptyList()
    private var symbolMetricsSource: String? = null
    private var symbolMetricsTextSize = 0f
    private var symbolMetricsCache: List<LineMetrics> = emptyList()

    private var richValid = false
    private var richSource: String? = null
    private var richTextSize = 0f
    private var richLinesCache: List<RichTextLine> = emptyList()
    private var richMetricsCache: List<LineMetrics> = emptyList()

    private val inkRect = Rect()

    /**
     * 一行文字的墨迹范围（相对基线）与固定行高。
     *
     * 行高缺省是 1 倍 symbol_text_size，由 <h> 覆盖；文字在行内按墨迹垂直居中，
     * 行高比墨迹还矮时把字形压扁到行高，绝不把行拉高。
     */
    private data class LineMetrics(
        val inkTop: Float,
        val inkBottom: Float,
        val lineHeight: Float,
    ) {
        val inkCenter: Float get() = (inkTop + inkBottom) / 2f

        private val inkHeight: Float get() = inkBottom - inkTop

        /** 行高比墨迹矮时压扁字形的比例，否则 1。 */
        val glyphScale: Float
            get() = if (inkHeight > lineHeight && inkHeight > 0f) lineHeight / inkHeight else 1f
    }

    private fun symbolLinesOf(text: String): List<String> {
        if (symbolLinesSource != text) {
            symbolLinesSource = text
            symbolLinesCache = text.split("\n")
        }
        return symbolLinesCache
    }

    private fun plainMetricsOf(
        source: String,
        lines: List<String>,
        textSize: Float,
    ): List<LineMetrics> {
        if (symbolMetricsSource != source || symbolMetricsTextSize != textSize) {
            symbolMetricsSource = source
            symbolMetricsTextSize = textSize
            symbolMetricsCache = lines.map { plainLineMetrics(it, textSize) }
        }
        return symbolMetricsCache
    }

    private fun plainLineMetrics(
        text: String,
        textSize: Float,
    ): LineMetrics {
        symbolPaint.getTextBounds(text, 0, text.length, inkRect)
        return if (inkRect.isEmpty) {
            // 空行/纯空白没有墨迹，退回字体度量，保留换行本身的间隔含义。
            LineMetrics(symbolPaint.fontMetrics.ascent, symbolPaint.fontMetrics.descent, textSize)
        } else {
            LineMetrics(inkRect.top.toFloat(), inkRect.bottom.toFloat(), textSize)
        }
    }

    /** 解析并量好富文本行，按源文本与字号缓存。 */
    private fun updateRichLayout(text: String, textSize: Float) {
        if (richValid && richSource == text && richTextSize == textSize) return
        val lines = parseRichText(text)
        richLinesCache = lines
        richMetricsCache = lines.map { richLineMetrics(it, textSize) }
        richSource = text
        richTextSize = textSize
        richValid = true
    }

    private fun richLineMetrics(line: RichTextLine, textSize: Float): LineMetrics {
        val lineHeight = textSize * (line.heightScale ?: 1f)
        val baseTypeface = symbolPaint.typeface
        symbolPaint.textSize = textSize
        val baseMetrics = symbolPaint.fontMetrics
        if (line.segments.isEmpty()) {
            return LineMetrics(baseMetrics.ascent, baseMetrics.descent, lineHeight)
        }
        val boldTypeface = Typeface.create(baseTypeface, Typeface.BOLD)
        var top = Float.POSITIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        line.segments.forEach { segment ->
            val segmentScale = segment.scale ?: 1f
            symbolPaint.textSize = textSize * segmentScale
            symbolPaint.typeface = if (segment.bold) boldTypeface else baseTypeface
            symbolPaint.getTextBounds(segment.text, 0, segment.text.length, inkRect)
            if (!inkRect.isEmpty) {
                // 与绘制保持一致：<s> 缩放段会被竖直居中到基准行盒里。
                val adjust =
                    (
                        baseMetrics.ascent + baseMetrics.descent -
                            baseMetrics.ascent * segmentScale - baseMetrics.descent * segmentScale
                        ) / 2f
                top = minOf(top, adjust + inkRect.top)
                bottom = maxOf(bottom, adjust + inkRect.bottom)
            }
        }
        symbolPaint.textSize = textSize
        symbolPaint.typeface = baseTypeface
        return if (top > bottom) {
            LineMetrics(baseMetrics.ascent, baseMetrics.descent, lineHeight)
        } else {
            LineMetrics(top, bottom, lineHeight)
        }
    }

    /** 按固定行高排布各行，文字在行内垂直居中。 */
    private fun calculateBaselines(
        metrics: List<LineMetrics>,
        offsetY: Float,
        isTop: Boolean,
    ): FloatArray {
        val baselines = FloatArray(metrics.size)
        if (metrics.isEmpty()) return baselines
        val offset = contentSp(offsetY)
        if (isTop) {
            // 顶部符号：首行行顶贴 paddingTop，向下逐行堆叠。
            var slotTop = paddingTop + offset
            metrics.forEachIndexed { index, line ->
                baselines[index] = slotTop + line.lineHeight / 2f - line.inkCenter
                slotTop += line.lineHeight
            }
        } else {
            // 底部提示：末行行底贴 paddingBottom，向上逐行堆叠。
            var slotBottom = height - paddingBottom + offset
            for (index in metrics.lastIndex downTo 0) {
                val line = metrics[index]
                baselines[index] = slotBottom - line.lineHeight / 2f - line.inkCenter
                slotBottom -= line.lineHeight
            }
        }
        return baselines
    }

    private fun drawSymbol(canvas: Canvas, text: String, isTop: Boolean = true) {
        if (isTop && keyboardView.hideKeySymbol) return
        if (!isTop && keyboardView.hideKeyHint) return

        val textColor = key.getSymbolColor()
        // 键盘级符号字号已按 contentScale 缩放，逐键覆盖的字号在这里补上同一系数。
        val textSize =
            if (key.symbolTextSize > 0f) {
                contentSp(key.symbolTextSize)
            } else {
                sp(keyboardView.symbolTextSize)
            }
        val offsetX = if (isTop) key.keySymbolOffsetX else key.keyHintOffsetX
        val offsetY = if (isTop) key.keySymbolOffsetY else key.keyHintOffsetY

        if (text.isIconFont) {
            drawIcon(canvas, text, textSize.toInt(), textColor, offsetX, offsetY, isTop)
            return
        }

        symbolPaint.apply {
            color = textColor
            this.textSize = textSize
            typeface = FontManager.getTypeface("symbol_font")
        }

        val centerX = (width - paddingLeft - paddingRight) / 2f + paddingLeft + contentSp(offsetX)

        if (hasRichText(text)) {
            updateRichLayout(text, textSize)
            val baselines = calculateBaselines(richMetricsCache, offsetY, isTop)
            drawRichText(canvas, richLinesCache, richMetricsCache, centerX, baselines)
        } else {
            val lines = symbolLinesOf(text)
            val metrics = plainMetricsOf(text, lines, textSize)
            val baselines = calculateBaselines(metrics, offsetY, isTop)
            lines.forEachIndexed { index, line ->
                canvas.drawText(line, centerX, baselines[index], symbolPaint)
            }
        }
    }

    /**
     * 逐行绘制富文本；行高不够时绕墨迹中心压扁字形。
     */
    private fun drawRichText(
        canvas: Canvas,
        lines: List<RichTextLine>,
        metrics: List<LineMetrics>,
        x: Float,
        baselines: FloatArray,
    ) {
        lines.forEachIndexed { index, line ->
            if (line.segments.isEmpty()) return@forEachIndexed
            val lineMetrics = metrics[index]
            val baseline = baselines[index]
            if (lineMetrics.glyphScale == 1f) {
                drawRichTextLine(canvas, line, x, baseline)
            } else {
                canvas.withSave {
                    // 只压字形不动基线：绕墨迹中心缩放，文字仍居中在那一行里。
                    scale(1f, lineMetrics.glyphScale, 0f, baseline + lineMetrics.inkCenter)
                    drawRichTextLine(this, line, x, baseline)
                }
            }
        }
    }

    /**
     * 绘制带样式的文本行。
     *
     * 先在未平移的内容区里排版：l/r 标签贴边，中间组以内容区中心为目标，只有压到标签时才让位；
     * 三组总宽超过内容区才压缩。最后整行按 offset 统一平移（与纯文本 hint 行为一致）。
     */
    private fun drawRichTextLine(canvas: Canvas, line: RichTextLine, x: Float, y: Float) {
        if (line.segments.isEmpty()) return

        val basePaint = symbolPaint
        val paint = Paint(basePaint)
        val baseTextSize = basePaint.textSize
        val baseAscent = basePaint.fontMetrics.ascent
        val baseDescent = basePaint.fontMetrics.descent
        val boldTypeface = Typeface.create(basePaint.typeface, Typeface.BOLD)

        val leftSegments = mutableListOf<MeasuredSegment>()
        val centerSegments = mutableListOf<MeasuredSegment>()
        val rightSegments = mutableListOf<MeasuredSegment>()
        line.segments.forEach { segment ->
            paint.textSize = segment.scale?.let { baseTextSize * it } ?: baseTextSize
            paint.typeface = if (segment.bold) boldTypeface else basePaint.typeface
            val measured = MeasuredSegment(segment, paint.measureText(segment.text))
            when (segment.alignment) {
                TextAlignment.LEFT -> leftSegments += measured
                TextAlignment.CENTER -> centerSegments += measured
                TextAlignment.RIGHT -> rightSegments += measured
            }
        }

        fun measureWidth(segments: List<MeasuredSegment>): Float {
            var sum = 0f
            segments.forEach { sum += it.width }
            return sum
        }

        val leftWidth = measureWidth(leftSegments)
        val centerWidth = measureWidth(centerSegments)
        val rightWidth = measureWidth(rightSegments)
        val totalWidth = leftWidth + centerWidth + rightWidth

        val contentLeft = paddingLeft.toFloat()
        val contentRight = width - paddingRight.toFloat()
        val contentWidth = (contentRight - contentLeft).coerceAtLeast(0f)
        val contentCenterX = (contentLeft + contentRight) / 2f
        val offsetX = x - contentCenterX
        val aligned = leftSegments.isNotEmpty() || rightSegments.isNotEmpty()
        // 空间够就不压缩：只有三组总宽超过内容区才等比压缩。
        val widthScale =
            if (aligned && totalWidth > contentWidth && totalWidth > 0f) {
                contentWidth / totalWidth
            } else {
                1f
            }
        if (aligned && widthScale <= 0f) return

        val scaledLeft = leftWidth * widthScale
        val scaledCenter = centerWidth * widthScale
        val scaledRight = rightWidth * widthScale

        // 整行先在未平移的内容区里排版：左右标签贴边，中间组优先以键中心居中，
        // 只有会压到标签时才向外挤（挤到贴住为止）。
        val leftStart0 = contentLeft
        val rightStart0 = (contentRight - scaledRight).coerceAtLeast(contentLeft)
        val centeredStart0 = contentCenterX - scaledCenter / 2f
        val minStart0 = contentLeft + scaledLeft
        val maxStart0 = rightStart0 - scaledCenter
        val centerStart0 =
            if (aligned) {
                if (maxStart0 >= minStart0) centeredStart0.coerceIn(minStart0, maxStart0) else minStart0
            } else {
                // 无 l/r 时与纯文本一致：按内容区中心居中，超宽就两侧同时溢出。
                centeredStart0
            }

        // offset 作为整行的统一平移：所有行、所有组一起移动，与纯文本 hint 的「居中 + 平移」一致。
        val leftStart = leftStart0 + offsetX
        val rightStart = rightStart0 + offsetX
        val centerStart = centerStart0 + offsetX

        paint.textAlign = Paint.Align.LEFT

        val drawGroup = { segments: List<MeasuredSegment>, startX: Float ->
            if (segments.isNotEmpty()) {
                canvas.withSave {
                    translate(startX, 0f)
                    if (aligned) scale(widthScale, 1f)
                    var currentX = 0f
                    segments.forEach { measured ->
                        val segment = measured.segment
                        paint.color = basePaint.color
                        paint.textSize = baseTextSize
                        paint.typeface = basePaint.typeface

                        segment.color?.let { paint.color = it }

                        var adjustedY = y
                        segment.scale?.let { segmentScale ->
                            paint.textSize = baseTextSize * segmentScale
                            val scaledAscent = baseAscent * segmentScale
                            val scaledDescent = baseDescent * segmentScale
                            adjustedY = y + (baseAscent + baseDescent - scaledAscent - scaledDescent) / 2
                        }
                        if (segment.bold) {
                            paint.typeface = boldTypeface
                        }

                        drawText(segment.text, currentX, adjustedY, paint)
                        currentX += measured.width
                    }
                }
            }
        }

        // 与纯文本/label 一致：不做额外裁剪，超出键的部分仍可见，便于发现 offset 设置问题。
        drawGroup(leftSegments, leftStart)
        drawGroup(centerSegments, centerStart)
        drawGroup(rightSegments, rightStart)
    }

    /**
     * 解析富文本标签，返回每行的样式分段信息
     */
    private fun parseRichText(text: String): List<RichTextLine> {
        // 先解析出所有分段
        val segments = mutableListOf<StyledSegment>()
        val segmentBuilder = StringBuilder()

        var i = 0
        var currentColor: Int? = null
        var currentScale: Float? = null
        var currentBold = false
        var currentHeightScale: Float? = null
        var currentAlignment = TextAlignment.CENTER
        // <h> 是块级标签：进入/离开各触发一次软断行，与紧邻的 \n 合并。
        var pendingSoftBreak = false

        fun flushSegment() {
            if (segmentBuilder.isNotEmpty()) {
                segments.add(
                    StyledSegment(
                        text = segmentBuilder.toString(),
                        color = currentColor,
                        scale = currentScale,
                        heightScale = currentHeightScale,
                        bold = currentBold,
                        alignment = currentAlignment,
                        breakBefore = pendingSoftBreak,
                    ),
                )
                pendingSoftBreak = false
                segmentBuilder.clear()
            }
        }

        while (i < text.length) {
            when {
                // 处理转义字符（只处理 < > \）
                text[i] == '\\' && i + 1 < text.length -> {
                    val nextChar = text[i + 1]
                    when (nextChar) {
                        '<', '>', '\\' -> {
                            segmentBuilder.append(nextChar)
                            i += 2
                        }

                        else -> {
                            segmentBuilder.append(text[i])
                            i++
                        }
                    }
                }

                // 处理标签
                text[i] == '<' -> {
                    val endTagIndex = text.indexOf('>', i)
                    if (endTagIndex == -1) {
                        segmentBuilder.append(text[i])
                        i++
                        continue
                    }

                    val tagContent = text.substring(i + 1, endTagIndex)

                    // 在标签前保存之前的文本段
                    flushSegment()

                    // 解析标签并更新状态
                    when {
                        tagContent == "b" -> currentBold = true

                        tagContent == "/b" -> currentBold = false

                        tagContent.startsWith("c=") -> {
                            val colorStr = tagContent.substring(2)
                            val color = runCatching { ColorManager.getColor(colorStr) }.getOrNull()
                                ?: runCatching {
                                    android.graphics.Color.parseColor(
                                        if (colorStr.startsWith("#")) colorStr else "#$colorStr",
                                    )
                                }.getOrNull()
                            // 参数无效：按普通文本原样保留，不改动任何样式状态。
                            if (color != null) currentColor = color else segmentBuilder.append("<$tagContent>")
                        }

                        tagContent == "/c" -> currentColor = null

                        tagContent.startsWith("s=") -> {
                            val scale = tagContent.substring(2).toFloatOrNull()
                            // 参数无效：按普通文本原样保留，不改动任何样式状态。
                            if (scale != null && scale > 0f) {
                                currentScale = scale
                            } else {
                                segmentBuilder.append("<$tagContent>")
                            }
                        }

                        tagContent == "/s" -> currentScale = null

                        // <h=x> 定义行高：x 是相对 symbol_text_size 的倍数，行内块，进入/离开都换行。
                        tagContent.startsWith("h=") -> {
                            val heightScale = tagContent.substring(2).toFloatOrNull()?.takeIf { it > 0f }
                            // 参数无效：按普通文本原样保留，不改动行高、不触发断行。
                            if (heightScale != null) {
                                currentHeightScale = heightScale
                                pendingSoftBreak = true
                            } else {
                                segmentBuilder.append("<$tagContent>")
                            }
                        }

                        tagContent == "/h" -> {
                            // 未打开的 </h> 视为无效标签，原样保留，避免误触发断行。
                            if (currentHeightScale != null) {
                                currentHeightScale = null
                                pendingSoftBreak = true
                            } else {
                                segmentBuilder.append("</h>")
                            }
                        }

                        tagContent == "l" -> currentAlignment = TextAlignment.LEFT

                        tagContent == "/l" -> currentAlignment = TextAlignment.CENTER

                        tagContent == "r" -> currentAlignment = TextAlignment.RIGHT

                        tagContent == "/r" -> currentAlignment = TextAlignment.CENTER

                        else -> {
                            // 未知标签，作为普通文本
                            segmentBuilder.append("<$tagContent>")
                        }
                    }

                    i = endTagIndex + 1
                }

                // 普通字符
                else -> {
                    segmentBuilder.append(text[i])
                    i++
                }
            }
        }

        // 保存最后一段
        flushSegment()
        // 按换行符分割成多行
        return buildLines(segments)
    }

    /**
     * 将分段按换行符与 `<h>` 块边界分割成多行。
     *
     * - `<h>` 是块级标签：进入/离开都换行，但只在本行有内容时断（与紧邻的 `\n` 合并，不叠加翻倍）。
     * - `\n` 是硬换行：行首的 `\n` 会保留空行，`\n\n` 会产生一个空白行；末尾不额外追加空行。
     * - 未被 `<h>` 包裹的文字行高为默认 1 倍。
     */
    private fun buildLines(segments: List<StyledSegment>): List<RichTextLine> {
        val lines = mutableListOf<RichTextLine>()
        var currentSegments = mutableListOf<StyledSegment>()
        var currentHeightScale: Float? = null
        // 刚被 <h> 软断行且当前行仍为空，用于与紧邻的 \n 合并成一次换行。
        var softPending = false

        fun pushLine() {
            lines.add(RichTextLine(currentSegments.toList(), currentHeightScale))
            currentSegments = mutableListOf()
            currentHeightScale = null
        }

        // <h> 块边界：只在本行有内容时断行。
        fun softBreak() {
            if (currentSegments.isNotEmpty()) {
                pushLine()
                softPending = true
            }
        }

        // \n：硬换行，行空则产生空白行；紧跟软断行时合并。
        fun hardBreak(blankHeightScale: Float?) {
            if (softPending && currentSegments.isEmpty()) {
                softPending = false
                return
            }
            if (currentSegments.isEmpty() && currentHeightScale == null) {
                currentHeightScale = blankHeightScale
            }
            pushLine()
            softPending = false
        }

        fun addSegment(segment: StyledSegment) {
            currentSegments.add(segment)
            if (currentHeightScale == null) currentHeightScale = segment.heightScale
            softPending = false
        }

        segments.forEach { segment ->
            if (segment.breakBefore) softBreak()
            val parts = segment.text.split("\n")
            parts.forEachIndexed { index, part ->
                if (part.isNotEmpty()) {
                    addSegment(
                        if (part == segment.text) {
                            segment
                        } else {
                            StyledSegment(
                                text = part,
                                color = segment.color,
                                scale = segment.scale,
                                heightScale = segment.heightScale,
                                bold = segment.bold,
                                alignment = segment.alignment,
                            )
                        },
                    )
                }
                if (index < parts.size - 1) hardBreak(segment.heightScale)
            }
        }
        if (currentSegments.isNotEmpty()) pushLine()
        return lines.ifEmpty { listOf(RichTextLine(emptyList())) }
    }
}

private enum class TextAlignment { LEFT, CENTER, RIGHT }

private data class StyledSegment(
    val text: String,
    val color: Int?,
    val scale: Float?,
    val heightScale: Float?,
    val bold: Boolean,
    val alignment: TextAlignment,
    /** <h> 块级边界带来的软断行（当前行有内容时才断）。 */
    val breakBefore: Boolean = false,
)

private data class MeasuredSegment(
    val segment: StyledSegment,
    val width: Float,
)

private data class RichTextLine(
    val segments: List<StyledSegment>,
    /** <h> 指定的行高系数（相对 symbol_text_size），null 表示默认 1 倍。 */
    val heightScale: Float? = null,
)
