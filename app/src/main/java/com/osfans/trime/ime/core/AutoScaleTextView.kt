/*
 * SPDX-FileCopyrightText: 2015 - 2024 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.osfans.trime.ime.core

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.widget.TextView
import androidx.core.graphics.withSave
import java.text.BreakIterator
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@SuppressLint("AppCompatCustomView")
class AutoScaleTextView
@JvmOverloads
constructor(
    context: Context?,
    attributeSet: AttributeSet? = null,
) : TextView(context, attributeSet) {
    enum class Mode {
        /**
         * do not scale or ellipse text, overflow when cannot fit width
         */
        None,

        /**
         * only scale in X axis, makes text looks "condensed" or "slim"
         */
        Horizontal,

        /**
         * scale both in X and Y axis, align center vertically
         */
        Proportional,
    }

    var scaleMode = Mode.None

    /**
     * 宽度放不下时先折行，整个文本块仍超出可用高度才缩小字号。
     *
     * 只在 [Mode.Proportional] 下生效。弹窗按键这类容器窄而高，单行直接缩放会把长标签
     * 压成一排小点；先折行能把容器的高度用起来。折行后每行在内容区水平居中，整块在
     * 内容区垂直居中，墨迹留白由字体行盒自带的行距提供；需要缩小时取仍能放下的最大字号，
     * 并按缩小后的行宽重新断行。
     */
    var wrapBeforeScale = false

    var centerVisualBounds = false

    private lateinit var text: CharSequence

    private var needsMeasureText = true
    private val fontMetrics = Paint.FontMetrics()
    private val textBounds = Rect()
    private val visualBounds = Rect()

    private var needsCalculateTransform = true
    private var translateY = 0.0f
    private var translateX = 0.0f
    private var textScaleX = 1.0f
    private var textScaleY = 1.0f

    /** 折行结果；null 表示当前走单行（含单行缩放）路径。 */
    private var wrappedLines: List<String>? = null
    private var wrappedLineHeight = 0f
    private var wrappedBlockTop = 0f
    private var wrappedScale = 1f

    /** 字素簇边界，仅 UI 线程使用且只有启用折行的视图会用到；每次折行前 [BreakIterator.setText] 绑定当前文本。 */
    private val graphemeBoundaries by lazy(LazyThreadSafetyMode.NONE) {
        BreakIterator.getCharacterInstance()
    }

    override fun setText(
        charSequence: CharSequence?,
        bufferType: BufferType,
    ) {
        // setText can be called in super constructor
        if (!::text.isInitialized || charSequence == null || !text.contentEquals(charSequence)) {
            needsMeasureText = true
            needsCalculateTransform = true
            text = charSequence ?: ""
            requestLayout()
            invalidate()
        }
    }

    // setText can be called from the super constructor, so the backing field may
    // still be unset when the framework reads the text back.
    override fun getText(): CharSequence = if (::text.isInitialized) text else ""

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val heightSize = MeasureSpec.getSize(heightMeasureSpec)
        val width = measureTextBounds().width() + paddingLeft + paddingRight
        val height = ceil(fontMetrics.bottom - fontMetrics.top + paddingTop + paddingBottom).toInt()
        val maxHeight = if (maxHeight >= 0) maxHeight else Int.MAX_VALUE
        val maxWidth = if (maxWidth >= 0) maxWidth else Int.MAX_VALUE
        val measuredWidth = measure(widthMode, widthSize, min(max(width, minimumWidth), maxWidth))
        // 折行模式下把折行后的块高报给父容器，多出来的行才有地方画；
        // 高度已由父容器定死时该值会被 measure() 忽略，无需为此再折一次行。
        val wrappedHeight =
            if (heightMode != MeasureSpec.EXACTLY && canWrapLines()) {
                wrappedBlockHeight(measuredWidth) ?: 0
            } else {
                0
            }
        val desiredHeight = max(height, wrappedHeight)
        val measuredHeight = measure(heightMode, heightSize, min(max(desiredHeight, minimumHeight), maxHeight))
        setMeasuredDimension(measuredWidth, measuredHeight)
        calculateTransform(measuredWidth, measuredHeight)
        needsCalculateTransform = false
    }

    private fun measure(
        specMode: Int,
        specSize: Int,
        calculatedSize: Int,
    ): Int = when (specMode) {
        MeasureSpec.EXACTLY -> specSize
        MeasureSpec.AT_MOST -> min(calculatedSize, specSize)
        else -> calculatedSize
    }

    private fun measureTextBounds(): Rect {
        if (needsMeasureText) {
            val paint = paint
            paint.getFontMetrics(fontMetrics)
            if (centerVisualBounds) {
                paint.getTextBounds(text, 0, text.length, visualBounds)
            }
            val codePointCount = Character.codePointCount(text, 0, text.length)
            if (codePointCount == 1) {
                // use actual text bounds when there is only one "character",
                // eg. full-width punctuation
                CharArray(text.length).also {
                    TextUtils.getChars(text, 0, text.length, it, 0)
                    paint.getTextBounds(it, 0, text.length, textBounds)
                }
            } else {
                textBounds.set(
                    // left =
                    0,
                    // top =
                    floor(fontMetrics.top).toInt(),
                    // right =
                    ceil(paint.measureText(text, 0, text.length)).toInt(),
                    // bottom =
                    ceil(fontMetrics.bottom).toInt(),
                )
            }
            needsMeasureText = false
        }
        return textBounds
    }

    /** 折行只在等比缩放模式下有意义：其他模式本来就不按容器高度压缩文本。 */
    private fun canWrapLines(): Boolean = wrapBeforeScale && scaleMode == Mode.Proportional

    /** 按可用宽度折行后的文本块高度（含内边距）；单行放得下或宽度未知时返回 null。 */
    private fun wrappedBlockHeight(viewWidth: Int): Int? {
        val contentWidth = viewWidth - paddingLeft - paddingRight
        if (contentWidth <= 0) return null
        val lines = breakIntoLines(contentWidth)
        if (lines.size <= 1) return null
        val lineHeight = ceil(fontMetrics.bottom - fontMetrics.top).toInt()
        return lines.size * lineHeight + paddingTop + paddingBottom
    }

    /**
     * 把文本按 [contentWidth] 贪心折成多行。
     *
     * 行尾按字素簇回退，组合附加符与 ZWJ 组合 emoji 不会拆到下一行；单个字素簇比整行还宽时
     * 独占一行，否则会因宽度为 0 死循环；换行符只断行，不画进任何一行。
     */
    private fun breakIntoLines(contentWidth: Int): List<String> {
        val textLength = text.length
        val lines = mutableListOf<String>()
        graphemeBoundaries.setText(text.toString())
        var start = 0
        while (start < textLength) {
            if (text[start] == '\n') {
                lines += ""
                start++
                continue
            }
            val newline = TextUtils.indexOf(text, '\n', start).takeIf { it >= 0 } ?: textLength
            var end = start + paint.breakText(text, start, newline, true, contentWidth.toFloat(), null)
            if (end in (start + 1) until newline && !graphemeBoundaries.isBoundary(end)) {
                end = graphemeBoundaries.preceding(end)
            }
            if (end <= start) {
                end = graphemeBoundaries.following(start)
                if (end <= start) end = start + Character.charCount(Character.codePointAt(text, start))
                end = end.coerceAtMost(newline)
            }
            lines += text.subSequence(start, end).toString()
            start = if (end < newline) end else newline + 1
        }
        return lines
    }

    /**
     * 折行落位：先在原字号下折行，块高放得下就直接用；放不下则求能放下的最大缩放比，
     * 按缩放后的行宽重新折行后再整块等比缩小。
     *
     * 缩小字号后每行能容纳更多字符，因此缩放时需要重算断行；否则会固守原字号下的断点，
     * 把本可两行放下的标签压成更小的多行。返回 false 表示无需折行（单行即可或容器过矮），
     * 交回单行缩放路径。
     */
    private fun tryWrapLines(
        contentWidth: Int,
        contentHeight: Int,
    ): Boolean {
        val lineHeight = fontMetrics.bottom - fontMetrics.top
        var lines = breakIntoLines(contentWidth)
        if (lines.size <= 1) return false
        var scale = 1f
        if (lines.size * lineHeight > contentHeight) {
            // 二分查找能放下的最大缩放比；0.05 下限避免除零，8 次迭代精度约 0.4%。
            var low = 0.05f
            var high = 1f
            repeat(8) {
                val mid = (low + high) / 2f
                val midLines = breakIntoLines((contentWidth / mid).toInt().coerceAtLeast(1))
                if (midLines.size * lineHeight * mid <= contentHeight) {
                    low = mid
                } else {
                    high = mid
                }
            }
            scale = low
            lines = breakIntoLines((contentWidth / scale).toInt().coerceAtLeast(1))
            // 缩到能单行放下时没有折行收益，块高仍超出说明容器过矮，都交回单行缩放。
            if (lines.size <= 1 || lines.size * lineHeight * scale > contentHeight) return false
        }
        wrappedLines = lines
        wrappedLineHeight = lineHeight
        wrappedScale = scale
        wrappedBlockTop = paddingTop + (contentHeight - lines.size * lineHeight * scale) / 2f
        textScaleX = scale
        textScaleY = scale
        translateX = 0f
        translateY = 0f
        return true
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        needsCalculateTransform = true
        needsMeasureText = true
    }

    override fun onLayout(
        changed: Boolean,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ) {
        if (needsCalculateTransform) {
            calculateTransform(right - left, bottom - top)
            needsCalculateTransform = false
        }
    }

    private fun calculateTransform(
        viewWidth: Int,
        viewHeight: Int,
    ) {
        val contentWidth = viewWidth - paddingLeft - paddingRight
        val contentHeight = viewHeight - paddingTop - paddingBottom
        measureTextBounds()
        val textWidth = textBounds.width()
        val textHeight = textBounds.height()

        // 折行优先：宽度放不下时先把文本折成多行，块高仍超出可用高度才整块等比缩小。
        if (canWrapLines() && contentWidth > 0 && contentHeight > 0 && textWidth > contentWidth) {
            if (tryWrapLines(contentWidth, contentHeight)) return
        }
        wrappedLines = null

        // Prevent division by zero: if text dimensions are zero
        if (textWidth == 0 || textHeight == 0) {
            textScaleX = 1.0f
            textScaleY = 1.0f
            translateX = 0f
            translateY = 0f
            return
        }

        @SuppressLint("RtlHardcoded")
        val shouldAlignLeft = gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.LEFT

        if (textWidth > contentWidth || textHeight > contentHeight) {
            when (scaleMode) {
                Mode.None -> {
                    textScaleX = 1.0f
                    textScaleY = 1.0f
                    translateX = calculateTranslateX(contentWidth, textWidth, 1.0f, shouldAlignLeft)
                }

                Mode.Horizontal -> {
                    textScaleX = contentWidth.toFloat() / textWidth.toFloat()
                    textScaleY = 1.0f
                    translateX = calculateTranslateX(contentWidth, textWidth, textScaleX, shouldAlignLeft)
                }

                Mode.Proportional -> {
                    val textXScale = contentWidth.toFloat() / textWidth.toFloat()
                    val textYScale = contentHeight.toFloat() / textHeight.toFloat()
                    val textScale = min(textXScale, textYScale)
                    textScaleX = textScale
                    textScaleY = textScale
                    translateX = calculateTranslateX(contentWidth, textWidth, textScaleX, shouldAlignLeft)
                }
            }
        } else {
            translateX = calculateTranslateX(contentWidth, textWidth, 1.0f, shouldAlignLeft)
            textScaleX = 1.0f
            textScaleY = 1.0f
        }
        val textCenterY =
            if (centerVisualBounds) {
                // 测高仍保留 top/bottom；绘制只把实际墨迹中心移回内容中心。
                (visualBounds.top + visualBounds.bottom) / 2f
            } else {
                (fontMetrics.ascent + fontMetrics.descent) / 2f
            }
        translateY = paddingTop + contentHeight / 2f - textCenterY * textScaleY
    }

    private fun calculateTranslateX(
        contentWidth: Int,
        textWidth: Int,
        scaleX: Float,
        shouldAlignLeft: Boolean,
    ): Float {
        val scaledTextWidth = textWidth * scaleX
        val startX = if (shouldAlignLeft) {
            paddingLeft.toFloat()
        } else {
            paddingLeft.toFloat() + (contentWidth - scaledTextWidth) / 2.0f
        }
        return (startX - textBounds.left) / scaleX
    }

    override fun onDraw(canvas: Canvas) {
        if (needsCalculateTransform) {
            calculateTransform(width, height)
            needsCalculateTransform = false
        }
        val paint = paint
        paint.color = currentTextColor
        canvas.withSave {
            translate(scrollX.toFloat(), scrollY.toFloat())
            val lines = wrappedLines
            if (lines != null) {
                // 折行块：块顶对齐 wrappedBlockTop，逐行在内容区水平居中绘制。
                val contentWidth = width - paddingLeft - paddingRight
                val centerX = paddingLeft + contentWidth / 2f

                @SuppressLint("RtlHardcoded")
                val shouldAlignLeft = gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.LEFT
                val pivotX = if (shouldAlignLeft) paddingLeft.toFloat() else centerX
                save()
                // 先移到块顶，再以块顶为纵向锚点缩放，避免缩放把整块往上带。
                translate(0f, wrappedBlockTop)
                scale(wrappedScale, wrappedScale, pivotX, 0f)
                var baseline = -fontMetrics.top
                for (line in lines) {
                    val x =
                        if (shouldAlignLeft) {
                            paddingLeft.toFloat()
                        } else {
                            centerX - paint.measureText(line) / 2f
                        }
                    drawText(line, x, baseline, paint)
                    baseline += wrappedLineHeight
                }
                restore()
            } else {
                scale(textScaleX, textScaleY, 0f, translateY)
                translate(translateX, translateY)
                drawText(text, 0, text.length, 0f, 0f, paint)
            }
        }
    }

    override fun getTextScaleX(): Float = textScaleX

    override fun getBaseline(): Int {
        if (centerVisualBounds) return translateY.roundToInt()
        val blockOffset = if (wrappedLines != null) wrappedBlockTop else 0f
        val baseline = blockOffset - fontMetrics.top * textScaleY
        // Prevent NaN or Infinity from causing crash
        return if (baseline.isNaN() || baseline.isInfinite()) {
            super.getBaseline()
        } else {
            baseline.roundToInt()
        }
    }
}
