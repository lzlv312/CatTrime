/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core

import com.osfans.trime.ime.core.InlinePreeditMode
import kotlinx.coroutines.flow.SharedFlow

interface RimeApi {
    val messageFlow: SharedFlow<RimeMessage<*>>

    val isReady: Boolean

    val schemaCached: RimeSchema

    val statusCached: StatusProto

    val compositionCached: CompositionProto

    val hasMenu: Boolean

    val paging: Boolean

    suspend fun isEmpty(): Boolean

    suspend fun deploy()

    suspend fun updateConfig()

    suspend fun syncUserData(): Boolean

    suspend fun processKey(
        value: Int,
        modifiers: UInt = 0u,
        isVirtual: Boolean = true,
    ): Boolean

    suspend fun processKey(
        value: KeyValue,
        modifiers: KeyModifiers,
        isVirtual: Boolean = true,
    ): Boolean

    suspend fun simulateKeySequence(
        sequence: String,
    ): Boolean

    suspend fun selectCandidate(idx: Int, global: Boolean): Boolean

    suspend fun deleteCandidate(idx: Int, global: Boolean): Boolean

    suspend fun changeCandidatePage(backward: Boolean): Boolean

    suspend fun moveCursorPos(position: Int)

    suspend fun availableSchemata(): Array<SchemaItem>

    suspend fun enabledSchemata(): Array<SchemaItem>

    suspend fun setEnabledSchemata(schemaIds: Array<String>): Boolean

    suspend fun selectedSchemata(): Array<SchemaItem>

    suspend fun selectedSchemaId(): String

    suspend fun selectSchema(schemaId: String): Boolean

    suspend fun currentSchema(): RimeSchema

    suspend fun commitComposition(): Boolean

    suspend fun clearComposition()

    suspend fun getRawInput(): String

    suspend fun setRuntimeOption(
        option: String,
        value: Boolean,
    )

    suspend fun getRuntimeOption(option: String): Boolean

    /**
     * Sets [option] to what [transform] derives from its current value, as a single
     * engine operation. Returns the value the option had beforehand, or null when
     * rime had no session at all: while it has none every read answers "off" and
     * every write is silently dropped, so a read and a write issued separately can
     * turn that fake "off" into a real "on".
     *
     * The write is never skipped: rime's option notification is the only thing that
     * repaints the keys and re-syncs [statusCached], so a redundant-looking write is
     * what corrects a cache left behind by a dead session.
     */
    suspend fun updateRuntimeOption(
        option: String,
        transform: (Boolean) -> Boolean,
    ): Boolean?

    suspend fun setNullInputType(value: Boolean)

    /**
     * 当前真正生效的内联预编辑模式：输入类型为空时固定 [InlinePreeditMode.DISABLE]，
     * 其余情况取用户偏好。
     *
     * 搜索态据此决定逐字编码走哪条消息：COMPOSING_TEXT 模式由
     * [RimeMessage.InlinePreeditMessage] 承载，其余模式在
     * [RimeMessage.CompositionMessage] 的 `preedit` 里。
     */
    val effectiveInlinePreeditMode: InlinePreeditMode

    suspend fun getCandidates(
        startIndex: Int,
        limit: Int,
    ): Array<CandidateProto>

    /**
     * Reads the candidates [sequence] would produce, without publishing the engine
     * response: the transient composition never reaches the preedit nor the
     * candidate window. Any commit the sequence yields is discarded, otherwise it
     * would sit in the session buffer and land in the editor on the next key.
     *
     * An empty result means the current schema does not know this sequence.
     */
    suspend fun peekCandidatesBySequence(
        sequence: String,
        limit: Int,
    ): Array<CandidateProto>

    /**
     * Types [sequence] for the caller, getting the two ascii switches out of the way
     * only for as long as the feed takes: in ascii mode the first key is rejected
     * before it reaches the input buffer, so a symbol preset would silently not be
     * inserted at all.
     *
     * The switches come back to the engine that was flipped — a schema switch or a
     * deployment rebuild discards them with the old engine. `ascii_mode` stays off
     * when the sequence left a composition pending, because ascii mode would append
     * the following keys to that code as raw input; that debt is then the liquid
     * keyboard's to settle, see [beginLiquidAsciiLease].
     */
    suspend fun insertSymbolSequence(sequence: String)

    /**
     * Borrows the ascii mode for the liquid keyboard's visit: true when the engine is in
     * ascii mode and the panel owes it back, false when there is nothing to give
     * (already 中文, or no session -- reads without one answer "off", which is not a mode
     * anyone chose).
     */
    suspend fun beginLiquidAsciiLease(): Boolean

    /**
     * Ends the borrow once nothing is composing: while a code is pending ascii mode would
     * append the following keys to it as raw input. True when the lease is over, including
     * the void case -- the marker died with a rebuilt engine, and replaying the old mode
     * onto the new one is exactly the intermittent english the lease is meant to avoid.
     */
    suspend fun endLiquidAsciiLease(): Boolean

    suspend fun setCandidatePagingMode(enabled: Boolean)

    /**
     * 候选栏是否按高亮位置做整页窗口化。只有自由滚动模式需要；
     * 关闭时批量候选始终从第 0 条开始，保持原有填充模式的行为。
     */
    suspend fun setCandidateWindowingMode(enabled: Boolean)

    /**
     * 打字时的取数基准（应用「每行最大候选词数」，0 表示不启用按需取数）。
     * 打字只按一屏加缓冲取候选，方向键和翻页仍按导航窗口取整窗。
     */
    suspend fun setCandidatePrefetchSpan(span: Int)
}
