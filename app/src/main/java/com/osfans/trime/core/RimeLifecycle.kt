/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

// Adapted from https://github.com/fcitx5-android/fcitx5-android/blob/364afb44dcf0d9e3db3d43a21a32601b2190cbdf/app/src/main/java/org/fcitx/fcitx5/android/core/FcitxLifecycle.kt
package com.osfans.trime.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume

class RimeLifecycleRegistry : RimeLifecycle {

    private val observers = ConcurrentLinkedQueue<RimeLifecycleObserver>()

    override fun addObserver(observer: RimeLifecycleObserver) {
        observers.add(observer)
    }

    override fun removeObserver(observer: RimeLifecycleObserver) {
        observers.remove(observer)
    }

    override val currentState: RimeLifecycle.State
        get() = internalState

    @Volatile
    private var internalState = RimeLifecycle.State.STOPPED

    private val stateLock = Any()

    // 必须注册，否则 RimeLifecycleScope.onChanged 永远不会执行，
    // STOPPING 时子协程不会被取消。
    override val lifecycleScope: CoroutineScope = RimeLifecycleScope(this).also { addObserver(it) }

    fun emitState(state: RimeLifecycle.State) = synchronized(stateLock) {
        when (state) {
            RimeLifecycle.State.STARTING -> {
                checkAtState(RimeLifecycle.State.STOPPED)
                internalState = RimeLifecycle.State.STARTING
            }

            RimeLifecycle.State.READY -> {
                checkAtState(RimeLifecycle.State.STARTING)
                internalState = RimeLifecycle.State.READY
            }

            RimeLifecycle.State.STOPPING -> {
                checkAtState(RimeLifecycle.State.READY)
                internalState = RimeLifecycle.State.STOPPING
            }

            RimeLifecycle.State.STOPPED -> {
                checkAtState(RimeLifecycle.State.STOPPING)
                internalState = RimeLifecycle.State.STOPPED
            }
        }
        observers.forEach { it.onChanged(state) }
    }

    private fun checkAtState(state: RimeLifecycle.State) = takeIf { (internalState == state) }
        ?: throw IllegalStateException("Currently not at $state! Actual state is $internalState")
}

interface RimeLifecycle {
    val currentState: State
    val lifecycleScope: CoroutineScope

    fun addObserver(observer: RimeLifecycleObserver)
    fun removeObserver(observer: RimeLifecycleObserver)

    enum class State {
        STARTING,
        READY,
        STOPPING,
        STOPPED,
    }
}

interface RimeLifecycleOwner {
    val lifecycle: RimeLifecycle
}

val RimeLifecycleOwner.lifecycleScope get() = lifecycle.lifecycleScope

fun interface RimeLifecycleObserver {
    fun onChanged(value: RimeLifecycle.State)
}

class RimeLifecycleScope(
    val lifecycle: RimeLifecycle,
    override val coroutineContext: CoroutineContext = SupervisorJob(),
) : CoroutineScope,
    RimeLifecycleObserver {
    override fun onChanged(value: RimeLifecycle.State) {
        if (lifecycle.currentState >= RimeLifecycle.State.STOPPING) {
            coroutineContext.cancelChildren()
        }
    }
}

suspend fun <T> RimeLifecycle.whenAtState(
    state: RimeLifecycle.State,
    block: suspend CoroutineScope.() -> T,
): T = if (state == currentState) {
    block(lifecycleScope)
} else {
    StateDelegate(this, state).run(block)
}

suspend inline fun <T> RimeLifecycle.whenReady(
    noinline block: suspend CoroutineScope.() -> T,
) = whenAtState(RimeLifecycle.State.READY, block)

private class StateDelegate(
    val lifecycle: RimeLifecycle,
    val state: RimeLifecycle.State,
) {
    private val observer = RimeLifecycleObserver {
        if (lifecycle.currentState == state) {
            continuation?.resume(Unit)
        }
    }

    init {
        lifecycle.addObserver(observer)
    }

    @Volatile
    private var continuation: Continuation<Unit>? = null

    suspend fun <T> run(block: suspend CoroutineScope.() -> T): T {
        try {
            suspendCancellableCoroutine { continuation = it }
        } finally {
            // 等待期间被取消也必须摘掉 observer，否则它会永久留在 registry 中，
            // 并持有被取消的 continuation 及其捕获的 Service/View。
            lifecycle.removeObserver(observer)
            continuation = null
        }
        return block(lifecycle.lifecycleScope)
    }
}
