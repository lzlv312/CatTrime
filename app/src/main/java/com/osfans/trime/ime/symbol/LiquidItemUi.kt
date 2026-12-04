/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.symbol

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.widget.ImageView
import androidx.core.view.isVisible
import com.mikepenz.iconics.IconicsDrawable
import com.mikepenz.iconics.utils.sizeDp
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.FontManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.core.AutoScaleTextView
import com.osfans.trime.ime.keyboard.GestureFrame
import com.osfans.trime.ime.keyboard.isIconFont
import com.osfans.trime.ime.keyboard.toIconName
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.setPaddingDp

class LiquidItemUi(
    override val ctx: Context,
    private val theme: Theme,
) : Ui {
    val mainText = view(::AutoScaleTextView) {
        isClickable = false
        isFocusable = false
        background = null
        centerVisualBounds = true
        textSize = theme.generalStyle.keyTextSize
        typeface = FontManager.getTypeface("key_font")
        setPaddingDp(8, 4, 8, 4)
        setTextColor(ColorManager.getColor("key_text_color"))
    }

    val icon = view(::ImageView) {
        isClickable = false
        isFocusable = false
        adjustViewBounds = true
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        isVisible = false
    }

    /** `ic@` labels render as built-in icons, anything else as text. */
    fun setLabel(label: String) {
        if (label.isIconFont) {
            icon.imageDrawable = IconicsDrawable(ctx, label.toIconName()).apply {
                sizeDp = theme.generalStyle.keyTextSize.toInt()
                colorFilter = PorterDuffColorFilter(
                    ColorManager.getColor("key_text_color"),
                    PorterDuff.Mode.SRC_IN,
                )
            }
            mainText.isVisible = false
            icon.isVisible = true
        } else {
            mainText.text = label
            icon.isVisible = false
            mainText.isVisible = true
        }
    }

    override val root = view(::GestureFrame) {
        val content = constraintLayout {
            background = ColorManager.getDecorDrawable(
                "key_back_color",
                "key_border_color",
                dp(theme.generalStyle.keyBorder),
                dp(theme.generalStyle.roundCorner),
            )
            add(
                mainText,
                lParams(wrapContent, wrapContent) {
                    centerInParent()
                },
            )
            add(
                icon,
                lParams(wrapContent, wrapContent) {
                    centerInParent()
                },
            )
        }
        add(content, lParams(matchParent, matchParent))
    }
}
