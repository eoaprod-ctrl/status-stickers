package com.eoaprod.stickers

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.animation.LinearInterpolator
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

object ImageLoader {
    /** Loads a sticker file (PNG/JPG/WebP/GIF). Animated GIF/WebP come back running. */
    fun load(c: Context, file: File, maxPx: Int = 320): Drawable? = try {
        if (Build.VERSION.SDK_INT >= 28) {
            val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { dec, info, _ ->
                val w = info.size.width; val h = info.size.height
                val s = min(1f, maxPx.toFloat() / max(w, h))
                if (s < 1f) dec.setTargetSize(max(1, (w * s).toInt()), max(1, (h * s).toInt()))
            }
            if (d is AnimatedImageDrawable) {
                d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                d.start()
            }
            d
        } else {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, o)
            var sample = 1
            while (max(o.outWidth, o.outHeight) / (sample * 2) >= maxPx) sample *= 2
            val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            bmp?.let { BitmapDrawable(c.resources, it) }
        }
    } catch (e: Exception) {
        null
    }

    fun aspect(d: Drawable?): Float {
        if (d == null || d.intrinsicHeight <= 0 || d.intrinsicWidth <= 0) return 1f
        return d.intrinsicWidth.toFloat() / d.intrinsicHeight
    }

    fun stop(d: Drawable?) { (d as? Animatable)?.stop() }
    fun start(d: Drawable?) { (d as? Animatable)?.start() }
}

/** A drawn battery with live percentage. */
class BatteryView(c: Context) : View(c) {
    var level = 50; set(v) { field = v; invalidate() }
    var charging = false; set(v) { field = v; invalidate() }
    var fillColor = 0xFF3D8BFF.toInt(); set(v) { field = v; invalidate() }
    var outlineColor = 0xFFFFFFFF.toInt(); set(v) { field = v; invalidate() }

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textAlign = Paint.Align.CENTER
    }
    private val r = RectF()

    override fun onDraw(cv: Canvas) {
        val h = height.toFloat(); val w = width.toFloat()
        val sw = h * 0.1f
        stroke.strokeWidth = sw; stroke.color = outlineColor
        val capW = h * 0.14f
        r.set(sw / 2, sw / 2, w - capW - sw / 2, h - sw / 2)
        val rad = h * 0.28f
        cv.drawRoundRect(r, rad, rad, stroke)
        fill.color = outlineColor
        cv.drawRoundRect(RectF(w - capW - sw / 2, h * 0.32f, w, h * 0.68f), capW / 2, capW / 2, fill)
        // fill bar
        val pad = sw * 1.6f
        val inner = RectF(r.left + pad, r.top + pad, r.right - pad, r.bottom - pad)
        fill.color = if (level <= 15 && !charging) 0xFFFF4040.toInt() else fillColor
        val fw = inner.width() * (level.coerceIn(0, 100) / 100f)
        cv.drawRoundRect(RectF(inner.left, inner.top, inner.left + max(fw, inner.height() * 0.4f), inner.bottom),
            rad * 0.6f, rad * 0.6f, fill)
        // text
        text.textSize = h * 0.55f
        text.color = outlineColor
        text.setShadowLayer(h * 0.08f, 0f, 0f, 0x99000000.toInt())
        val label = (if (charging) "⚡" else "") + "$level%"
        cv.drawText(label, r.centerX(), r.centerY() - (text.descent() + text.ascent()) / 2, text)
    }

    companion object { const val ASPECT = 2.3f }
}

object Motion {
    /** Starts an endless animation of [v] according to [a]. Returns null for NONE. */
    fun start(v: View, a: Anim, speed: Float, flip: Boolean): ValueAnimator? {
        val sx = if (flip) -1f else 1f
        v.scaleX = sx
        if (a == Anim.NONE) return null
        val dur = (a.baseMs / speed.coerceIn(0.3f, 3f)).toLong()
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { an ->
                val t = an.animatedValue as Float
                val h = v.height.toFloat().coerceAtLeast(1f)
                val s2 = sin(2 * PI * t).toFloat()
                when (a) {
                    Anim.BOUNCE -> v.translationY = -abs(sin(PI * t)).toFloat() * h * 0.28f
                    Anim.WIGGLE -> { v.pivotX = v.width / 2f; v.pivotY = v.height / 2f; v.rotation = s2 * 12f }
                    Anim.SWING -> { v.pivotX = v.width / 2f; v.pivotY = 0f; v.rotation = s2 * 18f }
                    Anim.PULSE -> { val k = 1f + 0.13f * s2; v.scaleX = k * sx; v.scaleY = k }
                    Anim.FLOAT -> { v.translationY = s2 * h * 0.12f; v.translationX = cos(2 * PI * t).toFloat() * h * 0.1f }
                    Anim.SPIN -> { v.pivotX = v.width / 2f; v.pivotY = v.height / 2f; v.rotation = 360f * t }
                    Anim.PEEK -> {
                        // hides below the line for a moment, then pops back up
                        val p = when {
                            t < 0.55f -> 0f
                            t < 0.65f -> (t - 0.55f) / 0.1f
                            t < 0.85f -> 1f
                            else -> 1f - (t - 0.85f) / 0.15f
                        }
                        v.translationY = p * h * 0.9f
                        v.alpha = 1f - p * 0.9f
                    }
                    Anim.NONE -> {}
                }
            }
            start()
        }
    }
}
