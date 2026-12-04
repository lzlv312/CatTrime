/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.core

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.text.Layout
import android.util.AttributeSet
import android.widget.TextView

/**
 * 按字体自身的行度量把文字块垂直居中，而不是按每条文字的实际墨迹。
 *
 * TextView 默认把行盒（开启 includeFontPadding 时是 font.top..font.bottom）垂直居中，
 * 而 ascent..descent 这个字体盒与行盒上下沿之间各有一段字体留白，两段留白并不相等，
 * CJK 字形因此整体偏下。逐条测量实际墨迹再平移看似能校正，但不同条目的字形不同
 * （引号、括号、下伸字母），行数相同的两个条目会被推到不同高度，第一行留白不一致。
 *
 * 这里只使用与文字内容无关的字体度量：把 ascent..descent 盒在整块行盒里居中。平移量
 * 只由字号、字体与行距决定，单行和多行、内容不同的条目完全相同，因此每个条目的第一
 * 行都从同一高度开始；多行的文字块上下留白一致，单行多出来的空间留在底部（由布局的
 * 顶部对齐保证）。
 */
@SuppressLint("AppCompatCustomView")
class VisualCenterTextView
@JvmOverloads
constructor(
    context: Context,
    attributeSet: AttributeSet? = null,
) : TextView(context, attributeSet) {
    private var cachedLayout: Layout? = null
    private var cachedKey = 0
    private var cachedShift = 0f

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
        // 只依赖字体与行盒几何，文字或布局变化时才重算。
        val key = contentHeight * 17 + width * 13
        if (layout === cachedLayout && key == cachedKey) return cachedShift

        val metrics = paint.fontMetrics
        val firstBaseline = layout.getLineBaseline(0).toFloat()
        val lastBaseline = layout.getLineBaseline(layout.lineCount - 1).toFloat()
        // ascent..descent 盒的中心（相对基线）；行数增加时首尾基线中点只移动行盒增量的一半，
        // 与行盒总高的增量相抵，因此这个平移量不随行数变化。
        val boxCenter = (firstBaseline + lastBaseline) / 2f + (metrics.ascent + metrics.descent) / 2f
        val centered = contentHeight / 2f - boxCenter
        // 不把字体盒推出内容区，避免异常行距或负高度把文字裁掉。
        val minShift = -(firstBaseline + metrics.ascent)
        val maxShift = contentHeight - (lastBaseline + metrics.descent)
        cachedShift = centered.coerceIn(minShift, maxShift)
        cachedLayout = layout
        cachedKey = key
        return cachedShift
    }
}
