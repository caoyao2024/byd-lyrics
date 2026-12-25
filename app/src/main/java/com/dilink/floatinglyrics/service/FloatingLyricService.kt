package com.dilink.floatinglyrics.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.dilink.floatinglyrics.R
import com.dilink.floatinglyrics.data.LyricsConfig
import com.dilink.floatinglyrics.data.LyricsPrefs
import com.dilink.floatinglyrics.media.LyricDisplayState
import com.dilink.floatinglyrics.media.MediaRepository
import com.dilink.floatinglyrics.ui.LyricTransitionAnimator
import com.dilink.floatinglyrics.ui.MainActivity
import com.dilink.floatinglyrics.ui.view.StrokedLyricTextView
import com.dilink.floatinglyrics.util.PanoramaStateReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Foreground service hosting the BYD DiLink floating lyrics overlay window (v2.4.0).
 *
 * Uses proven v1.5.1 overlay windowing (currentWindowMetrics + FLAG_LAYOUT_IN_SCREEN)
 * with 1-5 line display, customizable header & RGBA colors, 6 lyric transition effects,
 * top-row Didixia avoidance, 4-channel listener, 360-degree panorama avoidance, and keep-alive.
 */
class FloatingLyricService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var rootContainer: LinearLayout? = null
    private var lyricContentBox: LinearLayout? = null
    private var tvSongHeader: StrokedLyricTextView? = null
    private var tvPrimaryLyric: StrokedLyricTextView? = null
    private var secondaryLyricViews: List<StrokedLyricTextView> = emptyList()
    private var quickActionBar: View? = null
    private var didixiaQuickBar: View? = null
    private var tvQuickDidixiaOffset: TextView? = null

    private var wakeReceiverRegistered = false
    private var isDragging = false
    private var isPanoHidden = false
    private var lastRenderedPrimary = ""
    private val lastRenderedUpcoming = Array(4) { "" }
    private var lastOverlayBgAlpha = -1
    private var lastOverlayNightMode = -1
    private var lastPositionKey = ""
    private var lastWindowParamsKey = ""
    private var lastNotifLocked: Boolean? = null
    private var lastNotifFontSp: Int = -1

    private val updateNotifRunnable = Runnable {
        updateNotification()
    }

    private val wakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            MediaRepository.tickWatchdog(this@FloatingLyricService)
            if (overlayView?.parent == null && Settings.canDrawOverlays(this@FloatingLyricService)) {
                createOverlayWindow()
            }
        }
    }

    private val hideQuickBarRunnable = Runnable {
        quickActionBar?.visibility = View.GONE
        didixiaQuickBar?.visibility = View.GONE
    }

    private val syncTickerRunnable = object : Runnable {
        override fun run() {
            runCatching { MediaRepository.refreshDisplayState() }
            val snap = MediaRepository.snapshot.value
            val delayMs = when {
                snap.isPlaying || snap.isDemoMode -> if (LyricsPrefs.config.value.karaokeEnabled) 33L else 50L
                else -> 1000L
            }
            mainHandler.postDelayed(this, delayMs)
        }
    }

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            runCatching {
                val cfg = LyricsPrefs.config.value
                if (!cfg.overlayEnabled) {
                    KeepAliveManager.syncKeepAliveSchedule(this@FloatingLyricService)
                    stopSelf()
                    return
                }
                MediaRepository.tickWatchdog(this@FloatingLyricService)

                if (overlayView?.parent == null && Settings.canDrawOverlays(this@FloatingLyricService)) {
                    createOverlayWindow()
                }

                val snap = MediaRepository.snapshot.value
                val panoOpen = cfg.hideOnPanorama && !snap.isDemoMode && PanoramaStateReader.isOpen()
                if (panoOpen != isPanoHidden) {
                    isPanoHidden = panoOpen
                    renderLyrics(MediaRepository.displayState.value, cfg)
                }
            }
            mainHandler.postDelayed(this, WATCHDOG_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        LyricsPrefs.init(this)
        MediaRepository.init(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        ensureNotificationChannel()
        startForegroundCompat()
        registerWakeReceiver()
        MediaRepository.startChannels(this)
        CarNotificationListenerService.requestRebindIfPermitted(this)
        KeepAliveManager.syncKeepAliveSchedule(this)

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予「悬浮窗权限」后再开启悬浮歌词", Toast.LENGTH_LONG).show()
            LyricsPrefs.update { it.copy(overlayEnabled = false) }
            KeepAliveManager.syncKeepAliveSchedule(this)
            stopSelf()
            return
        }

        createOverlayWindow()
        observeState()
        mainHandler.post(syncTickerRunnable)
        mainHandler.postDelayed(watchdogRunnable, WATCHDOG_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                LyricsPrefs.update { it.copy(overlayEnabled = false) }
                KeepAliveManager.syncKeepAliveSchedule(this)
                MediaRepository.stopChannels()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_LOCK -> {
                val nowLocked = !LyricsPrefs.config.value.locked
                LyricsPrefs.update { it.copy(locked = nowLocked) }
                Toast.makeText(
                    this,
                    if (nowLocked) getString(R.string.locked_toast) else getString(R.string.unlocked_toast),
                    Toast.LENGTH_SHORT
                ).show()
                updateNotification()
            }
            ACTION_SYNC -> {
                MediaRepository.tickWatchdog(this)
                if (overlayView?.parent == null && Settings.canDrawOverlays(this)) {
                    createOverlayWindow()
                }
                applyConfigToOverlay(LyricsPrefs.config.value, reposition = !isDragging)
                renderLyrics(MediaRepository.displayState.value, LyricsPrefs.config.value)
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val cfg = LyricsPrefs.config.value
        if (cfg.overlayEnabled && cfg.keepAliveEnabled && Settings.canDrawOverlays(this)) {
            KeepAliveManager.scheduleImmediateRestart(this, 1500L)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyConfigToOverlay(LyricsPrefs.config.value, reposition = true)
    }

    override fun onDestroy() {
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        unregisterWakeReceiver()
        removeOverlayWindow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerWakeReceiver() {
        if (wakeReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_POWER_CONNECTED)
        }
        runCatching {
            ContextCompat.registerReceiver(this, wakeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            wakeReceiverRegistered = true
        }
    }

    private fun unregisterWakeReceiver() {
        if (!wakeReceiverRegistered) return
        runCatching { unregisterReceiver(wakeReceiver) }
        wakeReceiverRegistered = false
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlayWindow() {
        if (overlayView?.parent != null) return
        removeOverlayWindow()

        val view = LayoutInflater.from(this).inflate(R.layout.view_floating_lyrics, null)
        rootContainer = view.findViewById(R.id.floatingRoot)
        lyricContentBox = view.findViewById(R.id.lyricContentBox)
        tvSongHeader = view.findViewById(R.id.tvSongHeader)
        tvPrimaryLyric = view.findViewById(R.id.tvPrimaryLyric)
        secondaryLyricViews = listOf(
            view.findViewById(R.id.tvSecondaryLyric),
            view.findViewById(R.id.tvSecondaryLyric2),
            view.findViewById(R.id.tvSecondaryLyric3),
            view.findViewById(R.id.tvSecondaryLyric4)
        )
        quickActionBar = view.findViewById(R.id.quickActionBar)
        didixiaQuickBar = view.findViewById(R.id.didixiaQuickBar)
        tvQuickDidixiaOffset = view.findViewById(R.id.tvQuickDidixiaOffset)

        view.findViewById<TextView>(R.id.btnFontMinus).setOnClickListener {
            LyricsPrefs.update { cfg ->
                cfg.copy(fontSizeSp = (cfg.fontSizeSp - 2f).coerceAtLeast(LyricsConfig.MIN_FONT_SP))
            }
            scheduleHideQuickBar()
        }
        view.findViewById<TextView>(R.id.btnFontPlus).setOnClickListener {
            LyricsPrefs.update { cfg ->
                cfg.copy(fontSizeSp = (cfg.fontSizeSp + 2f).coerceAtMost(LyricsConfig.MAX_FONT_SP))
            }
            scheduleHideQuickBar()
        }
        view.findViewById<TextView>(R.id.btnQuickLock).setOnClickListener {
            quickActionBar?.visibility = View.GONE
            didixiaQuickBar?.visibility = View.GONE
            LyricsPrefs.update { it.copy(locked = true) }
            Toast.makeText(this, getString(R.string.locked_toast), Toast.LENGTH_LONG).show()
            updateNotification()
        }
        view.findViewById<TextView>(R.id.btnQuickSettings).setOnClickListener {
            quickActionBar?.visibility = View.GONE
            didixiaQuickBar?.visibility = View.GONE
            val openIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            runCatching { startActivity(openIntent) }
        }
        view.findViewById<TextView>(R.id.btnQuickHide).setOnClickListener {
            LyricsPrefs.update { it.copy(overlayEnabled = false) }
            KeepAliveManager.syncKeepAliveSchedule(this)
            MediaRepository.stopChannels()
            stopSelf()
        }

        // Live Didixia offset & gap width quick nudges directly below the floating window
        fun nudgeDidixiaOffset(deltaDp: Float) {
            LyricsPrefs.update { cfg ->
                val next = (cfg.didixiaOffsetDp + deltaDp)
                    .coerceIn(LyricsConfig.MIN_DIDIXIA_OFFSET_DP, LyricsConfig.MAX_DIDIXIA_OFFSET_DP)
                cfg.copy(didixiaOffsetDp = next)
            }
            scheduleHideQuickBar()
        }
        fun nudgeDidixiaGap(deltaDp: Float) {
            LyricsPrefs.update { cfg ->
                val next = (cfg.didixiaGapWidthDp + deltaDp)
                    .coerceIn(LyricsConfig.MIN_DIDIXIA_GAP_DP, LyricsConfig.MAX_DIDIXIA_GAP_DP)
                cfg.copy(didixiaGapWidthDp = next)
            }
            scheduleHideQuickBar()
        }
        view.findViewById<TextView>(R.id.btnQuickDidixiaLeftBig).setOnClickListener { nudgeDidixiaOffset(-15f) }
        view.findViewById<TextView>(R.id.btnQuickDidixiaLeft).setOnClickListener { nudgeDidixiaOffset(-5f) }
        view.findViewById<TextView>(R.id.tvQuickDidixiaOffset).setOnClickListener {
            LyricsPrefs.update { it.copy(didixiaOffsetDp = 0f) }
            scheduleHideQuickBar()
        }
        view.findViewById<TextView>(R.id.btnQuickDidixiaRight).setOnClickListener { nudgeDidixiaOffset(5f) }
        view.findViewById<TextView>(R.id.btnQuickDidixiaRightBig).setOnClickListener { nudgeDidixiaOffset(15f) }
        view.findViewById<TextView>(R.id.btnQuickDidixiaGapMinus).setOnClickListener { nudgeDidixiaGap(-8f) }
        view.findViewById<TextView>(R.id.btnQuickDidixiaGapPlus).setOnClickListener { nudgeDidixiaGap(8f) }

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val (screenW, _) = getScreenSize()
        val cfg = LyricsPrefs.config.value
        val params = WindowManager.LayoutParams(
            (screenW * cfg.maxWidthPercent / 100f).roundToInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            buildWindowFlags(cfg.locked),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val dragSlopPx = dpToPx(10f)
        var initialTouchX = 0f
        var initialTouchY = 0f
        var initialWinX = 0
        var initialWinY = 0
        var moved = false

        view.setOnTouchListener { v, event ->
            if (LyricsPrefs.config.value.locked) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    initialWinX = params.x
                    initialWinY = params.y
                    moved = false
                    isDragging = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY
                    if (!moved && (abs(dx) > dragSlopPx || abs(dy) > dragSlopPx)) {
                        moved = true
                        quickActionBar?.visibility = View.GONE
                        didixiaQuickBar?.visibility = View.GONE
                    }
                    if (moved) {
                        val (sw, sh) = getScreenSize()
                        val viewW = v.width.coerceAtLeast(params.width)
                        val boxH = (lyricContentBox?.height?.takeIf { it > 0 } ?: v.height)
                            .coerceAtLeast(dpToPx(64f).roundToInt())
                        val maxX = (sw - viewW).coerceAtLeast(0)
                        val minY = (sh * LyricsConfig.MIN_POS_Y).roundToInt()
                        val maxY = (sh - boxH - dpToPx(24f).roundToInt()).coerceAtLeast(0)
                        params.x = (initialWinX + dx.roundToInt()).coerceIn(0, maxX)
                        params.y = (initialWinY + dy.roundToInt()).coerceIn(minY, maxY)
                        runCatching { windowManager.updateViewLayout(v, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    if (moved) {
                        val boxH = lyricContentBox?.height?.takeIf { it > 0 } ?: v.height
                        saveNormalizedPosition(params.x, params.y, v.width.coerceAtLeast(params.width), boxH)
                    } else {
                        toggleQuickBar()
                    }
                    true
                }
                else -> false
            }
        }

        overlayView = view
        layoutParams = params

        runCatching {
            windowManager.addView(view, params)
            applyConfigToOverlay(cfg, reposition = true)
            renderLyrics(MediaRepository.displayState.value, cfg)
        }.onFailure {
            MediaRepository.addLog("添加悬浮窗失败: ${it.message}")
            overlayView = null
            layoutParams = null
        }
    }

    private fun removeOverlayWindow() {
        tvPrimaryLyric?.let { LyricTransitionAnimator.cancel(it) }
        secondaryLyricViews.forEach { LyricTransitionAnimator.cancel(it) }
        val view = overlayView
        if (view != null) {
            runCatching { windowManager.removeView(view) }
        }
        overlayView = null
        layoutParams = null
        rootContainer = null
        lyricContentBox = null
        tvSongHeader = null
        tvPrimaryLyric = null
        secondaryLyricViews = emptyList()
        quickActionBar = null
        didixiaQuickBar = null
        tvQuickDidixiaOffset = null
        lastRenderedPrimary = ""
        lastRenderedUpcoming.fill("")
        lastOverlayBgAlpha = -1
        lastOverlayNightMode = -1
        lastPositionKey = ""
        lastWindowParamsKey = ""
    }

    private fun observeState() {
        serviceScope.launch {
            LyricsPrefs.config.collectLatest { cfg ->
                applyConfigToOverlay(cfg, reposition = !isDragging)
                renderLyrics(MediaRepository.displayState.value, cfg)
                scheduleNotificationUpdateIfNeeded(cfg)
            }
        }
        serviceScope.launch {
            MediaRepository.displayState.collectLatest { state ->
                renderLyrics(state, LyricsPrefs.config.value)
            }
        }
    }

    private fun scheduleNotificationUpdateIfNeeded(cfg: LyricsConfig) {
        val fontInt = cfg.fontSizeSp.roundToInt()
        if (lastNotifLocked == cfg.locked && lastNotifFontSp == fontInt) return
        lastNotifLocked = cfg.locked
        lastNotifFontSp = fontInt
        mainHandler.removeCallbacks(updateNotifRunnable)
        mainHandler.postDelayed(updateNotifRunnable, 350L)
    }

    private fun computeFixedLyricBoxHeightPx(cfg: LyricsConfig): Int {
        if (cfg.overlayHeightDp > 0) {
            return dpToPx(cfg.overlayHeightDp.toFloat()).roundToInt()
                .coerceAtLeast(dpToPx(LyricsConfig.MIN_OVERLAY_HEIGHT_DP.toFloat()).roundToInt())
        }
        val padVPx = dpToPx(if (cfg.bgAlphaPercent <= 0) 2f else 6f).roundToInt()
        val lineSpacingPx = dpToPx(cfg.lineSpacingDp)
        val primaryTopMarginPx = dpToPx((cfg.lineSpacingDp * 0.5f).coerceAtLeast(2f)).roundToInt()
        val secondaryTopMarginPx = lineSpacingPx.roundToInt()

        var totalPx = padVPx * 2
        if (cfg.showSongInfo) {
            val headerLinePx = spToPx(cfg.headerFontSizeSp) * 1.32f
            totalPx += (headerLinePx + dpToPx(4f)).roundToInt()
        }

        // Reserve deterministic 2-line height for primary lyric so 1-line <-> 2-line switches never jump
        val primaryLinePx = spToPx(cfg.fontSizeSp) * 1.28f
        val primaryBlockPx = (primaryLinePx * 2f + lineSpacingPx + dpToPx(6f)).roundToInt()
        totalPx += primaryTopMarginPx + primaryBlockPx

        val baseSecSp = cfg.secondaryFontSizeSp.coerceIn(
            LyricsConfig.MIN_SECONDARY_FONT_SP,
            LyricsConfig.MAX_SECONDARY_FONT_SP
        )
        val sizeSteps = floatArrayOf(1.00f, 0.94f, 0.88f, 0.84f)
        val upcomingCount = (cfg.lyricLineCount - 1).coerceIn(0, secondaryLyricViews.size)
        for (idx in 0 until upcomingCount) {
            val rowSp = (baseSecSp * sizeSteps[idx]).coerceIn(10f, 44f)
            val rowPx = (spToPx(rowSp) * 1.32f + dpToPx(4f)).roundToInt()
            totalPx += secondaryTopMarginPx + rowPx
        }
        return totalPx.coerceAtLeast(dpToPx(56f).roundToInt())
    }

    private fun applyConfigToOverlay(cfg: LyricsConfig, reposition: Boolean) {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val (screenW, screenH) = getScreenSize()

        val targetWidth = (screenW * cfg.maxWidthPercent / 100f)
            .roundToInt()
            .coerceAtLeast(dpToPx(260f).roundToInt())
        params.width = targetWidth
        params.flags = buildWindowFlags(cfg.locked)

        if (cfg.locked) {
            quickActionBar?.visibility = View.GONE
            didixiaQuickBar?.visibility = View.GONE
        } else if (quickActionBar?.visibility == View.VISIBLE) {
            didixiaQuickBar?.visibility = if (cfg.didixiaAvoidEnabled) View.VISIBLE else View.GONE
        }

        val offInt = cfg.didixiaOffsetDp.roundToInt()
        tvQuickDidixiaOffset?.text = if (offInt == 0) {
            "迪迪虾 0dp"
        } else {
            String.format(java.util.Locale.US, "迪迪虾 %+ddp", offInt)
        }

        val padHPx = dpToPx(14f).roundToInt()
        val padVPx = dpToPx(if (cfg.bgAlphaPercent <= 0) 2f else 6f).roundToInt()
        val fixedBoxH = computeFixedLyricBoxHeightPx(cfg)
        lyricContentBox?.let { box ->
            if (box.paddingLeft != padHPx || box.paddingTop != padVPx) {
                box.setPadding(padHPx, padVPx, padHPx, padVPx)
            }
            val lp = box.layoutParams
            if (lp != null && lp.height != fixedBoxH) {
                lp.height = fixedBoxH
                box.layoutParams = lp
            }
        }

        val gravity = when (cfg.textGravity) {
            LyricsConfig.GRAVITY_LEFT -> Gravity.START
            LyricsConfig.GRAVITY_RIGHT -> Gravity.END
            else -> Gravity.CENTER_HORIZONTAL
        }

        val strokePx = dpToPx(cfg.strokeWidthDp)
        val lineSpacingPx = dpToPx(cfg.lineSpacingDp)
        val primaryTopMarginPx = dpToPx((cfg.lineSpacingDp * 0.5f).coerceAtLeast(2f)).roundToInt()
        val secondaryTopMarginPx = lineSpacingPx.roundToInt()
        val headerVisible = cfg.showSongInfo && MediaRepository.displayState.value.songHeader.isNotBlank()

        tvSongHeader?.apply {
            this.gravity = gravity
            letterSpacing = cfg.letterSpacingEm * 0.5f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, cfg.headerFontSizeSp)
            setTextColor(cfg.headerTextColor)
            typeface = if (cfg.headerBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            strokeEnabled = cfg.strokeEnabled
            strokeColor = cfg.strokeColor
            strokeWidthPx = strokePx * 0.65f
        }

        val primaryMinH = if (cfg.overlayHeightDp == 0) {
            (spToPx(cfg.fontSizeSp) * 1.28f * 2f + lineSpacingPx + dpToPx(6f)).roundToInt()
        } else {
            0
        }
        tvPrimaryLyric?.apply {
            this.gravity = gravity or Gravity.CENTER_VERTICAL
            preserveMinHeight = false
            if (minHeight != primaryMinH) {
                minHeight = primaryMinH
            }
            letterSpacing = cfg.letterSpacingEm
            extraLineSpacingPx = lineSpacingPx
            (this.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                if (lp.topMargin != primaryTopMarginPx) {
                    lp.topMargin = primaryTopMarginPx
                    this.layoutParams = lp
                }
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, cfg.fontSizeSp)
            setTextColor(cfg.textColor)
            karaokeEnabled = cfg.karaokeEnabled
            karaokeHighlightColor = cfg.karaokeHighlightColor
            strokeEnabled = cfg.strokeEnabled
            strokeColor = cfg.strokeColor
            strokeWidthPx = strokePx
        }

        applyDidixiaToFirstVisibleRow(headerVisible, cfg)

        val baseSecSp = cfg.secondaryFontSizeSp.coerceIn(
            LyricsConfig.MIN_SECONDARY_FONT_SP,
            LyricsConfig.MAX_SECONDARY_FONT_SP
        )
        val baseSecAlpha = Color.alpha(cfg.secondaryTextColor)
        val baseSecR = Color.red(cfg.secondaryTextColor)
        val baseSecG = Color.green(cfg.secondaryTextColor)
        val baseSecB = Color.blue(cfg.secondaryTextColor)
        val alphaSteps = floatArrayOf(1.00f, 0.85f, 0.70f, 0.55f)
        val sizeSteps = floatArrayOf(1.00f, 0.94f, 0.88f, 0.84f)

        secondaryLyricViews.forEachIndexed { idx, tv ->
            tv.gravity = gravity
            tv.letterSpacing = cfg.letterSpacingEm
            (tv.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                if (lp.topMargin != secondaryTopMarginPx) {
                    lp.topMargin = secondaryTopMarginPx
                    tv.layoutParams = lp
                }
            }
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, (baseSecSp * sizeSteps[idx]).coerceIn(10f, 44f))
            val steppedAlpha = (baseSecAlpha * alphaSteps[idx]).roundToInt().coerceIn(0, 255)
            tv.setTextColor(Color.argb(steppedAlpha, baseSecR, baseSecG, baseSecB))
            tv.strokeEnabled = cfg.strokeEnabled
            tv.strokeColor = cfg.strokeColor
            tv.strokeWidthPx = strokePx * 0.80f
        }

        val nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (lastOverlayBgAlpha != cfg.bgAlphaPercent || lastOverlayNightMode != nightMask) {
            lastOverlayBgAlpha = cfg.bgAlphaPercent
            lastOverlayNightMode = nightMask
            lyricContentBox?.background = if (cfg.bgAlphaPercent <= 0) {
                null
            } else {
                val isNight = nightMask == Configuration.UI_MODE_NIGHT_YES
                val baseBg = if (isNight) Color.rgb(10, 16, 28) else Color.rgb(16, 24, 38)
                val alpha = (cfg.bgAlphaPercent * 255 / 100f).roundToInt().coerceIn(0, 230)
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpToPx(22f)
                    setColor(Color.argb(alpha, Color.red(baseBg), Color.green(baseBg), Color.blue(baseBg)))
                    setStroke(
                        dpToPx(1f).roundToInt().coerceAtLeast(1),
                        Color.argb((alpha * 0.35f).roundToInt(), 255, 255, 255)
                    )
                }
            }
        }

        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val normX = if (isLand) cfg.posXLand else cfg.posXPort
        val normY = if (isLand) cfg.posYLand else cfg.posYPort
        val posKey = "$isLand|$normX|$normY|$targetWidth|$screenW|$screenH"
        if (reposition && posKey != lastPositionKey) {
            lastPositionKey = posKey
            val maxX = (screenW - targetWidth).coerceAtLeast(0)
            val minY = (screenH * LyricsConfig.MIN_POS_Y).roundToInt()
            val maxY = (screenH - fixedBoxH - dpToPx(24f).roundToInt()).coerceAtLeast(0)

            params.x = (normX * maxX).roundToInt().coerceIn(0, maxX)
            params.y = if (normY < 0f) {
                (normY * screenH).roundToInt().coerceIn(minY, 0)
            } else {
                (normY * maxY).roundToInt().coerceIn(0, maxY)
            }
        }

        val winKey = "${params.width}|${params.height}|${params.x}|${params.y}|${params.flags}"
        if (winKey != lastWindowParamsKey) {
            lastWindowParamsKey = winKey
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    private fun applyDidixiaToFirstVisibleRow(headerVisible: Boolean, cfg: LyricsConfig) {
        val offsetPx = dpToPx(cfg.didixiaOffsetDp)
        val gapPx = dpToPx(cfg.didixiaGapWidthDp)
        val avoidHeader = cfg.didixiaAvoidEnabled && headerVisible
        val avoidPrimary = cfg.didixiaAvoidEnabled && !headerVisible

        tvSongHeader?.apply {
            didixiaAvoidEnabled = avoidHeader
            didixiaOffsetPx = offsetPx
            didixiaGapWidthPx = gapPx
            showDidixiaGuide = false
        }
        tvPrimaryLyric?.apply {
            didixiaAvoidEnabled = avoidPrimary
            didixiaOffsetPx = offsetPx
            didixiaGapWidthPx = gapPx
            showDidixiaGuide = false
        }
    }

    private fun renderLyrics(state: LyricDisplayState, cfg: LyricsConfig) {
        val view = overlayView ?: return

        val shouldHideForPause = cfg.hideWhenPaused && state.hasActiveTrack && !state.isPlaying
        val shouldHide = shouldHideForPause || isPanoHidden
        view.visibility = if (shouldHide) View.GONE else View.VISIBLE
        if (shouldHide) return

        val showHeader = cfg.showSongInfo && state.songHeader.isNotBlank()
        tvSongHeader?.apply {
            val targetVis = when {
                !cfg.showSongInfo -> View.GONE
                showHeader -> View.VISIBLE
                else -> View.INVISIBLE
            }
            if (visibility != targetVis) visibility = targetVis
            if (showHeader && text.toString() != state.songHeader) {
                text = state.songHeader
            }
        }
        applyDidixiaToFirstVisibleRow(showHeader, cfg)

        tvPrimaryLyric?.apply {
            if (state.primaryLine != lastRenderedPrimary) {
                val hadPrev = lastRenderedPrimary.isNotEmpty()
                lastRenderedPrimary = state.primaryLine
                LyricTransitionAnimator.applyPrimaryTransition(
                    view = this,
                    newText = state.primaryLine,
                    effect = cfg.lyricTransitionEffect,
                    animateNow = hadPrev
                )
            }
            karaokeEnabled = cfg.karaokeEnabled
            karaokeHighlightColor = cfg.karaokeHighlightColor
            karaokeProgress = if (cfg.karaokeEnabled) state.karaokeProgress else -1f
        }

        val maxUpcoming = (cfg.lyricLineCount - 1).coerceIn(0, secondaryLyricViews.size)
        val upcoming = if (state.upcomingLines.isNotEmpty()) {
            state.upcomingLines
        } else if (state.secondaryLine.isNotBlank()) {
            listOf(state.secondaryLine)
        } else {
            emptyList()
        }

        secondaryLyricViews.forEachIndexed { idx, tv ->
            if (idx >= maxUpcoming) {
                LyricTransitionAnimator.cancel(tv)
                if (tv.visibility != View.GONE) tv.visibility = View.GONE
                lastRenderedUpcoming[idx] = ""
            } else {
                val lineText = upcoming.getOrNull(idx).orEmpty()
                if (lineText.isBlank()) {
                    LyricTransitionAnimator.cancel(tv)
                    if (tv.visibility != View.INVISIBLE) tv.visibility = View.INVISIBLE
                    if (tv.text.isNotEmpty()) tv.text = ""
                    lastRenderedUpcoming[idx] = ""
                } else {
                    if (tv.visibility != View.VISIBLE) tv.visibility = View.VISIBLE
                    if (lineText != lastRenderedUpcoming[idx]) {
                        val hadPrev = lastRenderedUpcoming[idx].isNotEmpty()
                        lastRenderedUpcoming[idx] = lineText
                        LyricTransitionAnimator.applyUpcomingTransition(
                            view = tv,
                            newText = lineText,
                            effect = cfg.lyricTransitionEffect,
                            hadPrevious = hadPrev
                        )
                    }
                }
            }
        }
    }

    private fun saveNormalizedPosition(x: Int, y: Int, viewW: Int, viewH: Int) {
        val (screenW, screenH) = getScreenSize()
        val maxX = (screenW - viewW).coerceAtLeast(1)
        val estH = viewH.takeIf { it > 0 } ?: computeFixedLyricBoxHeightPx(LyricsPrefs.config.value)
        val maxY = (screenH - estH - dpToPx(24f).roundToInt()).coerceAtLeast(1)

        val normX = (x.toFloat() / maxX.toFloat()).coerceIn(0f, 1f)
        val normY = if (y < 0) {
            (y.toFloat() / screenH.toFloat()).coerceIn(LyricsConfig.MIN_POS_Y, 0f)
        } else {
            (y.toFloat() / maxY.toFloat()).coerceIn(0f, 1f)
        }
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        lastPositionKey = "$isLand|$normX|$normY|$viewW|$screenW|$screenH"
        LyricsPrefs.update { cfg ->
            if (isLand) cfg.copy(posXLand = normX, posYLand = normY)
            else cfg.copy(posXPort = normX, posYPort = normY)
        }
    }

    private fun toggleQuickBar() {
        val bar = quickActionBar ?: return
        if (bar.visibility == View.VISIBLE) {
            bar.visibility = View.GONE
            didixiaQuickBar?.visibility = View.GONE
            mainHandler.removeCallbacks(hideQuickBarRunnable)
        } else {
            bar.visibility = View.VISIBLE
            didixiaQuickBar?.visibility = if (LyricsPrefs.config.value.didixiaAvoidEnabled) View.VISIBLE else View.GONE
            scheduleHideQuickBar()
        }
    }

    private fun scheduleHideQuickBar() {
        mainHandler.removeCallbacks(hideQuickBarRunnable)
        val timeoutMs = if (LyricsPrefs.config.value.didixiaAvoidEnabled) 6000L else 3500L
        mainHandler.postDelayed(hideQuickBarRunnable, timeoutMs)
    }

    private fun buildWindowFlags(locked: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (locked) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return flags
    }

    private fun getScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun dpToPx(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)

    private fun spToPx(sp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val cfg = LyricsPrefs.config.value
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleLockIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingLyricService::class.java).apply { action = ACTION_TOGGLE_LOCK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, FloatingLyricService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusText = if (cfg.locked) {
            "悬浮歌词已锁定（穿透）· 四通道守护中 · ${cfg.fontSizeSp.roundToInt()}sp"
        } else {
            "悬浮歌词运行中（可拖）· 四通道守护中 · ${cfg.fontSizeSp.roundToInt()}sp"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, if (cfg.locked) "解锁位置" else "锁定防误触", toggleLockIntent)
            .addAction(0, "关闭悬浮窗", stopIntent)
            .build()
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { mgr.notify(NOTIFICATION_ID, buildNotification()) }
    }

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        private const val CHANNEL_ID = "byd_floating_lyrics_channel"
        private const val NOTIFICATION_ID = 10086
        private const val WATCHDOG_MS = 2_000L

        const val ACTION_STOP = "com.dilink.floatinglyrics.ACTION_STOP"
        const val ACTION_SYNC = "com.dilink.floatinglyrics.ACTION_SYNC"
        const val ACTION_TOGGLE_LOCK = "com.dilink.floatinglyrics.ACTION_TOGGLE_LOCK"

        fun start(context: Context) {
            val intent = Intent(context.applicationContext, FloatingLyricService::class.java)
            runCatching { ContextCompat.startForegroundService(context.applicationContext, intent) }
        }

        fun sync(context: Context) {
            if (!isRunning) return
            val intent = Intent(context.applicationContext, FloatingLyricService::class.java).apply {
                action = ACTION_SYNC
            }
            runCatching { ContextCompat.startForegroundService(context.applicationContext, intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context.applicationContext, FloatingLyricService::class.java)
            runCatching { context.applicationContext.stopService(intent) }
        }
    }
}
