// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.daemon

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.osfans.trime.R
import com.osfans.trime.TrimeApplication
import com.osfans.trime.core.CompositionProto
import com.osfans.trime.core.Rime
import com.osfans.trime.core.RimeApi
import com.osfans.trime.core.RimeLifecycle
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.core.RimeSchema
import com.osfans.trime.core.StatusProto
import com.osfans.trime.core.lifecycleScope
import com.osfans.trime.core.whenReady
import com.osfans.trime.ime.core.InlinePreeditMode
import com.osfans.trime.ui.main.LogActivity
import com.osfans.trime.util.appContext
import com.osfans.trime.util.createNotificationChannel
import com.osfans.trime.util.readText
import com.osfans.trime.util.subprocess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import splitties.systemservices.notificationManager
import timber.log.Timber
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.time.Duration.Companion.minutes

/**
 * Manage the singleton instance of [Rime]
 *
 * To use rime, client should call [createSession] to obtain a [RimeSession],
 * and call [destroySession] on client destroyed. Client should not leak the instance of [RimeApi],
 * and must use [RimeSession] to access rime functionalities.
 *
 * The instance of [Rime] always exists,but whether the dispatcher runs and callback works depend on clients, i.e.
 * if no clients are connected, [Rime.finalize] will be called.
 *
 * Functions are thread-safe in this class.
 *
 * Adapted from [fcitx5-android/FcitxDaemon.kt](https://github.com/fcitx5-android/fcitx5-android/blob/364afb44dcf0d9e3db3d43a21a32601b2190cbdf/app/src/main/java/org/fcitx/fcitx5/android/daemon/FcitxDaemon.kt)
 */
object RimeDaemon {
    private val DEPLOY_WAKE_LOCK_TIMEOUT = 20.minutes

    private val realRime by lazy { Rime() }

    private val sessions = mutableMapOf<String, RimeSession>()

    private val lock = ReentrantLock()

    /**
     * Lock-free snapshots of [sessions], republished whenever the map changes.
     *
     * Callers that only need "some session" or "is this session still
     * established" read these instead of touching the mutable map: the keyboard
     * asks on every draw, and iterating a HashMap while another thread runs put
     * or remove is not safe.
     */
    @Volatile
    private var cachedSession: RimeSession? = null

    @Volatile
    private var establishedNames: Set<String> = emptySet()

    /** Republishes the snapshots above. Call while holding [lock]. */
    private fun publishSessionsLocked() {
        cachedSession = sessions.firstNotNullOfOrNull { it.value }
        establishedNames = sessions.keys.toSet()
    }

    private val deployWakeLock: PowerManager.WakeLock by lazy {
        (appContext.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Trime:RimeDeploy")
            .apply { setReferenceCounted(false) }
    }

    private fun acquireDeployWakeLock() {
        if (deployWakeLock.isHeld) deployWakeLock.release()
        deployWakeLock.acquire(DEPLOY_WAKE_LOCK_TIMEOUT.inWholeMilliseconds)
    }

    private fun releaseDeployWakeLock() {
        if (deployWakeLock.isHeld) deployWakeLock.release()
    }

    private fun establish(name: String) = object : RimeSession {
        private inline fun <T> ensureEstablished(block: () -> T) = if (name in establishedNames) {
            block()
        } else {
            throw IllegalStateException("Session $name is not established")
        }

        // Cached state: plain field reads, so they neither block nor reach the
        // native layer. Deliberately not gated by ensureEstablished() -- reading
        // a stale snapshot is harmless and keeps UI hot paths lock-free.
        override val status: StatusProto
            get() = realRime.statusCached
        override val paging: Boolean
            get() = realRime.paging
        override val hasMenu: Boolean
            get() = realRime.hasMenu
        override val composition: CompositionProto
            get() = realRime.compositionCached
        override val effectiveInlinePreeditMode: InlinePreeditMode
            get() = realRime.effectiveInlinePreeditMode
        override val schema: RimeSchema
            get() = realRime.schemaCached

        override fun overridePendingAsciiMode(mode: Boolean) = realRime.overridePendingAsciiMode(mode)

        override fun <T> run(block: suspend RimeApi.() -> T): T = ensureEstablished {
            runBlocking { block(realRime) }
        }

        override suspend fun <T> runOnReady(block: suspend RimeApi.() -> T): T = ensureEstablished {
            realRime.lifecycle.whenReady { block(realRime) }
        }

        override fun runIfReady(block: suspend RimeApi.() -> Unit) {
            ensureEstablished {
                if (realRime.isReady) {
                    realRime.lifecycleScope.launch {
                        block(realRime)
                    }
                }
            }
        }

        override val lifecycleScope: CoroutineScope
            get() = realRime.lifecycle.lifecycleScope
    }

    fun createSession(name: String): RimeSession = lock.withLock {
        if (name in sessions) {
            return@withLock sessions.getValue(name)
        }
        if (realRime.lifecycle.currentState == RimeLifecycle.State.STOPPED) {
            realRime.startup()
        }
        val session = establish(name)
        sessions[name] = session
        publishSessionsLocked()
        return@withLock session
    }

    fun destroySession(name: String): Unit = lock.withLock {
        if (name !in sessions) {
            return
        }
        sessions -= name
        publishSessionsLocked()
        if (sessions.isEmpty()) {
            realRime.finalize()
            releaseDeployWakeLock()
        }
    }

    /**
     * Reuse a session for remote service.
     *
     * Reads a lock-free snapshot rather than the session map: this is called
     * from the keyboard draw path.
     */
    fun getFirstSessionOrNull(): RimeSession? = cachedSession

    private const val CHANNEL_ID = "rime-daemon"
    private const val MESSAGE_ID = 2331
    private var restartId = 0

    init {
        createNotificationChannel(
            CHANNEL_ID,
            appContext.getString(R.string.rime_daemon),
        )
        TrimeApplication.getInstance().coroutineScope.launch {
            realRime.messageFlow.collect { message ->
                // 单条通知处理失败不能让收集协程永久退出，否则后续部署状态再也收不到。
                try {
                    handleRimeMessage(message)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Failed to handle rime message")
                }
            }
        }
    }

    private inline fun sendNotification(
        id: Int,
        buildAction: NotificationCompat.Builder.() -> Unit,
    ) {
        val builder =
            NotificationCompat
                .Builder(appContext, CHANNEL_ID)
                .setContentTitle(appContext.getString(R.string.rime_daemon))
        builder.buildAction()
        builder.build().let { notificationManager.notify(id, it) }
    }

    /**
     * Restart Rime instance to deploy while keep the session
     */
    fun restartRime(fullCheck: Boolean = false) = lock.withLock {
        val id = restartId++
        if (!fullCheck) {
            sendNotification(id) {
                setSmallIcon(R.drawable.ic_baseline_sync_24)
                setContentTitle(appContext.getString(R.string.rime_daemon))
                setContentText(appContext.getString(R.string.restarting_rime))
                setOngoing(true)
                setProgress(100, 0, true)
                setPriority(NotificationCompat.PRIORITY_HIGH)
            }
        }
        if (realRime.isReady) {
            runBlocking { realRime.captureAsciiModeForRebuild() }
        }
        realRime.finalize()
        realRime.startup()
        // 刻意在调用线程（主线程）同步阻塞到 READY：改为异步/IO 会在重建窗口内访问引擎而崩溃。
        // 末尾 1s 不是功能需要，只是让"正在重启"通知可见；去掉会显得像没反应。
        runBlocking {
            realRime.lifecycle.whenReady {}
            delay(1000) // 仅用于通知可见
            notificationManager.cancel(id)
        }
    }

    private suspend fun handleRimeMessage(it: RimeMessage<*>) {
        if (it is RimeMessage.DeployMessage) {
            val buildNotification: NotificationCompat.Builder.() -> Unit
            when (it.data) {
                RimeMessage.DeployMessage.State.Start -> {
                    acquireDeployWakeLock()
                    buildNotification = {
                        setSmallIcon(R.drawable.ic_baseline_refresh_reversed_24)
                        setContentText(appContext.getString(R.string.deploy_progress))
                        setProgress(0, 0, true)
                        setOngoing(true)
                        setAutoCancel(false)
                        setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    }
                    withContext(Dispatchers.IO) { subprocess("logcat", "--clear") }
                }

                RimeMessage.DeployMessage.State.Success -> {
                    releaseDeployWakeLock()
                    buildNotification = {
                        setSmallIcon(R.drawable.ic_baseline_refresh_reversed_24)
                        setColor(Color.GREEN)
                        setContentText(appContext.getString(R.string.deploy_finish))
                        setOngoing(false)
                        setTimeoutAfter(3000L)
                        setAutoCancel(true)
                        setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    }
                }

                RimeMessage.DeployMessage.State.Failure -> {
                    releaseDeployWakeLock()
                    // logcat -d 会阻塞到进程退出；消息收集跑在主线程，必须挪到 IO。
                    val log = withContext(Dispatchers.IO) {
                        subprocess("logcat", "-v", "brief", "-s", "rime.trime:W", "-d").readText()
                    }
                    val intent =
                        Intent(appContext, LogActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                            putExtra(LogActivity.FROM_DEPLOY, true)
                            putExtra(LogActivity.DEPLOY_FAILURE_TRACE, log)
                        }
                    buildNotification = {
                        setSmallIcon(R.drawable.ic_baseline_warning_24)
                        setColor(Color.YELLOW)
                        setContentText(appContext.getString(R.string.view_deploy_failure_log))
                        setContentIntent(
                            PendingIntent.getActivity(
                                appContext,
                                0,
                                intent,
                                PendingIntent.FLAG_UPDATE_CURRENT or
                                    PendingIntent.FLAG_IMMUTABLE,
                            ),
                        )
                        setOngoing(false)
                        setAutoCancel(true)
                        setPriority(NotificationCompat.PRIORITY_HIGH)
                    }
                }
            }
            sendNotification(MESSAGE_ID, buildNotification)
        }
    }
}
