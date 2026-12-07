/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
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
import com.osfans.trime.ime.core.ClipboardSearchInput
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
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.recyclerview.recyclerView
import splitties.views.gravityCenter
import splitties.views.imageDrawable
import splitties.views.setPaddingDp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 搜索页：顶部固定搜索栏 + 中间结果列表。
 *
 * 页面只负责显示与查询；输入由键盘（Rime）产生，通过 [ClipboardSearchInput] 直接写进
 * [searchField]，不依赖输入法窗口拿不到的焦点，也不和目标编辑器来回切换。
 * 编码（拼音原文）不写进搜索框，避免把编码当成查询文本触发搜索；它由键盘上方的
 * 原浮动预编辑组件显示（样式、手势与正常打字完全一致，不占面板高度），搜索框只承载
 * 已经上屏的文字。
 * 点条目粘贴始终写进目标应用。键盘区展开时在面板上纵向滑动即收起键盘区，
 * 点击搜索框重新展开。
 *
 * 搜索框没有焦点，上屏文字由 Rime 直接写进来；插入点（以及 Ctrl+A 的选区）
 * 由 [SearchField] 自绘，只有搜索框接管输入时才显示。
 */
class ClipboardSearchPage(
    override val ctx: Context,
    private val theme: Theme,
    private val service: TrimeInputMethodService,
    private val windowManager: BoardWindowManager,
    private val onExit: (returnToKeyboard: Boolean) -> Unit,
    private val onFocusSearchField: () -> Unit,
    private val onHideKeyboard: () -> Unit,
) : Ui,
    ClipboardSearchInput {
    companion object {
        private const val QUERY_DEBOUNCE_MS = 120L

        /** 结果区露出的行数：两三行足够判断，不再占用大块屏幕。 */
        private const val RESULT_ROWS = 3
        private const val RESULT_ROW_HEIGHT_DP = 34f

        /** 搜索行本身的高度与上下留白。 */
        private const val SEARCH_BAR_HEIGHT_DP = 40f
        private const val SEARCH_BAR_VERTICAL_PADDING_DP = 12f
    }

    private val prefs = AppPrefs.defaultInstance().clipboard
    private val clipboardReturnAfterPaste by prefs.clipboardReturnAfterPaste

    private val textColor = ColorManager.getColor("key_text_color")
    private val hintColor = ColorUtils.setAlphaComponent(textColor, 0x66)

    private val nightMode =
        ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

    private val binder = ClipboardBeanBinder(theme)
    private val extractor by lazy {
        ClipboardExtractor(ctx, service, windowManager)
    }

    /** 搜索结果区 + 底部搜索行的固定总高度。 */
    val panelHeight: Int =
        ctx.dp(
            SEARCH_BAR_HEIGHT_DP + SEARCH_BAR_VERTICAL_PADDING_DP +
                RESULT_ROWS * RESULT_ROW_HEIGHT_DP,
        ).roundToInt()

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

    private val searchField: SearchField =
        SearchField(ctx, textColor).apply {
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            textSize = 15f
            typeface = FontManager.getTypeface("key_font")
            setTextColor(this@ClipboardSearchPage.textColor)
            setHintTextColor(this@ClipboardSearchPage.hintColor)
            setHint(R.string.clipboard_search_hint)
            setPadding(0, 0, 0, 0)
            // 没有焦点/光标排版，始终展示输入串的尾部（最近输入的字符）。
            ellipsize = TextUtils.TruncateAt.START
            isFocusable = false
            isFocusableInTouchMode = false
            setShowSoftInputOnFocus(false)
            // 点搜索框＝把输入交回搜索框，并弹回键盘区。
            setOnClickListener { onFocusSearchField() }
        }

    private val clearButton =
        imageButton {
            background = null
            imageDrawable =
                ctx.drawable(R.drawable.ic_baseline_close_24)!!.apply {
                    setTint(this@ClipboardSearchPage.textColor)
                }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPaddingDp(10)
            isVisible = false
            setOnClickListener {
                searchField.text.clear()
                // 同时丢弃 Rime 里尚未上屏的编码，避免继续输入时残留旧编码。
                service.postRimeJob { clearComposition() }
                onFocusSearchField()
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

    private val emptyHint =
        textView {
            setText(R.string.clipboard_search_prompt)
            textSize = 14f
            typeface = FontManager.getTypeface("key_font")
            setTextColor(hintColor)
            gravity = gravityCenter
        }

    private val listArea =
        SearchPanelBody(ctx).apply {
            onSwipeToHide = onHideKeyboard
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
            // 搜索行同样只用纯色：键盘主题的按键背景可能是图片，不能铺到面板里。
            background =
                GradientDrawable().apply {
                    cornerRadius = dp(theme.generalStyle.roundCorner)
                    setColor(resolveSearchBarColor())
                }
            // 两侧图标在各自按钮内整体偏右，左边距清零、右边距加大，让两端到屏幕
            // 边缘的视觉距离一致。
            setPaddingDp(0, 0, 8, 0)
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
        verticalLayout {
            orientation = LinearLayout.VERTICAL
            // 面板底色必须是纯色：键盘主题可能把背景设成图片，图片不能拿来做列表底板。
            setBackgroundColor(resolvePanelBackColor())
            isClickable = true
            // 搜索行固定在面板顶部，键盘收起、结果区伸缩时都不会掉到底部。
            add(searchBarWrapper, lParams(matchParent, wrapContent))
            add(listArea, lParams(matchParent, 0, weight = 1f))
        }

    private var refreshJob: Job? = null

    init {
        searchField.doAfterTextChanged {
            clearButton.isVisible = !it.isNullOrEmpty()
            refresh()
        }
    }

    /** 页面挂到窗口后调用，触发首次查询。 */
    fun start() {
        refresh()
        setInputActive(true)
    }

    /** 页面移除时调用，释放查询协程与长按菜单。 */
    fun onDetached() {
        refreshJob?.cancel()
        adapter.dismissPopupMenu()
    }

    /** 输入当前是否落在搜索框：决定是否显示自绘光标。 */
    fun setInputActive(active: Boolean) {
        searchField.setCaretActive(active)
    }

    override fun commit(text: String) {
        val editable = searchField.text
        val start = searchField.selectionStart.coerceIn(0, editable.length)
        val end = searchField.selectionEnd.coerceIn(0, editable.length)
        if (start < end) {
            // 有选区（Ctrl+A 或 Shift+方向键）时替换选区，和普通编辑框一致。
            editable.replace(start, end, text)
        } else if (searchField.isOverwrite && text.isNotEmpty() && start < editable.length) {
            // Insert 打开的改写模式：用新内容顶掉同样长度的后续字符。
            var replaceEnd = minOf(start + text.length, editable.length)
            // 不要把一个代理对从中间切开。
            if (replaceEnd < editable.length &&
                Character.isHighSurrogate(editable[replaceEnd - 1]) &&
                Character.isLowSurrogate(editable[replaceEnd])
            ) {
                replaceEnd++
            }
            editable.replace(start, replaceEnd, text)
        } else {
            editable.insert(start, text)
        }
        searchField.setCaret(start + text.length)
    }

    override fun toggleOverwrite() {
        searchField.toggleOverwrite()
    }

    override fun deleteBackward(): String? {
        val editable = searchField.text
        val start = searchField.selectionStart.coerceIn(0, editable.length)
        val end = searchField.selectionEnd.coerceIn(0, editable.length)
        if (start < end) {
            val deleted = editable.subSequence(start, end).toString()
            editable.delete(start, end)
            searchField.setCaret(start)
            return deleted
        }
        if (start == 0) return null
        val deleted = editable.subSequence(start - 1, start).toString()
        editable.delete(start - 1, start)
        searchField.setCaret(start - 1)
        return deleted
    }

    override fun selectAll() {
        searchField.selectAll()
        searchField.resetSelectionAnchor()
    }

    override fun selectedText(): String? {
        val editable = searchField.text
        val start = searchField.selectionStart
        val end = searchField.selectionEnd
        if (start !in 0 until end || end > editable.length) return null
        return editable.subSequence(start, end).toString()
    }

    override fun deleteSelection() {
        val editable = searchField.text
        val start = searchField.selectionStart.coerceIn(0, editable.length)
        val end = searchField.selectionEnd.coerceIn(0, editable.length)
        if (start >= end) return
        editable.delete(start, end)
        searchField.setCaret(start)
    }

    /**
     * 编辑导航键：方向键、行首行尾、前向删除。
     *
     * 搜索框没有系统焦点，这些键在普通编辑器里由框架处理，这里必须自己落到
     * [searchField] 上；Shift 扩选、Ctrl 按词跳的语义与普通编辑框保持一致。
     */
    override fun handleNavigationKey(
        keyCode: Int,
        shift: Boolean,
        byWord: Boolean,
    ): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT ->
                searchField.moveCaret(forward = false, byWord = byWord, extend = shift)

            KeyEvent.KEYCODE_DPAD_RIGHT ->
                searchField.moveCaret(forward = true, byWord = byWord, extend = shift)

            KeyEvent.KEYCODE_MOVE_HOME ->
                searchField.moveCaretTo(0, extend = shift)

            KeyEvent.KEYCODE_MOVE_END ->
                searchField.moveCaretTo(searchField.text.length, extend = shift)

            KeyEvent.KEYCODE_FORWARD_DEL -> deleteForward()

            else -> return false
        }
        return true
    }

    /** 删除光标后的一个字符（或整个选区）。 */
    private fun deleteForward() {
        val editable = searchField.text
        val start = searchField.selectionStart.coerceIn(0, editable.length)
        val end = searchField.selectionEnd.coerceIn(0, editable.length)
        if (start < end) {
            editable.delete(start, end)
            searchField.setCaret(start)
        } else if (start < editable.length) {
            editable.delete(start, start + 1)
            searchField.setCaret(start)
        }
    }

    /**
     * 键盘区（工具栏 + 键区）当前是否展开：展开时面板上的纵向滑动先收起键盘区，
     * 同一次手势继续滚动结果列表；收起后就是正常的列表滚动。
     */
    fun setKeyboardAreaVisible(visible: Boolean) {
        listArea.keyboardAreaVisible = visible
    }

    /**
     * 面板底色：容器只能铺纯色，而主题里键盘背景、按键背景都允许是图片。
     *
     * 依次取键盘背景、按键背景、候选区背景的代表色：纯色直接使用，图片取平均色调。
     * 有效主题必然定义了 back_color，取不到说明主题本身不可用。
     */
    private fun resolvePanelBackColor(): Int = ColorManager.getColorOrAverage("keyboard_background")
        ?: ColorManager.getColorOrAverage("key_back_color")
        ?: ColorManager.getColorOrAverage("back_color")
        ?: error("back_color missing from theme")

    /** 搜索行底色：在面板底色上掺一点文字色做块面区分，浅色主题掺得更少。 */
    private fun resolveSearchBarColor(): Int = ColorUtils.blendARGB(resolvePanelBackColor(), textColor, if (nightMode) 0.12f else 0.06f)

    private fun refresh() {
        refreshJob?.cancel()
        refreshJob =
            service.lifecycleScope.launch {
                // 输入按字上屏，稍作等待避免连续上屏时每个字都查一次库。
                delay(QUERY_DEBOUNCE_MS)
                val query = searchField.text?.toString().orEmpty()
                if (query.isEmpty()) {
                    // 没有关键字时不查库：列表留空并提示输入。
                    adapter.submitList(emptyList())
                    emptyHint.setText(R.string.clipboard_search_prompt)
                    emptyHint.isVisible = true
                    return@launch
                }
                val clipboardBeans = ClipboardHelper.search(query)
                val collectionBeans = CollectionHelper.search(query)
                val results = buildResults(clipboardBeans, collectionBeans)
                adapter.submitList(results)
                emptyHint.setText(R.string.clipboard_search_empty)
                emptyHint.isVisible = results.isEmpty()
            }
    }

    private fun buildResults(
        clipboardBeans: List<DatabaseBean>,
        collectionBeans: List<DatabaseBean>,
    ): List<SearchResult> {
        val merged =
            clipboardBeans.map { SearchResult(it, ClipboardSource.CLIPBOARD) } +
                collectionBeans.map { SearchResult(it, ClipboardSource.COLLECTION) }
        return merged.sortedWith(
            compareByDescending<SearchResult> { it.bean.pinned }
                .thenByDescending { it.bean.time },
        )
    }
}

/**
 * 结果区容器：键盘区展开时，面板上的纵向滑动先收起键盘区，同一次手势继续交给
 * 结果列表滚动；键盘区已收起时就是正常的结果列表滚动。
 */
private class SearchPanelBody(ctx: Context) : FrameLayout(ctx) {
    var onSwipeToHide: (() -> Unit)? = null
    var keyboardAreaVisible = true

    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var handled = false

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                handled = false
            }

            MotionEvent.ACTION_MOVE -> if (!handled && keyboardAreaVisible) {
                val dx = abs(ev.x - downX)
                val dy = abs(ev.y - downY)
                if (dy > touchSlop * 2 && dy > dx) {
                    handled = true
                    // 只收起键盘区，不拦截手势：若在这里消费掉本次滑动，列表要等
                    // 用户抬手再滑一次才能滚动，看起来像两段式卡住。
                    onSwipeToHide?.invoke()
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> handled = false
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean = true
}

/**
 * 无焦点的搜索框：输入由 Rime 消息直接写进文本，但用户仍需要看到插入点，
 * 因此在插入点位置自绘一根闪烁光标。焦点与选区都不走框架，选区由 Ctrl+A 或
 * Shift+方向键建立，高亮同样自绘。
 */
private class SearchField(
    ctx: Context,
    caretColor: Int,
) : EditText(ctx) {
    private companion object {
        const val BLINK_INTERVAL_MS = 530L
    }

    private val caretPaint = Paint().apply { color = caretColor }
    private val selectionPaint =
        Paint().apply { color = ColorUtils.setAlphaComponent(caretColor, 0x40) }
    private val overwritePaint =
        Paint().apply { color = ColorUtils.setAlphaComponent(caretColor, 0x33) }
    private val caretWidth =
        (resources.displayMetrics.density * 1.5f).roundToInt().coerceAtLeast(1)
    private var caretOn = true
    private var caretActive = true

    /** Insert 切换的改写模式：输入的字符替换插入点后面的字符，而不是插进去。 */
    var isOverwrite = false
        private set

    /** Shift 扩选时固定不动的一端；-1 表示当前没有正在进行的扩选。 */
    private var extendAnchor = -1

    private val blinkRunnable =
        object : Runnable {
            override fun run() {
                caretOn = !caretOn
                invalidate()
                postDelayed(this, BLINK_INTERVAL_MS)
            }
        }

    /**
     * 光标刚移动过时重新计时：立即保持可见，隔一个周期后再开始闪烁。
     * 否则连续按方向键时正好落在“灭”的相位，光标会一路忽隐忽现。
     */
    private fun restartBlink() {
        removeCallbacks(blinkRunnable)
        caretOn = caretActive
        invalidate()
        if (caretActive) postDelayed(blinkRunnable, BLINK_INTERVAL_MS)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        restartBlink()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blinkRunnable)
        super.onDetachedFromWindow()
    }

    /** 点击搜索框时把插入点落到点中的字符处，与普通编辑框一致。 */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val offset = getOffsetForPosition(event.x, event.y)
            if (offset >= 0) setCaret(offset)
        }
        return super.onTouchEvent(event)
    }

    fun setCaretActive(active: Boolean) {
        if (caretActive == active) return
        caretActive = active
        restartBlink()
    }

    fun toggleOverwrite() {
        isOverwrite = !isOverwrite
        restartBlink()
    }

    fun setCaret(position: Int) {
        extendAnchor = -1
        setSelection(position.coerceIn(0, text.length))
        restartBlink()
    }

    fun resetSelectionAnchor() {
        extendAnchor = -1
    }

    /** 左右方向键：有选区且不扩选时先收拢到对应一端，否则按字符/词步进。 */
    fun moveCaret(
        forward: Boolean,
        byWord: Boolean,
        extend: Boolean,
    ) {
        val len = text.length
        val start = selectionStart.coerceIn(0, len)
        val end = selectionEnd.coerceIn(0, len)
        if (!extend) {
            extendAnchor = -1
            val target =
                if (start != end) {
                    if (forward) end else start
                } else {
                    stepPosition(start, forward, byWord)
                }
            setSelection(target)
            restartBlink()
            return
        }
        val anchor: Int
        val moving: Int
        if (extendAnchor >= 0) {
            anchor = extendAnchor
            moving = if (start == anchor) end else start
        } else {
            // Ctrl+A 等已有的选区按正向处理：固定左端，从右端开始移动。
            anchor = start
            moving = end
            extendAnchor = anchor
        }
        val target = stepPosition(moving, forward, byWord)
        setSelection(minOf(anchor, target), maxOf(anchor, target))
        restartBlink()
    }

    /** 行首/行尾：扩选时固定选区另一端。 */
    fun moveCaretTo(
        position: Int,
        extend: Boolean,
    ) {
        val len = text.length
        val target = position.coerceIn(0, len)
        if (!extend) {
            extendAnchor = -1
            setSelection(target)
            restartBlink()
            return
        }
        val anchor =
            if (extendAnchor >= 0) {
                extendAnchor
            } else {
                selectionStart.coerceIn(0, len).also { extendAnchor = it }
            }
        setSelection(minOf(anchor, target), maxOf(anchor, target))
        restartBlink()
    }

    private fun stepPosition(
        pos: Int,
        forward: Boolean,
        byWord: Boolean,
    ): Int {
        val editable = text
        val len = editable.length
        if (!byWord) return (pos + if (forward) 1 else -1).coerceIn(0, len)
        var p = pos
        if (forward) {
            while (p < len && !editable[p].isLetterOrDigit()) p++
            while (p < len && editable[p].isLetterOrDigit()) p++
        } else {
            while (p > 0 && !editable[p - 1].isLetterOrDigit()) p--
            while (p > 0 && editable[p - 1].isLetterOrDigit()) p--
        }
        return p
    }

    override fun onSelectionChanged(
        selStart: Int,
        selEnd: Int,
    ) {
        super.onSelectionChanged(selStart, selEnd)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val layout = layout
        // 有选区时画选区高亮、不画光标。
        val start = selectionStart
        val end = selectionEnd
        if (layout != null && start >= 0 && end >= 0 && start != end) {
            val maxX = (width - paddingRight).toFloat().coerceAtLeast(paddingLeft.toFloat())
            val startX =
                (paddingLeft + layout.getPrimaryHorizontal(start.coerceIn(0, text.length)))
                    .coerceIn(paddingLeft.toFloat(), maxX)
            val endX =
                (paddingLeft + layout.getPrimaryHorizontal(end.coerceIn(0, text.length)))
                    .coerceIn(paddingLeft.toFloat(), maxX)
            val top = (paddingTop + layout.getLineTop(0)).toFloat()
            val bottom = (paddingTop + layout.getLineBottom(0)).toFloat()
            canvas.drawRect(minOf(startX, endX), top, maxOf(startX, endX), bottom, selectionPaint)
            return
        }
        if (!caretActive || !caretOn) return
        val top: Float
        val bottom: Float
        val x: Float
        if (layout == null) {
            x = paddingLeft.toFloat()
            top = paddingTop.toFloat()
            bottom = (height - paddingBottom).toFloat()
        } else {
            // 插入点按当前光标位置绘制；文本省略时坐标钳到可见范围内。
            val caret = start.coerceIn(0, text.length)
            val maxX = (width - paddingRight - caretWidth).toFloat()
                .coerceAtLeast(paddingLeft.toFloat())
            x = (paddingLeft + layout.getPrimaryHorizontal(caret)).coerceIn(paddingLeft.toFloat(), maxX)
            top = (paddingTop + layout.getLineTop(0)).toFloat()
            bottom = (paddingTop + layout.getLineBottom(0)).toFloat()
            // 改写模式：把将被替换的字符整格涂成半透明块，插入点细线仍画在最前。
            if (isOverwrite && caret < text.length) {
                val limitX = (width - paddingRight).toFloat().coerceAtLeast(paddingLeft.toFloat())
                val cellEnd =
                    (paddingLeft + layout.getPrimaryHorizontal(caret + 1)).coerceIn(x, limitX)
                canvas.drawRect(x, top, cellEnd, bottom, overwritePaint)
            }
        }
        canvas.drawRect(x, top, x + caretWidth, bottom, caretPaint)
    }
}
