package com.eoaprod.stickers

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.ImageView
import com.eoaprod.stickers.Store.enabled
import com.eoaprod.stickers.Store.hideFullscreen
import com.eoaprod.stickers.Store.hideLandscape
import java.io.File
import kotlin.math.max

class OverlayService : AccessibilityService() {

    companion object {
        var instance: OverlayService? = null
            private set
        /** Called by the UI when anything changes. */
        var onStateChanged: (() -> Unit)? = null
    }

    private var wm: WindowManager? = null
    private var root: FrameLayout? = null
    private val animators = mutableListOf<ValueAnimator>()
    private val drawables = mutableListOf<Drawable>()
    private val batteries = mutableListOf<BatteryView>()
    private var level = 50
    private var charging = false

    var editMode = false
        private set
    var hiddenByFullscreen = false
        private set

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
                }
                Intent.ACTION_SCREEN_OFF -> pauseAll(true)
                Intent.ACTION_SCREEN_ON -> pauseAll(false)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, f)
        rebuild()
        onStateChanged?.invoke()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rebuild()
    }

    override fun onDestroy() {
        teardown()
        runCatching { unregisterReceiver(receiver) }
        instance = null
        onStateChanged?.invoke()
        super.onDestroy()
    }

    fun setEdit(on: Boolean) { editMode = on; rebuild() }

    private fun pauseAll(pause: Boolean) {
        animators.forEach { if (pause) it.pause() else it.resume() }
        drawables.forEach { if (pause) ImageLoader.stop(it) else ImageLoader.start(it) }
    }

    private fun teardown() {
        animators.forEach { it.cancel() }; animators.clear()
        drawables.forEach { ImageLoader.stop(it) }; drawables.clear()
        batteries.clear()
        root?.let { r -> runCatching { wm?.removeView(r) } }
        root = null
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun statusBarPx(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(28f).toInt()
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
        items.forEach { height = max(height, (dp(it.yDp + it.sizeDp * 1.35f)).toInt()) }
        if (editMode) height = max(height, sb + dp(90f).toInt())

        val r = FrameLayout(this)
        r.clipChildren = false
        // positions are absolute from the left edge — never mirror them for Hebrew
        r.layoutDirection = View.LAYOUT_DIRECTION_LTR
        if (editMode) r.setBackgroundColor(0x30FF7A45)

        for (it in items) addItem(r, it, screenW)

        if (!editMode && hideFullscreen && Build.VERSION.SDK_INT >= 30) {
            r.setOnApplyWindowInsetsListener { v, ins ->
                val visible = ins.isVisible(WindowInsets.Type.statusBars())
                hiddenByFullscreen = !visible
                v.visibility = if (visible) View.VISIBLE else View.GONE
                pauseAll(!visible)
                onStateChanged?.invoke()
                ins
            }
        } else hiddenByFullscreen = false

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
                ImageLoader.start(d)
                w = (h * ImageLoader.aspect(d)).toInt().coerceAtLeast(8)
            }
        }
        val wrap = FrameLayout(this).apply { clipChildren = false }
        wrap.addView(inner, FrameLayout.LayoutParams(w, h))
        val lp = FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = (item.xFrac * screenW - w / 2f).toInt()
            topMargin = dp(item.yDp).toInt()
        }
        parent.addView(wrap, lp)

        if (editMode) {
            wrap.background = GradientDrawable().apply {
                setStroke(dp(1.5f).toInt(), 0xFFFFFFFF.toInt(), dp(4f), dp(3f))
                cornerRadius = dp(4f)
            }
            Motion.start(inner, Anim.NONE, 1f, item.flip)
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
        } else {
            inner.post {
                if (inner.isAttachedToWindow && root === parent)
                    Motion.start(inner, item.anim, item.speed, item.flip)?.let { animators += it }
            }
        }
    }
}
