// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.symbol

import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter4.BaseQuickAdapter
import com.mikepenz.iconics.IconicsDrawable
import com.mikepenz.iconics.utils.sizePx
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.FontManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.keyboard.GestureFrame
import com.osfans.trime.ime.keyboard.toIconName
import com.osfans.trime.util.alpha
import com.osfans.trime.util.roundedRippleDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.recyclerview.recyclerView
import splitties.views.gravityCenter
import splitties.views.recyclerview.horizontalLayoutManager

class LiquidTabsUi(
    override val ctx: Context,
    val theme: Theme,
) : Ui {
    // 整行只读一次候选色，不再每个 ViewHolder 各查一遍。
    private val textColor = ColorManager.getColor("candidate_text_color")

    private val hlTextColor = ColorManager.getColor("hilited_candidate_text_color")
    private val hlBackColor = ColorManager.getColor("hilited_candidate_back_color")
    private val cornerRadius = ctx.dp(theme.generalStyle.candidateCornerRadius)

    inner class TabUi : Ui {
        override val ctx = this@LiquidTabsUi.ctx

        val text =
            textView {
                textSize = theme.generalStyle.candidateTextSize
                typeface = FontManager.getTypeface("candidate_font")
                setTextColor(textColor)
            }

        /** 高亮底画在这一层：它只跟自己的内容高，bar 模式行被宿主钉成 40dp 时也不会跟着铺满。 */
        private val pill =
            view(::FrameLayout) {
                minimumWidth = dp(40)
                setPadding(
                    dp(theme.generalStyle.candidatePadding),
                    dp(4),
                    dp(theme.generalStyle.candidatePadding),
                    dp(4),
                )
                add(
                    text,
                    lParams {
                        gravity = gravityCenter
                    },
                )
                background = roundedRippleDrawable(hlBackColor, cornerRadius)
            }

        override val root =
            view(::GestureFrame) {
                add(
                    pill,
                    lParams(wrapContent, wrapContent) {
                        gravity = gravityCenter
                    },
                )
            }

        fun setText(str: String) {
            text.text = str
        }

        fun setActive(active: Boolean) {
            val color = if (active) hlTextColor else textColor
            val contentColor = if (active) hlBackColor else Color.TRANSPARENT
            text.setTextColor(color)
            pill.background = roundedRippleDrawable(hlBackColor, cornerRadius, contentColor)
        }
    }

    private var onTabClick: ((Int) -> Unit)? = null

    private class TabUiHolder(
        val ui: TabUi,
    ) : RecyclerView.ViewHolder(ui.root)

    private val adapter by lazy {
        object : BaseQuickAdapter<LiquidData.Tag, TabUiHolder>() {
            private var selected = -1

            override fun onCreateViewHolder(
                context: Context,
                parent: ViewGroup,
                viewType: Int,
            ) = TabUiHolder(TabUi())

            override fun onBindViewHolder(
                holder: TabUiHolder,
                position: Int,
                item: LiquidData.Tag?,
            ) {
                holder.ui.apply {
                    setText(item!!.label)
                    setActive(position == selected)
                    root.run {
                        layoutParams = ViewGroup.LayoutParams(wrapContent, matchParent)
                    }
                }
            }

            override fun submitList(list: List<LiquidData.Tag>?, commitCallback: Runnable?) {
                selected = -1
                super.submitList(list, commitCallback)
            }

            val activeIndex: Int
                get() = selected

            fun activateTab(position: Int) {
                if (position == selected) return
                val previous = selected
                selected = position
                // 列表刚提交时 itemCount 还是旧值，越界的通知会直接抛异常；
                // 新列表会在 diff 提交后按 selected 重新绑定。
                if (previous in 0 until itemCount) notifyItemChanged(previous)
                if (position in 0 until itemCount) notifyItemChanged(position)
            }
        }.apply {
            setOnItemClickListener { _, _, position ->
                onTabClick?.invoke(position)
            }
        }
    }

    private val tabList =
        recyclerView {
            layoutManager = horizontalLayoutManager()
            adapter = this@LiquidTabsUi.adapter
            // 切换激活项只改两个条目的绑定；默认的 change 动画会把旧高亮条目
            // 做一次淡出淡入，滚动中看起来像闪烁，这里直接关闭条目动画。
            itemAnimator = null
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
        }

    private var onGroupLabelClick: (() -> Unit)? = null

    /** 组名是固定键那一格的语义，走键盘那套词汇。 */
    private val labelTextColor = ColorManager.getColor("key_text_color")

    /** 方框按像素给才和候选字号同尺度；sizeDp 会再乘一遍 density。 */
    private val iconSize = (theme.generalStyle.candidateTextSize * 1.2f).toInt()

    /** 返回上一层的暗示，取自随包的图标字体。 */
    private val backIcon =
        IconicsDrawable(ctx, "ic@chevron_left".toIconName()).apply {
            sizePx = iconSize
            colorFilter = PorterDuffColorFilter(labelTextColor, PorterDuff.Mode.SRC_IN)
        }

    /** 分类层的组名，不参与滚动，点击退回主 tab 层。 */
    private val groupLabel =
        textView {
            minimumWidth = dp(40)
            typeface = Typeface.create(FontManager.getTypeface("candidate_font"), Typeface.BOLD)
            textSize = theme.generalStyle.candidateTextSize
            setTextColor(labelTextColor)
            gravity = gravityCenter
            setPadding(
                dp(theme.generalStyle.candidatePadding),
                dp(4),
                dp(theme.generalStyle.candidatePadding),
                dp(4),
            )
            setCompoundDrawablesRelativeWithIntrinsicBounds(backIcon, null, null, null)
            compoundDrawablePadding = dp(4)
            // 水波和 tab 完全同参；差别只在不给实心填充——填色是选中态的语言，组名没有选中态。
            background = roundedRippleDrawable(hlBackColor, cornerRadius)
            visibility = View.GONE
            setOnClickListener { onGroupLabelClick?.invoke() }
        }

    /** 组名和子 tab 之间的短竖线，只在分类层出现。 */
    private val groupDivider =
        view(::View) {
            setBackgroundColor(labelTextColor.alpha(0.3f))
            visibility = View.GONE
        }

    /** 图标会把墨迹长边等比铺满方框，chevron-left 的长边是高：竖线要等高就取整个方框。 */
    private val dividerHeight = iconSize

    override val root =
        view(::LinearLayout) {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // 组名按内容高：matchParent 的 TextView 会把 wrapContent 的行顶到可用高度
            add(groupLabel, LinearLayout.LayoutParams(wrapContent, wrapContent))
            add(groupDivider, LinearLayout.LayoutParams(dp(1), dividerHeight))
            add(tabList, LinearLayout.LayoutParams(0, matchParent, 1f))
        }

    private var submittedTags: List<LiquidData.Tag>? = null

    /** 最近一次 setTags 是否真的换了内容：换过之后旧条目的宽度不能再用。 */
    private var tagsSubmitted = false

    fun setTags(tags: List<LiquidData.Tag>) {
        // 列表没有 diff 回调，submitList 是同步全量 notifyDataSetChanged：
        // 每次切 tab 都重建整条列表既会丢滚动位置，也会打断正在进行的滚动，
        // 内容没变就不要再提交一遍。
        if (tags == submittedTags) return
        submittedTags = tags
        tagsSubmitted = true
        adapter.submitList(tags, null)
    }

    fun activateTab(index: Int) {
        adapter.activateTab(index)
        // 不能在上一次布局的回调里滚：布局期间再 requestLayout 会被丢弃，
        // 目标条目不在屏幕上时就会永远拉不出来。post 到消息里，在下次布局前后统一处理。
        tabList.post { scrollToActive() }
    }

    private fun scrollToActive() {
        val index = adapter.activeIndex
        if (index !in 0 until adapter.itemCount) return
        val layoutManager = tabList.layoutManager as? LinearLayoutManager ?: return
        // 刚提交过新列表时，同位置的 child 还是旧内容、宽度不可信，只能按位置定位。
        val listChanged = tagsSubmitted
        tagsSubmitted = false
        val child = if (listChanged) null else layoutManager.findViewByPosition(index)
        if (child == null) {
            // 目标条目还没被布局出来（正好在屏幕外）：按位置定位。
            // 换列表时 itemCount 可能还没更新，只能瞬时定位；单纯在屏幕外则用平滑滚动，
            // 让拉进来的过程有动画，且高亮已经落在目标条目上。
            if (listChanged) {
                tabList.scrollToPosition(index)
            } else {
                tabList.smoothScrollToPosition(index)
            }
            return
        }
        if (tabList.width <= 0) return
        val viewStart = tabList.paddingLeft
        val viewEnd = tabList.width - tabList.paddingRight
        // 横向列表按左右两侧算：只补足差的那一段，避免每次都把激活 tab 拽到最左。
        val start = layoutManager.getDecoratedLeft(child)
        val end = layoutManager.getDecoratedRight(child)
        val dx = when {
            end > viewEnd -> end - viewEnd
            start < viewStart -> start - viewStart
            else -> 0
        }
        if (dx != 0) tabList.smoothScrollBy(dx, 0)
    }

    /** Passing no name hides the group label and leaves the tab list alone. */
    fun setGroupLabel(
        name: String?,
        onClick: (() -> Unit)?,
    ) {
        val visible = name != null
        groupLabel.text = name.orEmpty()
        groupLabel.visibility = if (visible) View.VISIBLE else View.GONE
        groupDivider.visibility = if (visible) View.VISIBLE else View.GONE
        onGroupLabelClick = onClick
    }

    fun setOnTabClickListener(listener: ((Int) -> Unit)? = null) {
        onTabClick = listener
    }
}
