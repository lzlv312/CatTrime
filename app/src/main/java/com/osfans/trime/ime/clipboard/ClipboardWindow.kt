/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.graphics.Typeface
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import com.osfans.trime.R
import com.osfans.trime.data.db.ClipboardHelper
import com.osfans.trime.data.db.CollectionHelper
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.FontManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.BoardWindowManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.kodein.di.instance
import splitties.views.recyclerview.verticalLayoutManager

class ClipboardWindow(private val initialTab: Int = 0) : BoardWindow.BarBoardWindow() {

    private val service: TrimeInputMethodService by di.instance()
    private val windowManager: BoardWindowManager by di.instance()
    private val theme: Theme by di.instance()

    private lateinit var clipboardLayout: ClipboardLayout
    private lateinit var clipboardPagesAdapter: ClipboardPagesAdapter
    private lateinit var fabController: ClipboardFabController

    private val prefs = AppPrefs.defaultInstance().clipboard

    private val clipboardExtractor by lazy {
        ClipboardExtractor(context, service, windowManager)
    }

    private val clipboardBeansPager by lazy {
        Pager(PagingConfig(pageSize = 16)) { ClipboardHelper.allBeans() }
    }
    private val collectionBeansPager by lazy {
        Pager(PagingConfig(pageSize = 16)) { CollectionHelper.allBeans() }
    }
    private var clipboardBeansSubmitJob: Job? = null
    private var collectionBeansSubmitJob: Job? = null

    private fun actionsFor(source: ClipboardSource) = ClipboardActionsImpl(
        context,
        service,
        windowManager,
        source,
        clipboardExtractor,
    )

    private val clipboardBeansAdapter by lazy {
        ClipboardAdapter(
            ClipboardBeanBinder(theme),
            actionsFor(ClipboardSource.CLIPBOARD),
        )
    }

    private val collectionBeansAdapter by lazy {
        ClipboardAdapter(
            ClipboardBeanBinder(theme),
            actionsFor(ClipboardSource.COLLECTION),
        )
    }

    private val clipboardPage by lazy {
        ClipboardPageUi(context).apply {
            recyclerView.apply {
                layoutManager = verticalLayoutManager()
                adapter = clipboardBeansAdapter
            }
            fabController.attachScroll(recyclerView)
        }
    }

    private val collectionPage by lazy {
        ClipboardPageUi(context).apply {
            recyclerView.apply {
                layoutManager = verticalLayoutManager()
                adapter = collectionBeansAdapter
            }
            fabController.attachScroll(recyclerView)
        }
    }

    override fun onCreateView() = ClipboardLayout(context, theme).apply {
        clipboardLayout = this
        clipboardPagesAdapter = object : ClipboardPagesAdapter() {
            override fun getItemCount(): Int = 2
            override fun onCreatePage(position: Int): ClipboardPageUi = when (position) {
                0 -> clipboardPage
                else -> collectionPage
            }
        }
        fabController =
            ClipboardFabController(context, this) {
                service.startClipboardSearch(viewPager.currentItem)
            }
        viewPager.apply {
            adapter = clipboardPagesAdapter
            registerOnPageChangeCallback(
                object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
                    override fun onPageSelected(position: Int) {
                        fabController.onPageSelected(position)
                    }
                },
            )
        }
        fabController.onPageSelected(viewPager.currentItem)
        titleUi.apply {
            updateReturnAfterPasteButtonIcon()
            returnAfterPasteButton.setOnClickListener {
                val currentValue = prefs.clipboardReturnAfterPaste.getValue()
                prefs.clipboardReturnAfterPaste.setValue(!currentValue)
                updateReturnAfterPasteButtonIcon()
            }
            tabLayout.onConfigureTab(viewPager) { tabUi, position ->
                val label = when (position) {
                    0 -> R.string.clipboard
                    else -> R.string.collection
                }
                tabUi.label.apply {
                    setText(label)
                    textSize = theme.generalStyle.candidateTextSize
                    setTypeface(FontManager.getTypeface("candidate_font"), Typeface.BOLD)
                    setTextColor(ColorManager.getColor("key_text_color"))
                }
            }
            hideKeyboardButton.setOnClickListener {
                service.requestHideSelf(0)
            }
        }
    }

    private fun updateReturnAfterPasteButtonIcon() {
        val currentReturnAfterPaste = prefs.clipboardReturnAfterPaste.getValue()
        val iconRes = if (currentReturnAfterPaste) {
            R.drawable.ic_outline_push_pin_24
        } else {
            R.drawable.ic_baseline_push_pin_24
        }
        clipboardLayout.titleUi.returnAfterPasteButton.setIcon(iconRes)
        // 调整大头针图标的大小，使其与隐藏键盘图标保持一致
        clipboardLayout.titleUi.returnAfterPasteButton.setIconScale(0.85f)
    }

    override fun onAttached() {
        clipboardLayout.viewPager.setCurrentItem(initialTab, false)
        clipboardBeansSubmitJob = service.lifecycleScope.launch {
            clipboardBeansPager.flow.collect {
                clipboardBeansAdapter.submitData(it)
            }
        }
        collectionBeansSubmitJob = service.lifecycleScope.launch {
            collectionBeansPager.flow.collect {
                collectionBeansAdapter.submitData(it)
            }
        }
    }

    override fun onDetached() {
        clipboardBeansAdapter.dismissPopupMenu()
        collectionBeansAdapter.dismissPopupMenu()
        clipboardBeansSubmitJob?.cancel()
        collectionBeansSubmitJob?.cancel()
    }

    override fun onCreateBarView(): View = clipboardLayout.titleUi.root
}
