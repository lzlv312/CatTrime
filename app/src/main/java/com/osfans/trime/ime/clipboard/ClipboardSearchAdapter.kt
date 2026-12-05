/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.osfans.trime.data.db.DatabaseBean

/** 一条搜索结果：内容及其来源。 */
data class SearchResult(
    val bean: DatabaseBean,
    val source: ClipboardSource,
)

/** 搜索结果列表：一个表的数据与另一个表的数据合并后按固定规则排序。 */
class ClipboardSearchAdapter(
    private val binder: ClipboardBeanBinder,
    private val actionsFor: (ClipboardSource) -> ClipboardActions,
) : ListAdapter<SearchResult, ClipboardSearchAdapter.ViewHolder>(diffCallback) {
    companion object {
        private val diffCallback =
            object : DiffUtil.ItemCallback<SearchResult>() {
                override fun areItemsTheSame(
                    oldItem: SearchResult,
                    newItem: SearchResult,
                ): Boolean = oldItem.source == newItem.source && oldItem.bean.id == newItem.bean.id

                override fun areContentsTheSame(
                    oldItem: SearchResult,
                    newItem: SearchResult,
                ): Boolean = oldItem == newItem
            }
    }

    class ViewHolder(
        val ui: ClipboardBeanUi,
    ) : RecyclerView.ViewHolder(ui.root)

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): ViewHolder = ViewHolder(binder.createUi(parent))

    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
    ) {
        val result = getItem(position) ?: return
        binder.bind(holder.ui, result.bean, result.source, actionsFor(result.source))
    }

    fun dismissPopupMenu() {
        binder.dismissPopupMenu()
    }
}
