/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import androidx.core.view.doOnNextLayout
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexWrap
import com.google.android.flexbox.FlexboxLayoutManager
import com.osfans.trime.R
import com.osfans.trime.core.CandidateProto
import com.osfans.trime.core.Candidates
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.daemon.launchOnReady
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.bar.InputBarDelegate
import com.osfans.trime.ime.bar.UnrollButtonStateMachine
import com.osfans.trime.ime.broadcast.InputBroadcastReceiver
import com.osfans.trime.ime.candidates.unrolled.decoration.FlexboxVerticalDecoration
import com.osfans.trime.ime.core.InputView
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.dependency.InputDependencyManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.views.dsl.recyclerview.recyclerView
import kotlin.math.max

class CompactCandidateDelegate : InputBroadcastReceiver {
    private val di = InputDependencyManager.getInstance().di
    private val context: Context by di.instance()
    val service: TrimeInputMethodService by di.instance()
    val rime: RimeSession by di.instance()
    val theme: Theme by di.instance()
    private val inputView: InputView by di.instance()
    val bar: InputBarDelegate by di.instance()

    private val fillStyle by AppPrefs.defaultInstance().keyboard.horizontalCandidateMode

    /** 只有自由滚动模式允许横向滚动；其余填充样式保持原有的换行、不可滚动行为。 */
    private val freeScroll: Boolean
        get() = fillStyle == CompactCandidateMode.FREE_SCROLL

    private val maxSpanCountPref by lazy {
        AppPrefs.defaultInstance().keyboard.run {
            if (context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT) {
                maxSpanCount
            } else {
                maxSpanCountLandscape
            }
        }
    }

    private var layoutMinWidth = 0
    private var layoutFlexGrow = 0f

    /**
     * (for [CompactCandidateMode.AUTO_FILL] only)
     * Second layout pass is needed when:
     * [^1] total candidates count < maxSpanCount && [^2] RecyclerView cannot display all of them
     * In that case, displayed candidates should be stretched evenly (by setting flexGrow to 1.0f).
     */
    private var secondLayoutPassNeeded = false
    private var secondLayoutPassDone = false

    /** 候选内容更新通知；true 表示整组候选换了（需要回到行首），false 表示只是高亮变了。 */
    private val _unrolledRefresh =
        MutableSharedFlow<Boolean>(
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    /** 只在候选列表更新时发射；候选栏横向滚动不触发，展开面板因此不会跟着滚动反复重置。 */
    val unrolledRefresh = _unrolledRefresh.asSharedFlow()

    /** 上一次的候选，用来区分「换了一组候选」还是「快捷键只挪了高亮」。 */
    private var lastCandidates: Array<CandidateProto>? = null

    /** 引擎当前一轮候选的分页大小；拖动补满导航窗口时按它计算窗口大小。 */
    private var currentPageSize = 0

    /** 候选轮次标记：补取期间候选换了（打字、翻页、换组），补取结果即作废。 */
    private var candidateGeneration = 0

    /** 拖动时补满窗口的异步任务；再次拖动或候选更新时重开。 */
    private var windowLoadJob: Job? = null

    /** 上次同步给引擎的打字取数基准；偏好改了不会重建输入视图，候选取数时按变化补推。 */
    private var prefetchSpanSent = -1

    /** 候选栏当前展示的窗口在整份候选里的全局起点。 */
    var windowStart: Int = 0
        private set

    /** 引擎当前高亮的全局下标，-1 表示没有高亮。 */
    var highlightedIndex: Int = -1
        private set

    /** 自由滚动下，展开面板打开期间候选栏裁到断点：断点后的候选由面板展示，候选栏仍可手动滚动。 */
    var unrolledActive: Boolean = false
        private set

    /** 面板打开期间冻结的展开断点（整份候选里的全局下标），-1 表示未冻结。 */
    private var frozenGlobalOffset = -1

    /** 候选栏当前是否处于裁切状态，关闭面板时据此还原。 */
    private var barTrimmed = false

    fun setUnrolledActive(active: Boolean) {
        if (active == unrolledActive) return
        unrolledActive = active
        if (active) {
            // 打开时把待处理的快捷键滚动一并作废，面板打开期间不做自动滚动
            pendingRevealPosition = -1
            view.stopScroll()
            if (freeScroll) {
                // 断点之后的候选交给面板；候选栏保留断点前的部分并继续可滚，
                // 断点前最后一条只露了个头时，手动滚一下就能看全。
                // 记录全局下标：面板打开期间窗口若整页滑动，断点仍指向同一候选
                frozenGlobalOffset = windowStart + computeUnrollOffset()
                applyBarTrim()
            }
        } else {
            frozenGlobalOffset = -1
            restoreBar()
            // 关闭面板时按钮状态按裁切前的候选算过一次，还原后要按完整窗口重算：
            // 清掉去重缓存，避免算出的状态和开面板前相同时被跳过
            lastUnrollOffset = -1
            lastUnrollEmpty = null
        }
    }

    /** 面板接管断点之后的候选：候选栏只提交断点之前的部分（尾部本就是不可见条目，视觉不变）。 */
    private fun applyBarTrim() {
        val data = lastCandidates ?: return
        val count = trimCount(data.size)
        if (count !in 0 until data.size) return
        barTrimmed = true
        adapter.updateCandidates(
            data.copyOfRange(0, count),
            adapter.total,
            highlightedIndex - windowStart,
        )
    }

    /** 面板关闭：还原完整窗口，断点之后的候选重新回到候选栏。 */
    private fun restoreBar() {
        if (!barTrimmed) return
        barTrimmed = false
        val data = lastCandidates ?: return
        adapter.updateCandidates(data, adapter.total, highlightedIndex - windowStart)
    }

    /** 断点相对当前窗口的局部下标；窗口整体滑动后按全局断点重新换算，不会把面板起点带偏。 */
    private fun trimCount(candidatesSize: Int): Int = (frozenGlobalOffset - windowStart).coerceIn(0, candidatesSize)

    /**
     * 面板打开期间候选栏只保留断点之前的候选；断点后的滚不到，也就不会和面板重复。
     * 断点已落在窗口起点之前（窗口滑过断点）时返回空列表，候选全部交给面板展示。
     */
    private fun trimmedBarCandidates(candidates: Array<CandidateProto>): Array<CandidateProto> {
        val count = trimCount(candidates.size)
        return if (count in 0 until candidates.size) candidates.copyOfRange(0, count) else candidates
    }

    /** 上次算出的起点与空状态，避免布局、滚动过程中重复推送按钮状态。 */
    private var lastUnrollOffset = -1
    private var lastUnrollEmpty: Boolean? = null

    /**
     * 展开面板的起点：候选栏里第一个完全没有露出的候选。
     * 已完整滚出左侧的候选不再重复展示；部分露出的候选留在候选栏里，
     * 面板从它后面开始，避免断点处上下重复。面板打开期间这个起点被冻结，
     * 候选栏裁到它之前（[applyBarTrim]）。
     * 所有候选都已露出时返回 [CompactCandidateViewAdapter.itemCount]。
     */
    private fun computeUnrollOffset(): Int {
        val count = adapter.itemCount
        if (count == 0) return 0
        val leftEdge = view.paddingLeft
        val topEdge = view.paddingTop
        val rightEdge = view.width - view.paddingRight
        val bottomEdge = view.height - view.paddingBottom
        if (rightEdge <= leftEdge || bottomEdge <= topEdge) return count
        // 从第一个还有视图的候选开始：更早的候选已经滚出左侧，
        // LinearLayoutManager 会回收它们，从 0 找会把起点错误地拉回已经滚过的候选
        var firstAttached = count
        for (i in 0 until layoutManager.childCount) {
            val child = layoutManager.getChildAt(i) ?: continue
            val position = layoutManager.getPosition(child)
            if (position in 0 until firstAttached) firstAttached = position
        }
        for (i in firstAttached until count) {
            // 尚未布局的候选一定在可视区之外（右侧，或换行区的下一行）
            val child = layoutManager.findViewByPosition(i) ?: return i
            // 已经完整滚出左侧或上方的候选不再重复展示
            if (child.right <= leftEdge || child.bottom <= topEdge) continue
            // 右侧越界，或换行到可见区下方（填充样式的溢出部分），都算没有露出
            if (child.left >= rightEdge || child.top >= bottomEdge) return i
        }
        return count
    }

    /**
     * 刷新展开按钮状态。
     * 起点已经越过全部候选、且引擎确认没有更多候选（[CompactCandidateViewAdapter.total]
     * 不再是 -1）时才隐藏按钮，保证展开面板里一定有内容可看。
     */
    fun refreshUnrolled(force: Boolean = false) {
        // 面板打开期间候选栏已裁到断点，计数不再代表整份候选，按钮状态也无关紧要
        if (unrolledActive) return
        val offset = computeUnrollOffset()
        val empty = isEmptyState(offset)
        if (!force && offset == lastUnrollOffset && empty == lastUnrollEmpty) return
        lastUnrollOffset = offset
        lastUnrollEmpty = empty
        bar.unrollButtonStateMachine.push(
            UnrollButtonStateMachine.TransitionEvent.UnrolledCandidatesUpdated,
            UnrollButtonStateMachine.BooleanKey.UnrolledCandidatesEmpty to empty,
        )
    }

    /** 展开面板的全局起点：面板打开期间使用冻结的断点，不跟随候选栏滚动或窗口滑动。 */
    fun globalUnrollOffset(): Int = if (unrolledActive && frozenGlobalOffset >= 0) frozenGlobalOffset else windowStart + computeUnrollOffset()

    /** 展开面板是否已无内容可看：没有候选，或候选栏已滚到末尾且引擎确认没有更多候选。 */
    fun isUnrolledEmpty(): Boolean = isEmptyState(computeUnrollOffset())

    /** 引擎菜单是否已无候选；面板据此决定退回键盘窗口，不能看候选栏（它可能只是被裁空）。 */
    val isCandidateMenuEmpty: Boolean
        get() = lastCandidates.isNullOrEmpty()

    private fun isEmptyState(offset: Int): Boolean {
        val count = adapter.itemCount
        // 没有候选时 total 还停留在默认的 -1，绝不能据此显示按钮
        return count == 0 || (offset >= count && adapter.total != -1)
    }

    val adapter by lazy {
        CompactCandidateViewAdapter(
            theme,
            // 自由滚动保留候选自然宽度，禁止 flex 把整行压进容器；填充样式恢复默认收缩
            itemFlexShrink = if (freeScroll) 0f else 1f,
        ).apply {
            setOnItemClickListener { _, _, position ->
                rime.launchOnReady { it.selectCandidate(position + windowStart, global = true) }
            }
            setOnItemLongClickListener { _, view, position ->
                inputView.showCandidateActionMenu(
                    position + windowStart,
                    items[position].text,
                    view,
                    global = true,
                )
                true
            }
        }
    }

    fun updateLayoutParams(minWidth: Int, flexGrow: Float) {
        layoutMinWidth = minWidth
        layoutFlexGrow = flexGrow
    }

    /**
     * AUTO_FILL 的条目最小宽度由候选栏实际宽度决定。首次输入时候选栏还没有显示过
     * （候选页处于 GONE，从未测量），绑定阶段 [view] 的宽度仍是 0，算出的最小宽度
     * 为负，条目只会按自然宽度排列。布局完成、宽度就绪后必须补算一次并应用到已绑定
     * 的条目上，后续绑定才能拿到正确值。
     */
    private fun applyAutoFillMinWidth() {
        if (fillStyle != CompactCandidateMode.AUTO_FILL) return
        val width = view.width
        if (width <= 0) return
        val minWidth = width / maxSpanCountPref.getValue() - separatorDrawable.intrinsicWidth
        if (minWidth == layoutMinWidth && minWidth == adapter.layoutMinWidth) return
        layoutMinWidth = minWidth
        adapter.updateLayoutParams(minWidth, layoutFlexGrow)
        for (i in 0 until layoutManager.childCount) {
            layoutManager.getChildAt(i)?.updateLayoutParams<FlexboxLayoutManager.LayoutParams> {
                // 只补最小宽度，flexGrow 留给第二遍布局按需设置
                this.minWidth = minWidth
            }
        }
    }

    /**
     * 自由滚动用普通横向列表：自然宽度、单行、标准滚动；
     * 填充样式保持 flexbox 换行布局且不可滚动，能放几个显示几个。
     * 展开面板打开期间候选栏仍可滚动：列表已裁到断点，滚不过去就不会和面板重复。
     */
    val layoutManager: RecyclerView.LayoutManager by lazy {
        if (freeScroll) {
            object : LinearLayoutManager(context, RecyclerView.HORIZONTAL, false) {
                override fun onLayoutCompleted(state: RecyclerView.State?) {
                    super.onLayoutCompleted(state)
                    this@CompactCandidateDelegate.onCandidatesLayoutCompleted()
                }
            }
        } else {
            object : FlexboxLayoutManager(context) {
                init {
                    flexWrap = FlexWrap.WRAP
                }

                // 填充样式不可滚动：能放几个显示几个，溢出的候选交给展开面板
                override fun canScrollHorizontally(): Boolean = false

                override fun canScrollVertically(): Boolean = false

                override fun onLayoutCompleted(state: RecyclerView.State?) {
                    super.onLayoutCompleted(state)
                    if (secondLayoutPassNeeded) {
                        val cnt = this.childCount
                        if (cnt < adapter.itemCount) {
                            // [^2] RecyclerView can't display all candidates
                            // update LayoutParams in onLayoutCompleted would trigger another
                            // onLayoutCompleted, skip the second one to avoid infinite loop
                            if (!secondLayoutPassDone) {
                                secondLayoutPassDone = true
                                for (i in 0 until cnt) {
                                    getChildAt(i)!!.updateLayoutParams<LayoutParams> {
                                        flexGrow = 1f
                                    }
                                }
                            }
                        } else {
                            secondLayoutPassNeeded = false
                        }
                    }
                    this@CompactCandidateDelegate.onCandidatesLayoutCompleted()
                }
            }
        }
    }

    /** 布局完成后才知道可见边界，重新计算展开面板起点；AUTO_FILL 还要补算最小宽度。 */
    private fun onCandidatesLayoutCompleted() {
        refreshUnrolled()
        applyAutoFillMinWidth()
    }

    init {
        // 只有自由滚动模式需要整页窗口；其余样式保持从第 0 条开始的原有行为
        rime.launchOnReady { it.setCandidateWindowingMode(freeScroll) }
        syncPrefetchSpan()
    }

    /** 打字时的取数基准：一屏取方案分页与每行最大候选词数的较大值。 */
    private fun syncPrefetchSpan() {
        val span = maxSpanCountPref.getValue()
        if (span == prefetchSpanSent) return
        prefetchSpanSent = span
        rime.launchOnReady { it.setCandidatePrefetchSpan(span) }
    }

    private val separatorDrawable by lazy {
        ShapeDrawable(RectShape()).apply {
            val spacing = theme.generalStyle.candidateSpacing
            val intrinsicSize = max(spacing, context.dp(spacing)).toInt()
            intrinsicWidth = intrinsicSize
            intrinsicHeight = intrinsicSize
            paint.color = ColorManager.getColor("candidate_separator_color")
        }
    }

    val view by lazy {
        context.recyclerView(R.id.candidate_view) {
            itemAnimator = null
            isFocusable = false
            isFocusableInTouchMode = false
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                defaultFocusHighlightEnabled = false
            }
            adapter = this@CompactCandidateDelegate.adapter
            layoutManager = this@CompactCandidateDelegate.layoutManager
            addOnScrollListener(
                object : RecyclerView.OnScrollListener() {
                    override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                        // 手指拖动不产生引擎事件：打字只取了一屏，拖动时才把导航窗口补满，
                        // 滚到缓冲末尾前补取结果已经落地，不会出现等数据的停顿
                        if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                            this@CompactCandidateDelegate.ensureWindowLoaded()
                        }
                    }

                    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                        // 滚动改变了右侧可见边界，重新计算展开面板起点
                        if (dx != 0) this@CompactCandidateDelegate.refreshUnrolled()
                    }
                },
            )
            addItemDecoration(FlexboxVerticalDecoration(separatorDrawable))
        }
    }

    override fun onCandidateListUpdate(data: Candidates.Bulk) {
        val (total, start, highlighted, pageSize, candidates) = data
        currentPageSize = pageSize
        candidateGeneration++
        syncPrefetchSpan()
        // 窗口起点变化同样要重提交：候选栏条目的点击/长按按 windowStart 换算全局下标，
        // 复用旧列表会让映射错位（例如方案切换分页大小时内容相同、窗口不同）
        val windowStartChanged = start != windowStart
        windowStart = start
        // 候选栏里用的是窗口内的局部下标，引擎给的是整份候选里的全局下标
        val localHighlighted = highlighted - start
        // 引擎翻页保持高亮在页内的位置，对齐目标是所在分页的第一条，不是高亮本身
        val localPageStart = pageStartOf(highlighted, pageSize) - start

        val maxSpanCount = maxSpanCountPref.getValue()

        when (fillStyle) {
            CompactCandidateMode.NEVER_FILL -> {
                layoutMinWidth = 0
                layoutFlexGrow = 0f
                secondLayoutPassNeeded = false
            }

            CompactCandidateMode.AUTO_FILL -> {
                layoutMinWidth = view.width / maxSpanCount - separatorDrawable.intrinsicWidth
                layoutFlexGrow = if (candidates.size < maxSpanCount) 0f else 1f
                // [^1] total candidates count < maxSpanCount
                secondLayoutPassNeeded = candidates.size < maxSpanCount
                secondLayoutPassDone = false
            }

            CompactCandidateMode.ALWAYS_FILL -> {
                layoutMinWidth = 0
                layoutFlexGrow = 1f
                secondLayoutPassNeeded = false
            }

            CompactCandidateMode.FREE_SCROLL -> {
                layoutMinWidth = 0
                layoutFlexGrow = 0f
                secondLayoutPassNeeded = false
            }
        }

        val previousHighlighted = highlightedIndex
        val candidatesChanged = windowStartChanged || lastCandidates?.contentEquals(candidates) != true
        val highlightedChanged = highlighted != previousHighlighted
        // 引擎翻页后高亮停留在页内的原位置，因此「分页第一条变了」才是翻页；
        // 只挪一格且仍在同一页时不能按分页对齐，否则候选栏会被整行拽回页首
        val pageStart = pageStartOf(highlighted, pageSize)
        val previousPageStart = pageStartOf(previousHighlighted, pageSize)
        val pageTurned = pageSize > 0 && pageStart != previousPageStart
        // 反向翻页时高亮落在上一页末尾，对齐页首会把高亮甩出可视区：
        // 这种情况只保证高亮可见，正向翻页才按分页第一条对齐
        val pageTurnedBackward = pageTurned && pageStart < previousPageStart
        lastCandidates = candidates
        highlightedIndex = highlighted

        adapter.updateLayoutParams(layoutMinWidth, layoutFlexGrow)
        if (candidatesChanged) {
            // 面板打开时候选栏只提交断点之前的部分，避免和面板上下重复
            val barData = if (unrolledActive && freeScroll) trimmedBarCandidates(candidates) else candidates
            // 裁切态以本次实际提交的数据为准：面板打开期间窗口滑动可能让断点
            // 落回窗口内（开始裁切）或移出窗口（不再裁切），关闭时要据此还原
            barTrimmed = unrolledActive && barData.size != candidates.size
            adapter.updateCandidates(
                barData,
                total,
                localHighlighted,
                // 列表提交完成后再对齐：换组候选/正向翻页后从新分页的第一条开始显示，
                // 不按高亮对齐，否则高亮之前的同页候选会被跳过；反向翻页高亮在上一页
                // 末尾，按页首对齐反而看不到高亮；窗口随机身高亮整页滑动不属于翻页，
                // 保持高亮可见即可；面板打开期间候选栏可以手动滚动，不做自动滚动
                Runnable {
                    if (freeScroll && !unrolledActive && candidates.isNotEmpty()) {
                        // 列表刚换过：先停掉上一轮可能还在跑的平滑动画，避免继续朝旧目标滚
                        view.stopScroll()
                        if (!highlightedChanged || (pageTurned && !pageTurnedBackward)) {
                            alignCandidateToStart(localPageStart.coerceAtLeast(0))
                        } else {
                            revealCandidate(localHighlighted)
                        }
                    }
                },
            )
        } else {
            // 只是高亮挪了位置：不重新提交整列表，避免候选栏反复重绑跳动
            adapter.updateHighlight(total, localHighlighted)
        }
        refreshUnrolled(force = true)
        // 通知展开面板：整组候选换了才回到起点，只挪高亮时保持面板当前位置
        _unrolledRefresh.tryEmit(candidatesChanged)

        // 填充样式不滚动：候选栏只展示能放下的部分，不做高亮跟随。
        // 换组候选的对齐在提交回调里做；面板打开期间不做自动滚动，避免打断手动滚动。
        if (!freeScroll || unrolledActive || candidates.isEmpty() || candidatesChanged) return
        if (highlightedChanged) {
            if (pageTurned && !pageTurnedBackward) {
                // 正向翻页：新分页的第一条贴到候选栏开头
                alignCandidateToStart(localPageStart.coerceAtLeast(0))
            } else {
                // 同页移动或反向翻页：最小位移把选中的候选拉进可见区，不拽整行；
                // 目标已有视图时走平滑滚动，和液态 tab 的补位方式一致
                revealCandidate(localHighlighted, smooth = true)
            }
        }
    }

    /**
     * 拖动候选栏时把窗口补满导航大小。打字只按一屏取候选，手指拖动不经过引擎，
     * 由这里异步补取；拖动一开始就发起，滚到缓冲末尾前结果已经落地，不会等数据。
     */
    private fun ensureWindowLoaded() {
        if (!freeScroll || unrolledActive) return
        val window = max(24, currentPageSize)
        val loaded = adapter.itemCount
        // 已确认没有更多候选（total 不再是 -1）时补取没有意义
        if (loaded == 0 || loaded >= window || adapter.total != -1) return
        val generation = candidateGeneration
        val start = windowStart
        windowLoadJob?.cancel()
        windowLoadJob = service.lifecycleScope.launch {
            val fetched = rime.runOnReady { getCandidates(start, window + 1) }
            // 补取期间候选换了（打字、翻页、换组）或窗口已经滑动，结果作废
            if (generation != candidateGeneration || start != windowStart) return@launch
            if (unrolledActive) return@launch
            val hasMore = fetched.size > window
            // copyOf 会把元素类型放宽成可空，这里显式截取，保持 Array<CandidateProto>
            val data = if (hasMore) Array(window) { fetched[it] } else fetched
            if (data.size <= loaded) return@launch
            lastCandidates = data
            adapter.updateCandidates(
                data,
                if (hasMore) -1 else start + data.size,
                highlightedIndex - start,
            )
            refreshUnrolled(force = true)
        }
    }

    /** 高亮所在分页的第一条候选的全局下标；分页大小未知（无候选）时退回高亮本身。 */
    private fun pageStartOf(
        highlighted: Int,
        pageSize: Int,
    ): Int = if (pageSize > 0) {
        highlighted.coerceAtLeast(0) / pageSize * pageSize
    } else {
        highlighted.coerceAtLeast(0)
    }

    /** 待展示的高亮位置；同一帧内连续移动时只处理最后一次。 */
    private var pendingRevealPosition = -1
    private var pendingRevealSmooth = false
    private var revealScheduled = false

    /** 把 [position] 处的候选滚动到完整可见；快捷键连发时合并到同一帧处理。 */
    private fun revealCandidate(
        position: Int,
        smooth: Boolean = false,
    ) {
        if (position < 0) return
        pendingRevealPosition = position
        pendingRevealSmooth = smooth
        if (revealScheduled) return
        revealScheduled = true
        view.post {
            revealScheduled = false
            val target = pendingRevealPosition
            val smoothScroll = pendingRevealSmooth
            pendingRevealPosition = -1
            if (target < 0 || target >= adapter.itemCount) return@post
            if (layoutManager.findViewByPosition(target) == null) {
                // 目标项尚未布局（还在可见区之外）：先滚到它，布局完成后再保证完整可见。
                // 不能用 view.post 校正：它可能早于布局完成，目标没有视图时会静默不动；
                // 大跳必须瞬时完成，先停掉可能还在跑的平滑动画，避免朝旧目标继续滚
                view.stopScroll()
                layoutManager.scrollToPosition(target)
                view.doOnNextLayout { scrollToVisible(target) }
            } else {
                scrollToVisible(target, smoothScroll)
            }
        }
    }

    /**
     * 把 [position] 处的候选贴到候选栏左缘：翻页、换组候选后都走这里。
     * 与 [scrollToVisible] 的最小位移不同，它不要求目标条目已有视图。
     * 不额外回拉内容末端：分页第一条必须贴左，页尾空白由后续候选自然填充或留白。
     */
    private fun alignCandidateToStart(position: Int) {
        if (position < 0 || position >= adapter.itemCount) return
        val lm = layoutManager as? LinearLayoutManager ?: return
        pendingRevealPosition = -1
        view.stopScroll()
        lm.scrollToPositionWithOffset(position, 0)
    }

    /**
     * 最小位移滚动到可见。自由滚动已改用 LinearLayoutManager，最小位移可安全地用平滑
     * 滚动（与液态 tab 一致：目标已有视图时只补差的那一段）；翻页、换组、候选内容
     * 变化仍走瞬时定位，避免列表重排打断动画造成来回跳。
     */
    private fun scrollToVisible(
        position: Int,
        smooth: Boolean = false,
    ) {
        val child = layoutManager.findViewByPosition(position) ?: return
        val overflowLeft = child.left - view.paddingLeft
        val overflowRight = child.right - (view.width - view.paddingRight)
        when {
            // 候选比可视区还宽时优先露出左边界
            overflowLeft < 0 -> scrollBy(overflowLeft, smooth)

            overflowRight > 0 -> scrollBy(overflowRight, smooth)
        }
    }

    private fun scrollBy(
        dx: Int,
        smooth: Boolean,
    ) {
        if (smooth) view.smoothScrollBy(dx, 0) else view.scrollBy(dx, 0)
    }
}
