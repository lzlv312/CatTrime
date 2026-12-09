/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import android.content.Context
import android.view.ViewGroup
import androidx.core.view.updateLayoutParams
import com.chad.library.adapter4.BaseQuickAdapter
import com.google.android.flexbox.FlexboxLayoutManager
import com.osfans.trime.core.CandidateProto
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.candidates.CandidateItemUi
import com.osfans.trime.ime.candidates.CandidateViewHolder
import splitties.dimensions.dp
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent

open class CompactCandidateViewAdapter(
    val theme: Theme,
    /** 条目在 flex 布局里的收缩系数：自由滚动禁止收缩，其余样式保留默认收缩。 */
    private val itemFlexShrink: Float = 0f,
) : BaseQuickAdapter<CandidateProto, CandidateViewHolder>() {
    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = items.getOrNull(position).hashCode().toLong()

    var total: Int = -1
        private set

    var highlightedIdx: Int = -1
        private set

    var layoutMinWidth: Int = 0
        private set

    var layoutFlexGrow: Float = 0f
        private set

    fun updateLayoutParams(minWidth: Int, flexGrow: Float) {
        layoutMinWidth = minWidth
        layoutFlexGrow = flexGrow
    }

    fun updateCandidates(
        data: Array<CandidateProto>,
        total: Int,
        highlightedIndex: Int,
        onCommitted: Runnable? = null,
    ) {
        super.submitList(data.toList(), onCommitted)
        this.total = total
        this.highlightedIdx = highlightedIndex
    }

    /** 只更新候选总数与高亮位置：仅重绑受影响的两个条目，避免整列表重新提交。 */
    fun updateHighlight(
        total: Int,
        highlightedIndex: Int,
    ) {
        this.total = total
        if (highlightedIndex == highlightedIdx) return
        val previous = highlightedIdx
        highlightedIdx = highlightedIndex
        if (previous in items.indices) notifyItemChanged(previous)
        if (highlightedIndex in items.indices) notifyItemChanged(highlightedIndex)
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int,
    ): CandidateViewHolder {
        val ui = CandidateItemUi(context, theme)
        ui.root.apply {
            minimumWidth = dp(40)
            layoutParams =
                FlexboxLayoutManager.LayoutParams(wrapContent, matchParent).apply {
                    // 自由滚动时禁止收缩：flex 默认 flexShrink=1，会把超出宽度的整行
                    // 候选按比例压进容器，候选被压扁、文字缩到看不见，且永远没有溢出，
                    // 横向滚动随之失效。填充样式保留默认收缩，交给 AutoScaleTextView
                    // 在条目内缩放。
                    flexShrink = itemFlexShrink
                }
        }
        return CandidateViewHolder(ui)
    }

    override fun onBindViewHolder(
        holder: CandidateViewHolder,
        position: Int,
        item: CandidateProto?,
    ) {
        item ?: return
        val isHighlighted = position == highlightedIdx
        holder.ui.update(item, isHighlighted)
        holder.text = item.text
        holder.comment = item.comment
        holder.idx = position // unused
        holder.ui.root.updateLayoutParams<FlexboxLayoutManager.LayoutParams> {
            minWidth = this@CompactCandidateViewAdapter.layoutMinWidth
            flexGrow = this@CompactCandidateViewAdapter.layoutFlexGrow
        }
    }
}
