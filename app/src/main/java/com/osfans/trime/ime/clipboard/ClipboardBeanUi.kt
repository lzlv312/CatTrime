/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.content.Context
import android.text.TextUtils
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.updateLayoutParams
import com.osfans.trime.R
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.FontManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.core.VisualCenterTextView
import com.osfans.trime.ime.keyboard.GestureFrame
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.endToStartOf
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.startToEndOf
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
                lParams(matchConstraints, wrapContent) {
                    topOfParent()
                    startOfParent()
                    endOfParent()
                },
            )
            add(
                pin,
                lParams(dp(12), dp(12)) {
                    centerVertically()
                    endOfParent(dp(6))
                },
            )
            add(
                source,
                lParams(dp(12), dp(12)) {
                    centerVertically()
                    startOfParent(dp(8))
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

    fun setBean(
        text: String,
        pinned: Boolean,
        source: ClipboardSource? = null,
    ) {
        textView.text = text
        pin.visibility = if (pinned) View.VISIBLE else View.GONE
        this.source.visibility = if (source == null) View.GONE else View.VISIBLE
        // 图标边距挂在图标自己身上：有图标时文字让到图标内侧，没有图标时条目
        // 里不留图标位，文字只保留自己的内边距。
        textView.updateLayoutParams<ConstraintLayout.LayoutParams> {
            if (source == null) {
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                startToEnd = ConstraintLayout.LayoutParams.UNSET
            } else {
                startToEndOf(this@ClipboardBeanUi.source, 0)
                startToStart = ConstraintLayout.LayoutParams.UNSET
            }
            if (pinned) {
                endToStartOf(pin, 0)
                endToEnd = ConstraintLayout.LayoutParams.UNSET
            } else {
                endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
                endToStart = ConstraintLayout.LayoutParams.UNSET
            }
        }
        if (source != null) {
            this.source.setImageResource(source.icon)
            this.source.setColorFilter(ColorManager.getColor("key_symbol_color"))
        }
    }
}
