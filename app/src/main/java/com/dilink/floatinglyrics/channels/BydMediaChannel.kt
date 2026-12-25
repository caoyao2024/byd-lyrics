package com.dilink.floatinglyrics.channels

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock

/**
 * Channel 1 (Primary on compatible BYD firmware): BYD DiLink MediaController relay.
 *
 * Uses our genuine application package name with zero spoofing. On DiLink 150 / firmware builds
 * where BYD restricts third-party callers via signature/whitelist, onNullBinding() or
 * SecurityException is caught gracefully and MediaRepository seamlessly falls through to
 * MediaSession / MediaBrowser / MediaBroadcast channels.
 */
class BydMediaChannel(
    context: Context,
    private val callback: Callback
) {
    interface Callback {
        fun onMetadata(title: String?, artist: String?, durationMs: Long, embeddedLyrics: String?)
        fun onPlaybackState(state: Int, positionMs: Long, updatedAtMs: Long, speed: Float, embeddedLyrics: String?)
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var started = false

    @Volatile
    private var bound = false

    @Volatile
    private var listened = false

    @Volatile
    private var blockedByNullBinding = false

    @Volatile
    var status: String = "未启动"
        private set

    @Volatile
    private var lastBindTryMs = 0L

    @Volatile
    private var lastRefreshMs = 0L

    @Volatile
    private var refreshCount = 0

    private var conn: ServiceConnection? = null
    private var remote: IBinder? = null

    private val listenerBinder: IBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(LISTENER_IFACE)
                return true
            }
            return try {
                val aligned = try {
                    data.enforceInterface(LISTENER_IFACE)
                    true
                } catch (_: SecurityException) {
                    alignArgs(data) >= 0
                }
                if (!aligned) {
                    reply?.writeNoException()
                    return true
                }
                when (code) {
                    3 -> handlePlaybackState(data)
                    4 -> handleMetadata(data)
                }
                reply?.writeNoException()
                true
            } catch (_: Throwable) {
                runCatching { reply?.writeNoException() }
                true
            }
        }
    }

    fun isConnected(): Boolean = bound && listened

    @Synchronized
    fun start() {
        if (started) return
        started = true
        blockedByNullBinding = false
        refreshCount = 0
        bindOnce()
    }

    @Synchronized
    fun stop() {
        started = false
        unbindQuietly()
        status = "已停止"
    }

    @Synchronized
    fun rescan() {
        started = true
        blockedByNullBinding = false
        refreshCount = 0
        lastBindTryMs = 0L
        unbindQuietly()
        bindOnce()
    }

    @Synchronized
    fun retryIfNeeded() {
        if (!started || blockedByNullBinding) return
        val now = SystemClock.uptimeMillis()
        if (now - lastBindTryMs < BIND_RETRY_MS) return

        if (!bound) {
            unbindQuietly()
            bindOnce()
        } else if (!listened) {
            val target = remote ?: return
            lastBindTryMs = now
            Thread({ registerListener(target) }, "byd-mc-reg").start()
        }
    }

    /**
     * Triggers a bounded rebind to encourage BYD MediaController to re-push current track lyrics.
     */
    @Synchronized
    fun requestHardRefresh() {
        if (!started || !bound || blockedByNullBinding) return
        val now = SystemClock.uptimeMillis()
        if (now - lastRefreshMs < 4_000L || refreshCount >= 2) return
        lastRefreshMs = now
        refreshCount++
        unbindQuietly()
        mainHandler.postDelayed({
            synchronized(this@BydMediaChannel) {
                if (started && !blockedByNullBinding) {
                    bindOnce()
                }
            }
        }, 400L)
    }

    fun resetTrackRefresh() {
        refreshCount = 0
    }

    private fun bindOnce() {
        lastBindTryMs = SystemClock.uptimeMillis()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (service == null) return
                remote = service
                bound = true
                listened = false
                status = "已连接服务，注册监听中…"
                Thread({ registerListener(service) }, "byd-mc-reg").start()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                remote = null
                bound = false
                listened = false
                status = "连接断开，等待重连"
            }

            override fun onBindingDied(name: ComponentName?) {
                remote = null
                bound = false
                listened = false
                status = "连接失效，等待重连"
            }

            override fun onNullBinding(name: ComponentName?) {
                remote = null
                bound = false
                listened = false
                blockedByNullBinding = true
                status = "固件限制（需比亚迪签名，已自动切换通用通道）"
            }
        }
        conn = connection
        try {
            val intent = Intent(ACTION).setPackage(PKG)
            val ok = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            if (!ok) {
                conn = null
                bound = false
                status = "未检测到比亚迪媒体中继服务（已切换通用通道）"
            }
        } catch (_: SecurityException) {
            conn = null
            bound = false
            blockedByNullBinding = true
            status = "固件限制（需比亚迪签名，已自动切换通用通道）"
        } catch (t: Throwable) {
            conn = null
            bound = false
            status = "绑定异常：${t.javaClass.simpleName}"
        }
    }

    private fun unbindQuietly() {
        val current = conn
        if (current != null) {
            runCatching { appContext.unbindService(current) }
        }
        conn = null
        remote = null
        bound = false
        listened = false
    }

    private fun registerListener(service: IBinder) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(IFACE)
            data.writeString(appContext.packageName)
            data.writeStrongBinder(listenerBinder)
            service.transact(1, data, reply, 0)
            reply.readException()
            listened = true
            status = "已连接（比亚迪媒体中继活跃）"
        } catch (t: Throwable) {
            status = "注册监听失败：${t.javaClass.simpleName}"
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun handlePlaybackState(parcel: Parcel) {
        val ps = if (parcel.readInt() != 0) PlaybackState.CREATOR.createFromParcel(parcel) else return
        val extras = ps.extras
        val lyrics = readCharSeq(extras, K_LYRICS) ?: readCharSeq(extras, K_LYRICS_STD)
        callback.onPlaybackState(
            state = ps.state,
            positionMs = ps.position,
            updatedAtMs = ps.lastPositionUpdateTime,
            speed = ps.playbackSpeed,
            embeddedLyrics = lyrics
        )
    }

    private fun handleMetadata(parcel: Parcel) {
        val b = if (parcel.readInt() != 0) {
            parcel.readBundle(BydMediaChannel::class.java.classLoader)
        } else {
            null
        } ?: return
        val title = readCharSeq(b, K_TITLE) ?: readCharSeq(b, K_TITLE_FALLBACK)
        val artist = readCharSeq(b, K_ARTIST)
        val duration = b.getLong(K_DURATION, 0L)
        val lyrics = readCharSeq(b, K_LYRICS) ?: readCharSeq(b, K_LYRICS_STD)
        callback.onMetadata(title, artist, duration, lyrics)
    }

    private fun alignArgs(parcel: Parcel): Int {
        val offsets = intArrayOf(12, 16, 8, 0, 20, 24, 4)
        for (off in offsets) {
            try {
                parcel.setDataPosition(off)
                if (LISTENER_IFACE == parcel.readString()) {
                    return off
                }
            } catch (_: Throwable) {
            }
        }
        return -1
    }

    private fun readCharSeq(bundle: Bundle?, key: String): String? {
        if (bundle == null) return null
        return runCatching { bundle.getCharSequence(key)?.toString()?.takeIf { it.isNotBlank() } }.getOrNull()
    }

    companion object {
        const val PKG = "com.byd.mediacontroller"
        const val ACTION = "com.byd.mediacontroller.thirdapp.controller"
        const val IFACE = "com.byd.mediacontroller.sdk.IMediaControllerSdkInterface"
        const val LISTENER_IFACE = "com.byd.mediacontroller.sdk.IMediaControllerSdkListener"
        private const val INTERFACE_TRANSACTION = 1598968902

        private const val K_TITLE = "android.media.metadata.DISPLAY_TITLE"
        private const val K_TITLE_FALLBACK = "android.media.metadata.TITLE"
        private const val K_ARTIST = "android.media.metadata.ARTIST"
        private const val K_DURATION = "android.media.metadata.DURATION"
        private const val K_LYRICS = "com.byd.mediacenter.metadata.LYRICS"
        private const val K_LYRICS_STD = "android.media.metadata.LYRICS"

        private const val BIND_RETRY_MS = 15_000L
    }
}
