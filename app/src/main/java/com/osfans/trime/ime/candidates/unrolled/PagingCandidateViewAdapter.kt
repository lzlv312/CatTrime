/*
 * SPDX-FileCopyrightText: 2015 - 2024 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.unrolled

import android.view.ViewGroup
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import com.osfans.trime.core.CandidateProto
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.candidates.CandidateItemUi
import com.osfans.trime.ime.candidates.CandidateViewHolder

open class PagingCandidateViewAdapter(
    val theme: Theme,
) : PagingDataAdapter<CandidateProto, CandidateViewHolder>(diffCallback) {
    companion object {
        private val diffCallback =
            object : DiffUtil.ItemCallback<CandidateProto>() {
                override fun areItemsTheSame(
                    oldItem: CandidateProto,
                    newItem: CandidateProto,
                ): Boolean = oldItem === newItem

                override fun areContentsTheSame(
                    oldItem: CandidateProto,
                    newItem: CandidateProto,
                ): Boolean = oldItem == newItem
            }
    }

    var offset: Int = 0
        private set

    var highlightedIndex: Int = -1
        private set

    /** 只记录起点与高亮，不触发刷新；供面板首次加载前播种。 */
    fun preset(
        offset: Int,
        highlightedIndex: Int,
    ) {
        this.offset = offset
        this.highlightedIndex = highlightedIndex
    }

    /** 只更新高亮位置：重绑受影响的两个条目，不重新加载数据。 */
    fun updateHighlight(highlightedIndex: Int) {
        if (highlightedIndex == this.highlightedIndex) return
        val previous = this.highlightedIndex - offset
        this.highlightedIndex = highlightedIndex
        val current = highlightedIndex - offset
        if (previous in 0 until itemCount) notifyItemChanged(previous)
        if (current in 0 until itemCount) notifyItemChanged(current)
    }

    fun refreshWith(
        offset: Int,
        highlightedIndex: Int,
    ) {
        preset(offset, highlightedIndex)
        refresh()
    }

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): CandidateViewHolder = CandidateViewHolder(CandidateItemUi(parent.context, theme))

    override fun onBindViewHolder(
        holder: CandidateViewHolder,
        position: Int,
    ) {
        val item = getItem(position) ?: return
        val idx = position + offset
        val highlighted = idx == highlightedIndex
        holder.ui.update(item, highlighted)
        holder.text = item.text
        holder.comment = item.comment
        holder.idx = idx
    }
}
