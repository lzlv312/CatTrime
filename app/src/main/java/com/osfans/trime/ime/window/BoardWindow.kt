// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.window

import android.content.Context
import android.view.Gravity
import android.view.View
import androidx.transition.Fade
import androidx.transition.Slide
import androidx.transition.Transition
import com.osfans.trime.ime.dependency.InputDependencyManager
import org.kodein.di.instance

sealed class BoardWindow {
    protected val di = InputDependencyManager.getInstance().di

    protected val context: Context by di.instance()

    /**
     * Animation when the window is added to the layout
     */
    open fun enterAnimation(lastWindow: BoardWindow): Transition? = Slide().apply {
        slideEdge = Gravity.TOP
    }

    /**
     * Animation when the window is removed from the layout
     */
    open fun exitAnimation(nextWindow: BoardWindow): Transition? = Fade()

    /**
     * 进场动画期间是否保留旧窗口垫底，动画结束后再移除。
     *
     * 只有候选面板需要这样：它从键盘上方滑入，键盘先被摘掉会让面板下方空出
     * 一块，而先摘再走过渡又会被画成半透明幽灵叠在面板上。其余窗口维持原有
     * 的一次性切换，避免旧窗口内容在进场过程中残留成残影。
     */
    open val holdPreviousWindowOnEnter: Boolean get() = false

    /**
     * After the window was set up in InputComponent
     */
    abstract fun onCreateView(): View

    /**
     * After the view was added to window manager's layout
     */
    abstract fun onAttached()

    /**
     * Before the view is removed from window manager's layout
     */
    abstract fun onDetached()

    abstract class NoBarBoardWindow : BoardWindow() {
        override fun toString(): String = javaClass.name
    }

    abstract class BarBoardWindow : BoardWindow() {
        // 栏式页面（剪贴板/方案开关/液态键盘等）瞬时切换：跨窗 alpha 叠加会在同位置文字上留残影
        override fun enterAnimation(lastWindow: BoardWindow): Transition? = null

        override fun exitAnimation(nextWindow: BoardWindow): Transition? = null

        open val showTitle: Boolean = true

        open val title: String = ""

        open fun onCreateBarView(): View? = null

        override fun toString(): String = javaClass.name
    }
}
