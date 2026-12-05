/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.osfans.trime.R
import com.osfans.trime.data.db.ClipboardHelper
import com.osfans.trime.data.db.CollectionHelper
import com.osfans.trime.data.db.DatabaseBean
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.FontManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.symbol.SpacesItemDecoration
import com.osfans.trime.ime.window.BoardWindowManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.imageButton
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.linearLayout
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.recyclerview.recyclerView
import splitties.views.gravityCenter
import splitties.views.setPaddingDp

/**
 * 键盘上方的搜索页：来源筛选 + 合并结果列表 + 固定在键盘上沿的搜索框。
 *
 * 页面只负责显示与查询；输入由键盘（Rime）产生，经
 * [TrimeInputMethodService.getCurrentInputConnection] 重定向到 [searchField]。
 * 粘贴、编辑、分享、分词等会离开本页的操作，先通过 [onExit] 退出搜索，
 * 把输入连接还给目标应用后再执行。
 */
class ClipboardSearchPage(
    override val ctx: Context,
    private val theme: Theme,
    private val service: TrimeInputMethodService,
    private val windowManager: BoardWindowManager,
    private val onExit: (returnToKeyboard: Boolean) -> Unit,
) : Ui {
    companion object {
        private const val MAX_RESULTS = 200
        private const val QUERY_DEBOUNCE_MS = 120L
    }

    private val prefs = AppPrefs.defaultInstance().clipboard
    private val clipboardReturnAfterPaste by prefs.clipboardReturnAfterPaste

    private val textColor = ColorManager.getColor("key_text_color")
    private val hintColor = ColorUtils.setAlphaComponent(textColor, 0x66)

    private val binder = ClipboardBeanBinder(theme)
    private val extractor by lazy {
        ClipboardExtractor(ctx, service, windowManager)
    }

    private val clipboardActions =
        ClipboardActionsImpl(
            ctx,
            service,
            windowManager,
            ClipboardSource.CLIPBOARD,
            extractor,
            beforeLeave = { onExit(clipboardReturnAfterPaste) },
            onChanged = { refresh() },
        )

    private val collectionActions =
        ClipboardActionsImpl(
            ctx,
            service,
            windowManager,
            ClipboardSource.COLLECTION,
            extractor,
            beforeLeave = { onExit(clipboardReturnAfterPaste) },
            onChanged = { refresh() },
        )

    private val adapter =
        ClipboardSearchAdapter(binder) { source ->
            if (source == ClipboardSource.COLLECTION) collectionActions else clipboardActions
        }

    val searchField =
        EditText(ctx).apply {
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            textSize = 15f
            typeface = FontManager.getTypeface("key_font")
            setTextColor(this@ClipboardSearchPage.textColor)
            setHintTextColor(this@ClipboardSearchPage.hintColor)
            setHint(R.string.clipboard_search_hint)
            setPadding(0, 0, 0, 0)
            // 没有焦点/光标，始终展示输入串的尾部（最近输入的字符）。
            ellipsize = TextUtils.TruncateAt.START
            isFocusable = false
            isFocusableInTouchMode = false
            setShowSoftInputOnFocus(false)
        }

    private val clearButton =
        imageButton {
            background = null
            imageDrawable =
                ctx.drawable(R.drawable.ic_baseline_close_24)!!.apply {
                    setTint(this@ClipboardSearchPage.textColor)
                    setAlpha(0.6f)
                }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPaddingDp(10)
            isVisible = false
            setOnClickListener {
                searchField.text.clear()
                // 同时丢弃 Rime 的编码，否则下一次按键会把清空前的内容重新写回搜索框。
                service.postRimeJob { clearComposition() }
            }
        }

    private val exitButton =
        imageButton {
            background = null
            imageDrawable =
                ctx.drawable(R.drawable.ic_baseline_arrow_back_24)!!.apply {
                    setTint(this@ClipboardSearchPage.textColor)
                }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPaddingDp(10)
            setOnClickListener { onExit(false) }
        }

    private val filterPills = mutableListOf<Pair<ClipboardSource?, TextView>>()
    private var filter: ClipboardSource? = null

    private val filterRow =
        horizontalLayout {
            gravity = Gravity.CENTER_VERTICAL
            setPaddingDp(12, 8, 12, 4)
            addFilterPill(null, R.string.clipboard_search_filter_all)
            addFilterPill(ClipboardSource.CLIPBOARD, R.string.clipboard)
            addFilterPill(ClipboardSource.COLLECTION, R.string.collection)
        }

    private val emptyHint =
        textView {
            setText(R.string.clipboard_search_empty)
            textSize = 14f
            typeface = FontManager.getTypeface("key_font")
            setTextColor(hintColor)
            isVisible = false
        }

    private val listArea =
        frameLayout {
            add(
                recyclerView {
                    layoutManager = LinearLayoutManager(context)
                    adapter = this@ClipboardSearchPage.adapter
                    addItemDecoration(SpacesItemDecoration(dp(4)))
                },
                lParams(matchParent, matchParent),
            )
            add(
                emptyHint,
                lParams(wrapContent, wrapContent) { gravity = gravityCenter },
            )
        }

    private val searchBar =
        horizontalLayout {
            gravity = Gravity.CENTER_VERTICAL
            background =
                ColorManager.getDecorDrawable(
                    "key_back_color",
                    "key_border_color",
                    dp(theme.generalStyle.keyBorder),
                    dp(theme.generalStyle.roundCorner),
                )
            setPaddingDp(4, 0, 4, 0)
            add(exitButton, lParams(dp(40), dp(40)))
            add(searchField, lParams(0, wrapContent, weight = 1f))
            add(clearButton, lParams(dp(40), dp(40)))
        }

    private val searchBarWrapper =
        frameLayout {
            setPaddingDp(8, 4, 8, 8)
            add(searchBar, lParams(matchParent, dp(40)))
        }

    override val root =
        linearLayout {
            orientation = LinearLayout.VERTICAL
            // 主题可能用图片作键盘背景，必须走 getDrawable 而不是 getColor。
            background = ColorManager.getDrawable("keyboard_back_color") ?: ColorDrawable(Color.BLACK)
            isClickable = true
            add(filterRow, lParams(matchParent, wrapContent))
            add(listArea, lParams(matchParent, 0, weight = 1f))
            add(searchBarWrapper, lParams(matchParent, wrapContent))
        }

    private var refreshJob: Job? = null

    init {
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            // IME 窗口从屏幕顶端开始，页面内容要避开状态栏。
            view.setPadding(0, insets.getInsets(WindowInsetsCompat.Type.statusBars()).top, 0, 0)
            insets
        }
        searchField.doAfterTextChanged {
            clearButton.isVisible = !it.isNullOrEmpty()
            refresh()
        }
        updatePillStyles()
    }

    /** 页面挂到窗口后调用，触发首次查询。 */
    fun start() {
        refresh()
    }

    /** 页面移除时调用，释放查询协程与长按菜单。 */
    fun onDetached() {
        refreshJob?.cancel()
        adapter.dismissPopupMenu()
    }

    private fun LinearLayout.addFilterPill(
        source: ClipboardSource?,
        labelRes: Int,
    ) {
        val pill =
            textView {
                text = context.getString(labelRes)
                textSize = 13f
                typeface = FontManager.getTypeface("key_font")
                gravity = gravityCenter
                isClickable = true
                setTextColor(this@ClipboardSearchPage.textColor)
                setPaddingDp(12, 5, 12, 5)
                setOnClickListener { selectFilter(source) }
            }
        add(pill, lParams(wrapContent, wrapContent) { marginEnd = dp(8) })
        filterPills += source to pill
    }

    private fun selectFilter(source: ClipboardSource?) {
        if (filter == source) return
        filter = source
        updatePillStyles()
        refresh()
    }

    private fun updatePillStyles() {
        filterPills.forEach { (source, pill) ->
            val selected = source == filter
            pill.background = pillBackground(selected)
            pill.alpha = if (selected) 1f else 0.7f
        }
    }

    private fun pillBackground(selected: Boolean): GradientDrawable = GradientDrawable().apply {
        cornerRadius = ctx.dp(14).toFloat()
        if (selected) {
            setColor(ColorUtils.setAlphaComponent(textColor, 0x33))
            setStroke(ctx.dp(1), textColor)
        } else {
            setColor(Color.TRANSPARENT)
            setStroke(ctx.dp(1), ColorUtils.setAlphaComponent(textColor, 0x4D))
        }
    }

    private fun refresh() {
        refreshJob?.cancel()
        refreshJob =
            service.lifecycleScope.launch {
                // Rime 的逐字预编辑也会写进搜索框，稍作等待避免每个字母查一次库。
                delay(QUERY_DEBOUNCE_MS)
                val query = searchField.text?.toString().orEmpty()
                val currentFilter = filter
                val clipboardBeans =
                    if (currentFilter != ClipboardSource.COLLECTION) {
                        ClipboardHelper.search(query)
                    } else {
                        emptyList()
                    }
                val collectionBeans =
                    if (currentFilter != ClipboardSource.CLIPBOARD) {
                        CollectionHelper.search(query)
                    } else {
                        emptyList()
                    }
                val results = buildResults(clipboardBeans, collectionBeans)
                adapter.submitList(results)
                emptyHint.isVisible = results.isEmpty()
            }
    }

    private fun buildResults(
        clipboardBeans: List<DatabaseBean>,
        collectionBeans: List<DatabaseBean>,
    ): List<SearchResult> = (
        clipboardBeans.map { SearchResult(it, ClipboardSource.CLIPBOARD) } +
            collectionBeans.map { SearchResult(it, ClipboardSource.COLLECTION) }
        )
        .sortedWith(
            compareByDescending<SearchResult> { it.bean.pinned }
                .thenByDescending { it.bean.time },
        ).take(MAX_RESULTS)
}
