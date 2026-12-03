package com.eoaprod.stickers

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Our own status bar: background, clock, notification icons, signal, wifi, battery,
 * and an optional picture "pill" around the front camera.
 * Coordinates are absolute screen pixels (the overlay window starts at 0,0).
 */
class StatusBarView(c: Context) : View(c) {

    var fullBar = true
    var barHeight = 80
    var bg = Color.WHITE
    var time = "12:00"
    var level = 50
    var charging = false
    var batteryFill = 0xFF3D8BFF.toInt()
    var wifiLevel = -1        // -1 = no wifi
    var cellLevel = 4         // 0..4
    var notifIcons: List<Drawable> = emptyList()
    var cutout: Rect? = null
    var pill: Drawable? = null
        set(v) { field?.callback = null; field = v; v?.callback = this; invalidate() }

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val r = RectF()
    private val path = Path()

    val fg: Int get() {
        if (!fullBar) return Color.WHITE
        val lum = (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) / 255
        return if (lum > 0.6) 0xFF111111.toInt() else Color.WHITE
    }

    override fun invalidateDrawable(who: Drawable) = invalidate()
    override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) { postDelayed(what, `when` - android.os.SystemClock.uptimeMillis()) }
    override fun unscheduleDrawable(who: Drawable, what: Runnable) { removeCallbacks(what) }

    override fun onDraw(cv: Canvas) {
        val h = barHeight.toFloat()
        val w = width.toFloat()
        if (fullBar) { paint.color = bg; paint.style = Paint.Style.FILL; cv.drawRect(0f, 0f, w, h, paint) }

        drawPill(cv, h, w)
        if (!fullBar) return

        val color = fg
        val cy = h / 2f
        val pad = 16 * d
        val cut = cutout

        // ---- left: clock + notification icons
        var x = pad
        if (cut != null && cut.left < w * 0.3f) x = cut.right + 8 * d
        text.textSize = h * 0.40f; text.color = color
        cv.drawText(time, x, cy - (text.descent() + text.ascent()) / 2, text)
        x += text.measureText(time) + 8 * d
        val isz = (h * 0.42f).toInt()
        val leftLimit = if (cut != null && cut.left > w * 0.3f && cut.right < w * 0.7f) cut.left - 6 * d else w * 0.45f
        for (ic in notifIcons) {
            if (x + isz > leftLimit) break
            ic.setBounds(x.toInt(), (cy - isz / 2f).toInt(), (x + isz).toInt(), (cy + isz / 2f).toInt())
            ic.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            ic.draw(cv)
            x += isz + 5 * d
        }

        // ---- right: battery, wifi, signal (right to left)
        var rx = w - pad
        if (cut != null && cut.right > w * 0.7f) rx = cut.left - 8 * d
        val bh = h * 0.46f
        val bw = bh * 2.3f
        drawBattery(cv, rx - bw, cy - bh / 2, bw, bh, color)
        rx -= bw + 8 * d
        if (wifiLevel >= 0) {
            val ws = h * 0.42f
            drawWifi(cv, rx - ws, cy - ws / 2 + ws * 0.05f, ws, color)
            rx -= ws + 7 * d
        }
        val ss = h * 0.38f
        drawSignal(cv, rx - ss, cy - ss / 2, ss, color)
    }

    private fun drawPill(cv: Canvas, h: Float, w: Float) {
        val img = pill ?: return
        val cut = cutout
        val ph = min(h * 0.86f, max(cut?.height()?.toFloat() ?: 0f, h * 0.7f) * 1.1f)
        val pw = ph * 3.4f
        val cy = cut?.exactCenterY() ?: (h / 2f)
        val right = if (cut != null) cut.right + ph * 0.2f else w / 2f + pw / 2f
        r.set(right - pw, cy - ph / 2, right, cy + ph / 2)
        paint.color = Color.BLACK; paint.style = Paint.Style.FILL
        cv.drawRoundRect(r, ph / 2, ph / 2, paint)
        // picture in the part left of the camera
        val camW = if (cut != null) cut.width() + ph * 0.4f else 0f
        val ir = RectF(r.left + ph * 0.12f, r.top + ph * 0.08f, r.right - camW - ph * 0.08f, r.bottom - ph * 0.08f)
        if (ir.width() <= 4) return
        val iw = img.intrinsicWidth.coerceAtLeast(1).toFloat(); val ihh = img.intrinsicHeight.coerceAtLeast(1).toFloat()
        val s = max(ir.width() / iw, ir.height() / ihh)
        val dw = iw * s; val dh = ihh * s
        cv.save()
        path.reset(); path.addRoundRect(ir, ir.height() / 2, ir.height() / 2, Path.Direction.CW)
        cv.clipPath(path)
        img.setBounds((ir.centerX() - dw / 2).toInt(), (ir.centerY() - dh / 2).toInt(),
            (ir.centerX() + dw / 2).toInt(), (ir.centerY() + dh / 2).toInt())
        img.draw(cv)
        cv.restore()
    }

    private fun drawBattery(cv: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) {
        val sw = max(1.6f * d, h * 0.11f)
        val cap = h * 0.13f
        r.set(x + sw / 2, y + sw / 2, x + w - cap - sw / 2, y + h - sw / 2)
        val rad = h * 0.3f
        // body
        paint.style = Paint.Style.FILL; paint.color = if (fg == Color.WHITE) 0xFF1E1E1E.toInt() else Color.WHITE
        cv.drawRoundRect(r, rad, rad, paint)
        // level
        val inset = sw * 1.4f
        val inner = RectF(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset)
        val fw = max(inner.height() * 0.5f, inner.width() * level.coerceIn(0, 100) / 100f)
        paint.color = if (level <= 15 && !charging) 0xFFFF4040.toInt() else if (charging) 0xFF34C759.toInt() else batteryFill
        cv.drawRoundRect(RectF(inner.left, inner.top, inner.left + fw, inner.bottom), rad * 0.6f, rad * 0.6f, paint)
        // outline + cap
        paint.style = Paint.Style.STROKE; paint.strokeWidth = sw; paint.color = color
        cv.drawRoundRect(r, rad, rad, paint)
        paint.style = Paint.Style.FILL
        cv.drawRoundRect(RectF(x + w - cap - sw / 2, y + h * 0.32f, x + w, y + h * 0.68f), cap / 2, cap / 2, paint)
        // text
        text.textSize = h * 0.62f
        text.color = color
        val label = (if (charging) "⚡" else "") + "$level%"
        val tw = text.measureText(label)
        cv.drawText(label, r.centerX() - tw / 2, r.centerY() - (text.descent() + text.ascent()) / 2, text)
    }

    private fun drawWifi(cv: Canvas, x: Float, y: Float, s: Float, color: Int) {
        val cx = x + s / 2; val by = y + s * 0.9f
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeWidth = s * 0.14f
        for (i in 1..3) {
            val rad = s * (0.18f + 0.27f * i)
            paint.color = if (wifiLevel >= i) color else (color and 0x00FFFFFF) or 0x55000000
            r.set(cx - rad, by - rad, cx + rad, by + rad)
            cv.drawArc(r, 225f, 90f, false, paint)
        }
        paint.style = Paint.Style.FILL; paint.color = color
        cv.drawCircle(cx, by - s * 0.04f, s * 0.1f, paint)
    }

    private fun drawSignal(cv: Canvas, x: Float, y: Float, s: Float, color: Int) {
        val bw = s * 0.18f; val gap = s * 0.09f
        paint.style = Paint.Style.FILL
        for (i in 0 until 4) {
            val bh = s * (0.35f + 0.65f * (i + 1) / 4f)
            val bx = x + i * (bw + gap)
            paint.color = if (cellLevel > i) color else (color and 0x00FFFFFF) or 0x55000000
            r.set(bx, y + s - bh, bx + bw, y + s)
            cv.drawRoundRect(r, bw / 2, bw / 2, paint)
        }
    }
}
