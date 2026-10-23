/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.core

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.text.Layout
import android.text.Spanned
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import android.util.AttributeSet
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

/**
 * 按墨迹而不是行盒做垂直居中的 TextView。
 *
 * TextView 默认把行盒（ascent..descent，含字体内边距时是 top..bottom）垂直居中，而 CJK
 * 字形墨迹在行盒内天然偏下：单行条目呈现「上留白多、下留白少」；多行的行距又会把这个
 * 偏差按行累积，所以任何固定像素的基线偏移都只能校正其中一种形态。
 *
 * 这里在绘制时读取 [Layout] 的真实行基线与每段文字（含 [MetricAffectingSpan] 的不同
 * 字号/字体）的墨迹包围盒，算出整块墨迹中心与内容区中心的差，再把画布整体平移。只移
 * 文字，背景与内边距保持原位；多行、带 span 的候选条目同样适用。
 */
@SuppressLint("AppCompatCustomView")
class VisualCenterTextView
@JvmOverloads
constructor(
    context: Context,
    attributeSet: AttributeSet? = null,
) : TextView(context, attributeSet) {
    private var cachedLayout: Layout? = null
    private var cachedText: CharSequence? = null
    private var cachedKey = 0
    private var cachedShift = 0f

    private val runPaint = TextPaint()
    private val inkBounds = Rect()

    override fun onDraw(canvas: Canvas) {
        val shift = shiftY()
        if (shift == 0f) {
            super.onDraw(canvas)
            return
        }
        canvas.save()
        canvas.translate(0f, shift)
        super.onDraw(canvas)
        canvas.restore()
    }

    private fun shiftY(): Float {
        val layout = this.layout ?: return 0f
        val contentHeight = height - paddingTop - paddingBottom
        if (layout.lineCount == 0 || contentHeight <= 0) return 0f
        val content = text ?: return 0f
        // 只有文字、布局或可用宽度变化时才重新量墨迹；其余每一帧仅做几次比较。
        val key = contentHeight * 17 + width * 13
        if (layout === cachedLayout && content === cachedText && key == cachedKey) return cachedShift
        val source = content.toString()

        val spanned = text as? Spanned
        val base = TextPaint(paint)
        var inkTop = Float.POSITIVE_INFINITY
        var inkBottom = Float.NEGATIVE_INFINITY
        for (line in 0 until layout.lineCount) {
            val lineStart = layout.getLineStart(line)
            var lineEnd = layout.getLineEnd(line)
            // 行尾换行符没有字形，量进包围盒会凭空拉低墨迹底边。
            while (lineEnd > lineStart && (source[lineEnd - 1] == '\n' || source[lineEnd - 1] == '\r')) {
                lineEnd--
            }
            if (lineEnd <= lineStart) continue
            val baseline = layout.getLineBaseline(line).toFloat()
            var start = lineStart
            while (start < lineEnd) {
                val end = spanned?.nextSpanTransition(start, lineEnd, MetricAffectingSpan::class.java) ?: lineEnd
                if (end <= start) break
                runPaint.set(base)
                if (spanned != null) {
                    spanned.getSpans(start, end, MetricAffectingSpan::class.java)
                        .forEach { it.updateDrawState(runPaint) }
                }
                val run = source.substring(start, end)
                runPaint.getTextBounds(run, 0, run.length, inkBounds)
                // 纯空白（含 span 之间的分隔空格）没有墨迹，不能参与取并集。
                if (!inkBounds.isEmpty) {
                    inkTop = min(inkTop, baseline + inkBounds.top)
                    inkBottom = max(inkBottom, baseline + inkBounds.bottom)
                }
                start = end
            }
        }
        cachedLayout = layout
        cachedText = content
        cachedKey = key
        cachedShift =
            if (inkTop > inkBottom) {
                0f
            } else {
                contentHeight / 2f - (inkTop + inkBottom) / 2f
            }
        return cachedShift
    }
}
