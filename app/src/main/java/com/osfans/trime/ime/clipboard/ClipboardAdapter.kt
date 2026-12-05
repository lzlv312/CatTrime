/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.view.ViewGroup
import androidx.annotation.DrawableRes
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.osfans.trime.R
import com.osfans.trime.data.db.DatabaseBean
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.util.ImePopupMenu
import splitties.resources.styledColor
import kotlin.math.min

/** 搜索结果来源：剪贴板历史或收藏夹。 */
enum class ClipboardSource(@DrawableRes val icon: Int) {
    CLIPBOARD(R.drawable.ic_baseline_content_copy_24),
    COLLECTION(R.drawable.ic_baseline_star_24),
}

/** 剪贴板/收藏夹条目支持的全部操作，分页列表与搜索结果共用同一套实现。 */
interface ClipboardActions {
    val enableCollection: Boolean

    fun onExtractRequest(text: String)

    fun onPaste(bean: DatabaseBean)

    fun onPin(id: Int) {}

    fun onUnpin(id: Int) {}

    fun onEdit(id: Int)

    fun onShare(bean: DatabaseBean)

    fun onSegment(bean: DatabaseBean)

    fun onCollect(bean: DatabaseBean) {}

    fun onDelete(id: Int)

    fun onDeleteAll()
}

private fun excerptText(
    str: String,
    lines: Int = 4,
    chars: Int = 128,
): String = buildString {
    val length = str.length
    var lineBreak = -1
    for (i in 1..lines) {
        val start = lineBreak + 1 // skip previous '\n'
        val excerptEnd = min(start + chars, length)
        lineBreak = str.indexOf('\n', start)
        if (lineBreak < 0) {
            // no line breaks remaining, substring to end of text
            append(str.substring(start, excerptEnd))
            break
        } else {
            val end = min(excerptEnd, lineBreak)
            // append one line exactly
            appendLine(str.substring(start, end))
        }
    }
}

/**
 * 条目绑定：截断预览、点击粘贴、长按操作菜单。
 *
 * 分页列表和搜索结果的行内容完全一致，只有数据源不同，绑定逻辑集中在这里，
 * 两边各自持有自己的 [ClipboardBeanBinder] 以隔离长按菜单状态。
 */
class ClipboardBeanBinder(private val theme: Theme) {
    private var popupMenu: ImePopupMenu? = null

    fun createUi(parent: ViewGroup): ClipboardBeanUi = ClipboardBeanUi(parent.context, theme)

    fun bind(
        ui: ClipboardBeanUi,
        bean: DatabaseBean,
        source: ClipboardSource?,
        actions: ClipboardActions,
    ) {
        with(ui) {
            setBean(excerptText(bean.text ?: ""), bean.pinned, source)
            root.setOnClickListener {
                actions.onPaste(bean)
            }
            root.setOnLongClickListener { anchor ->
                val iconTint = ctx.styledColor(android.R.attr.colorControlNormal)
                val menu =
                    ImePopupMenu(anchor, columns = 2)
                        .item(R.string.extract, R.drawable.ic_baseline_visibility_24, iconTint) {
                            actions.onExtractRequest(bean.text ?: "")
                        }.item(R.string.edit, R.drawable.ic_baseline_edit_24, iconTint) {
                            actions.onEdit(bean.id)
                        }.item(R.string.share, R.drawable.ic_baseline_share_24, iconTint) {
                            actions.onShare(bean)
                        }.item(R.string.word_segment, R.drawable.ic_baseline_view_comfy_24, iconTint) {
                            actions.onSegment(bean)
                        }.apply {
                            if (actions.enableCollection) {
                                item(R.string.collect, R.drawable.ic_baseline_star_24, iconTint) {
                                    actions.onCollect(bean)
                                }
                            }
                            if (bean.pinned) {
                                item(R.string.simple_key_unpin, R.drawable.ic_outline_push_pin_24, iconTint) {
                                    actions.onUnpin(bean.id)
                                }
                            } else {
                                item(R.string.simple_key_pin, R.drawable.ic_baseline_push_pin_24, iconTint) {
                                    actions.onPin(bean.id)
                                }
                            }
                            item(R.string.delete, R.drawable.ic_baseline_delete_24, iconTint) {
                                actions.onDelete(bean.id)
                            }
                            item(R.string.delete_all, R.drawable.ic_baseline_delete_sweep_24, iconTint) {
                                actions.onDeleteAll()
                            }
                            onDismiss = { if (this === popupMenu) popupMenu = null }
                        }
                popupMenu?.dismiss()
                popupMenu = menu
                menu.show()
                true
            }
        }
    }

    fun dismissPopupMenu() {
        popupMenu?.dismiss()
        popupMenu = null
    }
}

/** 剪贴板/收藏夹分页页面的适配器。 */
class ClipboardAdapter(
    private val binder: ClipboardBeanBinder,
    private val actions: ClipboardActions,
) : PagingDataAdapter<DatabaseBean, ClipboardAdapter.ViewHolder>(diffCallback) {
    companion object {
        private val diffCallback =
            object : DiffUtil.ItemCallback<DatabaseBean>() {
                override fun areItemsTheSame(
                    oldItem: DatabaseBean,
                    newItem: DatabaseBean,
                ): Boolean = oldItem.id == newItem.id

                override fun areContentsTheSame(
                    oldItem: DatabaseBean,
                    newItem: DatabaseBean,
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
        val bean = getItem(position) ?: return
        binder.bind(holder.ui, bean, null, actions)
    }

    fun dismissPopupMenu() {
        binder.dismissPopupMenu()
    }
}
