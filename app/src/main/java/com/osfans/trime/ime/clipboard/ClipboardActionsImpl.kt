/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.content.Context
import android.content.Intent
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.R
import com.osfans.trime.data.db.ClipboardHelper
import com.osfans.trime.data.db.CollectionHelper
import com.osfans.trime.data.db.DatabaseBean
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.segments.SegmentsWindow
import com.osfans.trime.ime.window.BoardWindowManager
import com.osfans.trime.ui.common.materialAlertDialogBuilder
import com.osfans.trime.ui.common.withMaterialTheme
import com.osfans.trime.ui.main.ClipEditActivity
import com.osfans.trime.util.AppUtils
import kotlinx.coroutines.launch

/**
 * 分页列表与搜索结果共用的条目操作。
 *
 * [source] 决定数据落到哪个库（剪贴板/收藏夹）；[beforeLeave] 在离开当前列表之前执行，
 * 搜索页用它先退出搜索、把输入连接还给目标编辑器；[onChanged] 在写库完成后触发，
 * 搜索页用它刷新结果，分页列表由 Room 的 PagingSource 自行失效，无需处理。
 */
class ClipboardActionsImpl(
    private val context: Context,
    private val service: TrimeInputMethodService,
    private val windowManager: BoardWindowManager,
    private val source: ClipboardSource,
    private val extractor: ClipboardExtractor,
    private val beforeLeave: () -> Unit = {},
    private val onChanged: () -> Unit = {},
) : ClipboardActions {
    private val prefs = AppPrefs.defaultInstance().clipboard
    private val clipboardReturnAfterPaste by prefs.clipboardReturnAfterPaste

    override val enableCollection: Boolean = source == ClipboardSource.CLIPBOARD

    private fun runDb(action: suspend () -> Unit) {
        service.lifecycleScope.launch {
            action()
            onChanged()
        }
    }

    override fun onExtractRequest(text: String) {
        // 提取结果最终要提交到目标编辑器，不能落进搜索框。
        beforeLeave()
        extractor.showExtractDialog(text)
    }

    override fun onPaste(bean: DatabaseBean) {
        val text = bean.text ?: return
        if (service.isClipboardSearching) {
            if (clipboardReturnAfterPaste) {
                // 空心钉：粘贴后返回键盘，先退出搜索把连接还给目标应用。
                beforeLeave()
                service.commitText(text)
            } else {
                // 实心钉：留在搜索页，内容直接交给目标应用，不能写进搜索框。
                service.commitTextToTarget(text)
            }
            return
        }
        service.commitText(text)
        if (clipboardReturnAfterPaste) {
            windowManager.attachWindow(KeyboardWindow)
        }
    }

    override fun onPin(id: Int) {
        runDb { pin(id) }
    }

    override fun onUnpin(id: Int) {
        runDb { unpin(id) }
    }

    override fun onEdit(id: Int) {
        beforeLeave()
        val from =
            if (source == ClipboardSource.COLLECTION) {
                ClipEditActivity.FROM_COLLECTION
            } else {
                ClipEditActivity.FROM_CLIPBOARD
            }
        AppUtils.launchClipEdit(context, id, from)
    }

    override fun onShare(bean: DatabaseBean) {
        val text = bean.text ?: return
        beforeLeave()
        val target =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
        val chooser =
            Intent.createChooser(target, null).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        service.startActivity(chooser)
    }

    override fun onSegment(bean: DatabaseBean) {
        val text = bean.text ?: return
        beforeLeave()
        windowManager.attachWindow(SegmentsWindow(text))
    }

    override fun onCollect(bean: DatabaseBean) {
        val text = bean.text ?: return
        runDb { CollectionHelper.addBean(text) }
    }

    override fun onDelete(id: Int) {
        runDb { delete(id) }
    }

    override fun onDeleteAll() {
        val dialog =
            context.withMaterialTheme().materialAlertDialogBuilder()
                .setTitle(R.string.delete_all)
                .setMessage(R.string.ask_to_delete_all)
                .setPositiveButton(R.string.ok) { _, _ ->
                    runDb { deleteAllUnpinned() }
                }.setNegativeButton(R.string.cancel, null)
                .create()
        service.showDialog(dialog)
    }

    private suspend fun pin(id: Int) {
        if (source == ClipboardSource.COLLECTION) CollectionHelper.pin(id) else ClipboardHelper.pin(id)
    }

    private suspend fun unpin(id: Int) {
        if (source == ClipboardSource.COLLECTION) CollectionHelper.unpin(id) else ClipboardHelper.unpin(id)
    }

    private suspend fun delete(id: Int) {
        if (source == ClipboardSource.COLLECTION) CollectionHelper.delete(id) else ClipboardHelper.delete(id)
    }

    private suspend fun deleteAllUnpinned() {
        if (source == ClipboardSource.COLLECTION) {
            CollectionHelper.deleteAll(CollectionHelper.haveUnpinned())
        } else {
            ClipboardHelper.deleteAll(ClipboardHelper.haveUnpinned())
        }
    }
}
