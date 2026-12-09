/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.window

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.transition.Transition
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet
import com.osfans.trime.R
import com.osfans.trime.ime.broadcast.InputBroadcaster
import com.osfans.trime.ime.dependency.InputDependencyManager
import com.osfans.trime.ime.keyboard.KeyboardWindow
import org.kodein.di.instance
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import timber.log.Timber

class BoardWindowManager {
    private val context: Context by InputDependencyManager.getInstance().di.instance()
    private val broadcaster: InputBroadcaster by InputDependencyManager.getInstance().di.instance()

    private val cachedResidentWindows = mutableMapOf<ResidentWindow.Key, Pair<BoardWindow, View?>>()

    private var currentWindow: BoardWindow? = null
    private var currentView: View? = null

    private companion object {
        const val WINDOW_SWITCH_DURATION = 100L
    }

    /** 进场与退场放在同一个 transition 里；两端都为空时直接换视图，不做过渡。 */
    private fun prepareAnimation(
        exitAnimation: Transition?,
        enterAnimation: Transition?,
        remove: View,
        add: View,
    ) {
        if (exitAnimation == null && enterAnimation == null) return
        enterAnimation?.addTarget(add)
        exitAnimation?.addTarget(remove)
        TransitionManager.beginDelayedTransition(
            view,
            TransitionSet().apply {
                enterAnimation?.let { addTransition(it) }
                exitAnimation?.let { addTransition(it) }
                duration = WINDOW_SWITCH_DURATION
            },
        )
    }

    /** 清掉上一次切换可能留下的、动画尚未结束的旧视图，避免它们垫在下面越积越多。 */
    private fun pruneStaleViews(keep: View?) {
        for (i in view.childCount - 1 downTo 0) {
            val child = view.getChildAt(i)
            if (child !== keep) view.removeViewAt(i)
        }
    }

    /** 挂载前先脱离旧父容器（缓存的窗口视图重挂时可能仍挂在别处），避免 child 已有 parent 的崩溃。 */
    private fun attachWindowView(child: View) {
        (child.parent as? ViewGroup)?.removeView(child)
        view.apply { add(child, lParams(matchParent, matchParent)) }
    }

    /**
     * 进场动画期间旧视图留在原位垫底，动画结束后再摘掉。
     *
     * 若像以前那样先 remove 再走 transition，旧视图会被画成半透明幽灵叠加在
     * 新视图上方（旧键盘的候选文字看起来就是一层残影）。
     */
    private fun removeViewAfterEnterAnimation(target: View) {
        view.postDelayed({
            if (target.parent === view && target !== currentView) view.removeView(target)
        }, WINDOW_SWITCH_DURATION + 50L)
    }

    fun <R> cacheResidentWindow(
        window: R,
        createView: Boolean = false,
    ) where R : BoardWindow, R : ResidentWindow {
        if (window.key in cachedResidentWindows) {
            if (cachedResidentWindows[window.key]!!.first === window) {
                Timber.d("Skip adding resident window $window")
            } else {
                throw IllegalStateException("${window.key} is already occupied")
            }
        }
        broadcaster.addReceiver(window)
        val view = if (createView) window.onCreateView() else null
        cachedResidentWindows[window.key] = window to view
    }

    fun attachWindow(windowKey: ResidentWindow.Key) {
        cachedResidentWindows[windowKey]?.let { (window, _) ->
            attachWindow(window)
        } ?: throw IllegalStateException("$windowKey is not a known resident window key")
    }

    fun attachWindow(window: BoardWindow) {
        if (window === currentWindow) {
            Timber.d("Skip attaching $window")
            return
        }
        val newView =
            try {
                createWindowView(window)
            } catch (e: Exception) {
                if (window !is ResidentWindow) broadcaster.removeReceiver(window)
                Timber.e(e, "Failed to create the view of $window, staying on $currentWindow")
                return
            }
        val oldWindow = currentWindow
        val oldView = currentView
        val enterAnimation = oldWindow?.let { window.enterAnimation(it) }
        if (oldWindow != null && oldView != null) {
            oldWindow.onDetached()
            broadcaster.onWindowDetached(oldWindow)
            Timber.d("Detach $oldWindow")
            if (oldWindow !is ResidentWindow) {
                broadcaster.removeReceiver(oldWindow)
            }
        }
        if (window is ResidentWindow) {
            window.beforeAttached()
        }
        if (oldWindow != null && oldView != null) {
            pruneStaleViews(keep = oldView)
            if (window.holdPreviousWindowOnEnter && enterAnimation != null) {
                // 候选面板滑入：旧键盘留在原位垫底，动画结束后再摘。
                // 先摘再过渡的话，旧键盘会被画成半透明幽灵叠在面板上。
                enterAnimation.addTarget(newView)
                TransitionManager.beginDelayedTransition(
                    view,
                    TransitionSet().apply {
                        addTransition(enterAnimation)
                        duration = WINDOW_SWITCH_DURATION
                    },
                )
                newView.visibility = View.INVISIBLE
                attachWindowView(newView)
                newView.visibility = View.VISIBLE
                removeViewAfterEnterAnimation(oldView)
            } else {
                // 其余窗口一次性切换；动效两端为空时 prepareAnimation 直接返回，即瞬时替换
                prepareAnimation(oldWindow.exitAnimation(window), enterAnimation, oldView, newView)
                view.removeView(oldView)
                attachWindowView(newView)
            }
        } else {
            pruneStaleViews(keep = null)
            attachWindowView(newView)
        }
        currentView = newView
        currentWindow = window
        Timber.d("Attach $window")
        try {
            window.onAttached()
        } catch (e: Exception) {
            Timber.e(e, "Failed to attach $window")
            recoverFromAttachFailure(window, newView)
            return
        }
        broadcaster.onWindowAttached(window)
    }

    private fun createWindowView(window: BoardWindow): View = if (window is ResidentWindow) {
        cachedResidentWindows[window.key]?.second ?: window
            .onCreateView()
            .also { cachedResidentWindows[window.key] = window to it }
    } else {
        broadcaster.addReceiver(window)
        window.onCreateView()
    }

    /** A window that failed right after being added leaves no view on screen, so put the keyboard back. */
    private fun recoverFromAttachFailure(failedWindow: BoardWindow, failedView: View) {
        view.removeView(failedView)
        currentView = null
        currentWindow = null
        if (failedWindow !is ResidentWindow) {
            broadcaster.removeReceiver(failedWindow)
        }
        if (failedWindow !is KeyboardWindow) {
            attachWindow(KeyboardWindow)
        }
    }

    val view: FrameLayout by lazy { context.frameLayout(R.id.input_window) }

    fun isAttached(window: BoardWindow) = currentWindow === window
}
