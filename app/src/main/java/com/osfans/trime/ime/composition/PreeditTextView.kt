/*
 * SPDX-FileCopyrightText: 2015 - 2024 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.composition

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.TextView
import androidx.core.math.MathUtils

@SuppressLint("AppCompatCustomView")
class PreeditTextView
@JvmOverloads
constructor(
    context: Context,
    attributeSet: AttributeSet? = null,
) : TextView(context, attributeSet) {
    var onMoveCursor: ((Int) -> Unit)? = null
    private var lastTapOffset = -1
    private var newCursorPos = -1

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            // 按下后允许继续拖动微调：松手时按最后停留的位置移动 Rime 光标，
            // 只点不拖也能用，避免必须一次点准。
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val textString = text.toString()
                val offset = MathUtils.clamp(
                    getOffsetForPosition(x, y),
                    0,
                    textString.length,
                )
                if (offset != lastTapOffset) {
                    lastTapOffset = offset
                    newCursorPos = textString.substring(0, offset).toByteArray().size
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (newCursorPos >= 0) onMoveCursor?.invoke(newCursorPos)
                lastTapOffset = -1
                newCursorPos = -1
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                lastTapOffset = -1
                newCursorPos = -1
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
