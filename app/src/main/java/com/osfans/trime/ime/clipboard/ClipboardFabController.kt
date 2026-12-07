/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.shape.ShapeAppearanceModel
import com.osfans.trime.R
import com.osfans.trime.ui.common.withMaterialTheme
import com.osfans.trime.ui.main.CollectionAddActivity
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.core.add
import splitties.views.dsl.core.wrapContent

/**
 * 剪贴板页与收藏夹页的悬浮按钮。
 *
 * - 剪贴板页：一个搜索按钮。
 * - 收藏夹页：三点按钮，点开展开「添加 / 搜索」两个迷你按钮，主按钮同时变成 ×；
 *   点 × 只收起，不退出页面。
 * - 两个页面都随列表滚动自动隐藏：上滑隐藏、下滑显示；列表滚动优先收起展开的按钮组。
 */
class ClipboardFabController(
    private val context: Context,
    private val layout: ClipboardLayout,
    private val onSearch: () -> Unit,
) {
    // 32dp 迷你按钮按常规 FAB 的 32/56 等比缩小：圆角、图标、边距都跟着缩，
    // 视觉上和“用户词典”页的 56dp/16dp 悬浮按钮是同一套比例。
    private val ratio = 32f / 56f
    private val margin = (context.dp(16) * ratio).toInt()
    private val hiddenOffset = context.dp(56).toFloat()
    private val itemSpacing = context.dp(8)

    private var page = 0
    private var expanded = false
    private var shown = true

    private fun createFab(
        icon: Int,
        description: String?,
    ): FloatingActionButton = FloatingActionButton(context.withMaterialTheme()).apply {
        setCustomSize(context.dp(32))
        setImageResource(icon)
        contentDescription = description
        setShapeAppearanceModel(
            ShapeAppearanceModel.builder()
                .setAllCornerSizes(context.dp(16) * ratio)
                .build(),
        )
        setMaxImageSize((context.dp(24) * ratio).toInt())
    }

    private val mainFab =
        createFab(R.drawable.ic_baseline_search_24, context.getString(R.string.clipboard_search))

    private val addFab =
        createFab(R.drawable.ic_baseline_add_24, context.getString(R.string.add_to_collection))

    private val searchFab =
        createFab(R.drawable.ic_baseline_search_24, context.getString(R.string.clipboard_search))

    private val extras =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            isVisible = false
            // 迷你按钮只在展开时出现，初始必须隐藏（容器 GONE 时它们不可见，
            // 但收藏夹页首次选中会把容器显示出来）。
            addFab.isVisible = false
            searchFab.isVisible = false
            addView(
                addFab,
                LinearLayout.LayoutParams(context.dp(32), context.dp(32)).apply {
                    bottomMargin = itemSpacing
                },
            )
            addView(searchFab, LinearLayout.LayoutParams(context.dp(32), context.dp(32)))
        }

    init {
        layout.apply {
            add(
                mainFab,
                lParams(context.dp(32), context.dp(32)) {
                    bottomOfParent(margin)
                    endOfParent(margin)
                },
            )
            add(
                extras,
                lParams(wrapContent, wrapContent) {
                    above(mainFab, itemSpacing)
                    endOfParent(margin)
                },
            )
        }

        mainFab.setOnClickListener {
            // ViewPager2 的回调可能早于/晚于状态字段：点击时以它当前页为准同步一次，
            // 避免停留在旧页导致收藏夹页点三点按钮却按“搜索”处理。
            val currentPage = layout.viewPager.currentItem
            if (currentPage != page) onPageSelected(currentPage)
            when {
                page == 0 -> onSearch()
                expanded -> setExpanded(false)
                else -> setExpanded(true)
            }
        }
        addFab.setOnClickListener {
            setExpanded(false)
            context.startActivity(
                Intent(context, CollectionAddActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }
        searchFab.setOnClickListener {
            setExpanded(false)
            onSearch()
        }
    }

    /** 列表滚动：上滑（dy > 0）隐藏，下滑（dy < 0）显示；展开时任何滚动先收起。 */
    fun attachScroll(recyclerView: RecyclerView) {
        recyclerView.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(
                    recyclerView: RecyclerView,
                    dx: Int,
                    dy: Int,
                ) {
                    if (dy == 0) return
                    if (expanded) {
                        setExpanded(false)
                        return
                    }
                    setShown(dy < 0)
                }
            },
        )
    }

    fun onPageSelected(position: Int) {
        page = position
        setExpanded(false, animate = false)
        mainFab.setImageResource(
            if (position == 0) R.drawable.ic_baseline_search_24 else R.drawable.ic_baseline_more_horiz_24,
        )
        mainFab.contentDescription =
            if (position == 0) context.getString(R.string.clipboard_search) else null
        // 切换页面后按钮重新出现，避免上一页的滚动状态带到下一页。
        shown = true
        syncVisibility(animate = false)
    }

    private fun setExpanded(
        expand: Boolean,
        animate: Boolean = true,
    ) {
        if (expanded == expand) return
        expanded = expand
        mainFab.setImageResource(
            when {
                expand -> R.drawable.ic_baseline_close_24
                page == 0 -> R.drawable.ic_baseline_search_24
                else -> R.drawable.ic_baseline_more_horiz_24
            },
        )
        mainFab.contentDescription =
            if (!expand && page == 0) {
                context.getString(R.string.clipboard_search)
            } else {
                null
            }

        if (expand) {
            // 切页时 syncVisibility 会把整个 extras 容器淡出并下移；只显示容器而不复位
            // 透明度/位移，子按钮动画结束后仍然不可见（收藏夹 FAB 展开无按钮的根因）。
            extras.animate().cancel()
            extras.alpha = 1f
            extras.translationY = 0f
            extras.isVisible = true
        }
        listOf(addFab, searchFab).forEachIndexed { index, fab ->
            if (expand) {
                fab.isVisible = true
                fab.alpha = 0f
                fab.scaleX = 0.6f
                fab.scaleY = 0.6f
                fab.translationY = context.dp(10).toFloat()
                fab.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .setStartDelay(if (animate) index * 50L else 0L)
                    .setDuration(if (animate) 140 else 0)
                    .start()
            } else {
                fab.animate()
                    .alpha(0f)
                    .scaleX(0.6f)
                    .scaleY(0.6f)
                    .translationY(context.dp(10).toFloat())
                    .setDuration(if (animate) 110 else 0)
                    .withEndAction { if (!expanded) fab.isVisible = false }
                    .start()
            }
        }
        if (!expand) {
            extras.postDelayed({ if (!expanded) extras.isVisible = false }, 160)
        }
    }

    private fun setShown(show: Boolean) {
        if (shown == show) return
        shown = show
        syncVisibility(animate = true)
    }

    private fun syncVisibility(animate: Boolean) {
        animateFab(mainFab, shown, animate)
        animateFab(extras, shown && page == 1 && expanded, animate)
    }

    private fun animateFab(
        view: android.view.View,
        visible: Boolean,
        animate: Boolean,
    ) {
        if (visible) view.isVisible = true
        view.animate()
            .alpha(if (visible) 1f else 0f)
            .translationY(if (visible) 0f else hiddenOffset)
            .setDuration(if (animate) 150 else 0)
            .withEndAction { if (!visible) view.isVisible = false }
            .start()
    }
}
