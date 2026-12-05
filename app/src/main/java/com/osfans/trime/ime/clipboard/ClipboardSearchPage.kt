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
 * 搜索页：合并结果列表 + 固定在页面底部的搜索框。
 *
 * 页面只负责显示与查询；输入由键盘（Rime）产生，经
 * [TrimeInputMethodService.setClipboardSearchInputActive] 重定向到 [searchField]。
 * 点击搜索框或目标应用的输入框都会把输入交给对应的一侧；点条目粘贴始终写进目标应用。
 * 键盘区展开时在面板上纵向滑动即收起键盘区，点击搜索框重新展开。
 *
 * 搜索框没有焦点，输入串由 Rime 的逐字编码写进来；为了仍有“正在输入”的反馈，
 * 文字尾部自绘一根闪烁光标（见 [SearchField]），只有搜索框接管输入时才显示。
 */
class ClipboardSearchPage(
    override val ctx: Context,
    private val theme: Theme,
    private val service: TrimeInputMethodService,
    private val windowManager: BoardWindowManager,
    private val onExit: (returnToKeyboard: Boolean) -> Unit,
    private val onFocusSearchField: () -> Unit,
    private val onHideKeyboard: () -> Unit,
) : Ui {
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

    val searchField: EditText =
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
                    setAlpha(0.6f)
                }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPaddingDp(10)
            isVisible = false
            setOnClickListener {
                searchField.text.clear()
                // 同时丢弃 Rime 的编码，否则下一次按键会把清空前的内容重新写回搜索框。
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
            add(listArea, lParams(matchParent, 0, weight = 1f))
            add(searchBarWrapper, lParams(matchParent, wrapContent))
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
        (searchField as SearchField).setCaretActive(active)
    }

    /**
     * 键盘区（工具栏 + 键区）当前是否展开：展开时面板上的纵向滑动用来收起键盘，
     * 收起后恢复成正常的结果列表滚动。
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
                // Rime 的逐字编码也会写进搜索框，稍作等待避免每个字母查一次库。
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
 * 结果区容器：键盘区展开时，面板上的纵向滑动直接收起键盘区；
 * 键盘区已收起时放行，恢复成正常的结果列表滚动。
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
                    onSwipeToHide?.invoke()
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> handled = false
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean = true
}

/**
 * 无焦点的搜索框：输入来自 Rime 重定向的输入连接，但用户仍需要看到插入点，
 * 因此在文字尾部自绘一根闪烁光标（不参与焦点与选区）。
 */
private class SearchField(
    ctx: Context,
    caretColor: Int,
) : EditText(ctx) {
    private val caretPaint = Paint().apply { color = caretColor }
    private val caretWidth =
        (resources.displayMetrics.density * 1.5f).roundToInt().coerceAtLeast(1)
    private var caretOn = true
    private var caretActive = true

    private val blinkRunnable =
        object : Runnable {
            override fun run() {
                caretOn = !caretOn
                invalidate()
                postDelayed(this, 530L)
            }
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postDelayed(blinkRunnable, 530L)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blinkRunnable)
        super.onDetachedFromWindow()
    }

    fun setCaretActive(active: Boolean) {
        if (caretActive == active) return
        caretActive = active
        caretOn = active
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!caretActive || !caretOn) return
        val layout = layout
        val top: Float
        val bottom: Float
        val x: Float
        if (layout == null) {
            x = paddingLeft.toFloat()
            top = paddingTop.toFloat()
            bottom = (height - paddingBottom).toFloat()
        } else {
            x =
                (paddingLeft + layout.getPrimaryHorizontal(layout.getLineEnd(0)))
                    .coerceAtMost((width - paddingRight - caretWidth).toFloat())
            top = (paddingTop + layout.getLineTop(0)).toFloat()
            bottom = (paddingTop + layout.getLineBottom(0)).toFloat()
        }
        canvas.drawRect(x, top, x + caretWidth, bottom, caretPaint)
    }
}
