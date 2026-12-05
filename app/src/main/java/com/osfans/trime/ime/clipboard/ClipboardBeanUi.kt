/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.content.Context
import android.text.Layout
import android.text.TextUtils
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import com.osfans.trime.R
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.FontManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.core.VisualCenterTextView
import com.osfans.trime.ime.keyboard.GestureFrame
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.imageDrawable
import splitties.views.setPaddingDp

class ClipboardBeanUi(override val ctx: Context, private val theme: Theme) : Ui {
    val textView =
        view(::VisualCenterTextView) {
            minLines = 1
            maxLines = 4
            textSize = 14f
            typeface = FontManager.getTypeface("key_font")
            setPaddingDp(8, 4, 8, 4)
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ColorManager.getColor("key_text_color"))
        }

    val pin =
        imageView {
            imageDrawable =
                drawable(R.drawable.ic_baseline_push_pin_24)!!.apply {
                    setTint(ColorManager.getColor("key_symbol_color"))
                    setAlpha(0.3f)
                }
        }

    /** 来源标记（剪贴板/收藏夹），仅搜索结果里显示；分页列表传 null 时隐藏。 */
    val source =
        imageView {
            alpha = 0.3f
        }

    val layout =
        constraintLayout {
            add(
                textView,
                lParams(matchParent, wrapContent) {
                    topOfParent()
                },
            )
            add(
                pin,
                lParams(dp(12), dp(12)) {
                    topOfParent()
                    endOfParent(dp(2))
                },
            )
            add(
                source,
                lParams(dp(12), dp(12)) {
                    startOfParent(dp(4))
                    topOfParent()
                },
            )
        }

    override val root =
        GestureFrame(ctx).apply {
            isClickable = true
            minimumHeight = dp(30)
            background =
                ColorManager.getDecorDrawable(
                    "key_back_color",
                    "key_border_color",
                    dp(theme.generalStyle.keyBorder),
                    dp(theme.generalStyle.roundCorner),
                )
            add(layout, lParams(matchParent, matchParent))
            layoutParams = lParams(matchParent, wrapContent)
        }

    init {
        // 两个图标都贴住各自那一行的文字：来源在首行，图钉在末行；单行时两者重合，
        // 多行时形成左上与右下的对角。换行、行高变化后都要重算。
        textView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateIconPositions()
        }
    }

    private fun updateIconPositions() {
        val textLayout = textView.layout ?: return
        if (textLayout.lineCount == 0) return
        if (source.visibility == View.VISIBLE) {
            setIconLine(source, textLayout, 0)
        }
        if (pin.visibility == View.VISIBLE) {
            setIconLine(pin, textLayout, textLayout.lineCount - 1)
        }
    }

    /** 把图标垂直居中到 [line] 行文字的行盒上。 */
    private fun setIconLine(icon: View, textLayout: Layout, line: Int) {
        val params = icon.layoutParams as? ConstraintLayout.LayoutParams ?: return
        val iconSize = ctx.dp(12)
        val lineTop = textLayout.getLineTop(line)
        val lineHeight = textLayout.getLineBottom(line) - lineTop
        val margin = (textView.paddingTop + lineTop + (lineHeight - iconSize) / 2).coerceAtLeast(0)
        if (params.topMargin != margin) {
            params.topMargin = margin
            icon.layoutParams = params
        }
    }

    fun setBean(
        text: String,
        pinned: Boolean,
        source: ClipboardSource? = null,
    ) {
        // 来源图标占左侧独立槽位；分页列表没有来源标记，文字仍用原来的边距。
        textView.setPaddingDp(if (source == null) 8 else 20, 4, 8, 4)
        textView.text = text
        pin.visibility = if (pinned) View.VISIBLE else View.GONE
        this.source.visibility = if (source == null) View.GONE else View.VISIBLE
        if (source != null) {
            this.source.setImageResource(source.icon)
            this.source.setColorFilter(ColorManager.getColor("key_symbol_color"))
        }
    }
}
