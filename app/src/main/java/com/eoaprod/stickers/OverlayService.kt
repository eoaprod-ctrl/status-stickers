package com.eoaprod.stickers

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.FrameLayout
import android.widget.ImageView
import com.eoaprod.stickers.Store.barColor
import com.eoaprod.stickers.Store.barOn
import com.eoaprod.stickers.Store.batteryColor
import com.eoaprod.stickers.Store.enabled
import com.eoaprod.stickers.Store.hideFullscreen
import com.eoaprod.stickers.Store.hideLandscape
import java.io.File
import java.util.Date
import kotlin.math.max

class OverlayService : AccessibilityService() {

    companion object {
        var instance: OverlayService? = null
            private set
        /** Called by the UI when anything changes. */
        var onStateChanged: (() -> Unit)? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var root: FrameLayout? = null
    private var bar: StatusBarView? = null
    private val drawables = mutableListOf<Drawable>()
    private val batteries = mutableListOf<BatteryView>()
    private val animated = mutableListOf<Pair<View, Item>>()
    private var level = 50
    private var charging = false
    private var screenOn = true
    private var sawSystemBar = false

    var editMode = false
        private set
    var hiddenByFullscreen = false
        private set

    fun mainExecutorPost(r: Runnable) { main.post(r) }

    // ---------------------------------------------------------------- frame clock for animations

    private var ticking = false
    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!ticking) return
            val now = SystemClock.uptimeMillis()
            for ((v, item) in animated) {
                val p = Motion.periodMs(item.anim, item.speed)
                Motion.apply(v, item.anim, (now % p) / p.toFloat(), item.flip)
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun updateTicking() {
        val should = screenOn && !hiddenByFullscreen && root != null && animated.isNotEmpty() && !editMode
        if (should && !ticking) { ticking = true; Choreographer.getInstance().postFrameCallback(frame) }
        if (!should) ticking = false
        drawables.forEach { if (screenOn && !hiddenByFullscreen) ImageLoader.start(it) else ImageLoader.stop(it) }
    }

    // ---------------------------------------------------------------- system info

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    if (l >= 0 && s > 0) level = l * 100 / s
                    val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
                    batteries.forEach { it.level = level; it.charging = charging }
                    refreshBar()
                }
                Intent.ACTION_TIME_TICK, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> refreshBar()
                Intent.ACTION_SCREEN_OFF -> { screenOn = false; updateTicking() }
                Intent.ACTION_SCREEN_ON -> { screenOn = true; refreshBar(); updateTicking() }
            }
        }
    }

    private val poll = object : Runnable {
        override fun run() { refreshBar(); main.postDelayed(this, 15_000) }
    }

    private fun wifiLevel(): Int {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return -1
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return -1
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return -1
        if (Build.VERSION.SDK_INT < 29) return 3
        val rssi = caps.signalStrength
        return when {
            rssi == Int.MIN_VALUE -> 3
            rssi >= -60 -> 3
            rssi >= -72 -> 2
            else -> 1
        }
    }

    private fun cellLevel(): Int = if (Build.VERSION.SDK_INT >= 28)
        runCatching { getSystemService(TelephonyManager::class.java)?.signalStrength?.level ?: 4 }.getOrDefault(4)
    else 4

    fun refreshBar() {
        val b = bar ?: return
        b.time = DateFormat.getTimeFormat(this).format(Date())
        b.level = level; b.charging = charging
        b.wifiLevel = wifiLevel(); b.cellLevel = cellLevel()
        b.notifIcons = NotifListener.icons
        b.invalidate()
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_TIME_TICK); addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, f)
        main.post(poll)
        rebuild()
        onStateChanged?.invoke()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val t = event?.eventType ?: return
        if (t == AccessibilityEvent.TYPE_WINDOWS_CHANGED || t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) checkFullscreen()
    }

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rebuild()
    }

    override fun onDestroy() {
        teardown()
        main.removeCallbacks(poll)
        runCatching { unregisterReceiver(receiver) }
        instance = null
        onStateChanged?.invoke()
        super.onDestroy()
    }

    fun setEdit(on: Boolean) { editMode = on; rebuild() }

    /** Hide everything while the real status bar is hidden (videos, games, full-screen apps). */
    private fun checkFullscreen() {
        val hide = if (!hideFullscreen || editMode) false else {
            val ws = runCatching { windows }.getOrNull()
            if (ws == null) false else {
                val sb = statusBarPx(); val w = resources.displayMetrics.widthPixels
                val r = Rect()
                val present = ws.any { wi ->
                    wi.type == AccessibilityWindowInfo.TYPE_SYSTEM && run {
                        wi.getBoundsInScreen(r); r.top <= 0 && r.height() in 1..(sb * 2) && r.width() >= w / 2
                    }
                }
                if (present) sawSystemBar = true
                // only trust the signal once we've actually seen the bar on this phone
                sawSystemBar && !present
            }
        }
        if (hide != hiddenByFullscreen) {
            hiddenByFullscreen = hide
            root?.visibility = if (hide) View.GONE else View.VISIBLE
            updateTicking()
            onStateChanged?.invoke()
        }
    }

    // ---------------------------------------------------------------- building the overlay

    private fun teardown() {
        ticking = false
        animated.clear()
        drawables.forEach { ImageLoader.stop(it) }; drawables.clear()
        batteries.clear()
        bar?.pill = null; bar = null
        root?.let { r -> runCatching { wm?.removeView(r) } }
        root = null
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    fun statusBarPx(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(28f).toInt()
    }

    @Suppress("DEPRECATION")
    private fun cutoutRect(): Rect? {
        val cut = when {
            Build.VERSION.SDK_INT >= 30 -> wm?.currentWindowMetrics?.windowInsets?.displayCutout
            Build.VERSION.SDK_INT >= 29 -> wm?.defaultDisplay?.cutout
            else -> null
        } ?: return null
        val sb = statusBarPx()
        return cut.boundingRects.firstOrNull { it.top < sb && it.height() < sb * 2 }
    }

    fun rebuild() {
        teardown()
        if (!enabled) { onStateChanged?.invoke(); return }
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (landscape && hideLandscape && !editMode) { onStateChanged?.invoke(); return }

        val items = Store.items(this)
        val screenW = resources.displayMetrics.widthPixels
        val sb = statusBarPx()
        var height = sb
        items.filter { it.kind != Kind.CAMERA }.forEach { height = max(height, (dp(it.yDp + it.sizeDp * 1.35f)).toInt()) }
        if (editMode) height = max(height, sb + dp(90f).toInt())

        val r = FrameLayout(this)
        r.clipChildren = false
        // positions are absolute from the left edge — never mirror them for Hebrew
        r.layoutDirection = View.LAYOUT_DIRECTION_LTR

        // our own status bar (and/or the camera picture)
        val cam = items.firstOrNull { it.kind == Kind.CAMERA }
        if (barOn || cam != null) {
            val b = StatusBarView(this).apply {
                fullBar = barOn; barHeight = sb; bg = barColor; batteryFill = batteryColor; cutout = cutoutRect()
            }
            cam?.file?.let { f -> ImageLoader.load(this, File(Store.stickerDir(this), f), 400) }?.let { d ->
                drawables += d; b.pill = d
            }
            r.addView(b, FrameLayout.LayoutParams(-1, sb, Gravity.TOP or Gravity.LEFT))
            bar = b
            refreshBar()
        }

        if (editMode) r.addView(View(this).apply { setBackgroundColor(0x26FF7A45) },
            FrameLayout.LayoutParams(-1, -1, Gravity.TOP or Gravity.LEFT))

        for (it in items) if (it.kind != Kind.CAMERA) addItem(r, it, screenW)

        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!editMode) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0; y = 0
            if (Build.VERSION.SDK_INT >= 28)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if (Build.VERSION.SDK_INT >= 30) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            }
        }
        try {
            wm?.addView(r, lp)
            root = r
        } catch (e: Exception) {
            root = null
        }
        hiddenByFullscreen = false
        checkFullscreen()
        updateTicking()
        onStateChanged?.invoke()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addItem(parent: FrameLayout, item: Item, screenW: Int) {
        val h = dp(item.sizeDp).toInt().coerceAtLeast(8)
        val inner: View
        val w: Int
        when (item.kind) {
            Kind.BATTERY -> {
                val b = BatteryView(this).apply {
                    level = this@OverlayService.level; charging = this@OverlayService.charging
                    fillColor = item.color; outlineColor = item.outline
                }
                batteries += b
                inner = b
                w = (h * BatteryView.ASPECT).toInt()
            }
            Kind.IMAGE -> {
                val f = item.file?.let { File(Store.stickerDir(this), it) } ?: return
                val d = ImageLoader.load(this, f) ?: return
                drawables += d
                inner = ImageView(this).apply {
                    setImageDrawable(d); scaleType = ImageView.ScaleType.FIT_CENTER
                }
                w = (h * ImageLoader.aspect(d)).toInt().coerceAtLeast(8)
            }
            Kind.CAMERA -> return
        }
        val wrap = FrameLayout(this).apply { clipChildren = false }
        wrap.addView(inner, FrameLayout.LayoutParams(w, h))
        val lp = FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = (item.xFrac * screenW - w / 2f).toInt()
            topMargin = dp(item.yDp).toInt()
        }
        parent.addView(wrap, lp)
        Motion.apply(inner, Anim.NONE, 0f, item.flip)

        if (!editMode) {
            if (item.anim != Anim.NONE) animated += inner to item
            return
        }

        wrap.background = GradientDrawable().apply {
            setStroke(dp(1.5f).toInt(), 0xFFFF7A45.toInt(), dp(4f), dp(3f))
            cornerRadius = dp(4f)
        }
        var downX = 0f; var downY = 0f; var startL = 0; var startT = 0
        wrap.setOnTouchListener { v, e ->
            val p = v.layoutParams as FrameLayout.LayoutParams
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startL = p.leftMargin; startT = p.topMargin
                    v.alpha = 0.7f
                }
                MotionEvent.ACTION_MOVE -> {
                    p.leftMargin = (startL + (e.rawX - downX)).toInt().coerceIn(-w / 2, screenW - w / 2)
                    p.topMargin = (startT + (e.rawY - downY)).toInt().coerceIn(-h / 2, (parent.height - h / 2).coerceAtLeast(0))
                    v.layoutParams = p
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.alpha = 1f
                    val d = resources.displayMetrics.density
                    Store.update(this, item.id) {
                        it.xFrac = (p.leftMargin + w / 2f) / screenW
                        it.yDp = p.topMargin / d
                    }
                    onStateChanged?.invoke()
                }
            }
            true
        }
    }
}
