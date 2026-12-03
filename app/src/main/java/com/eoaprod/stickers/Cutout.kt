package com.eoaprod.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.os.Build
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Turns a photo into a sticker: cuts out the subject, trims, adds a white outline. */
object Cutout {

    fun decode(c: Context, file: File, maxPx: Int = 1024): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { dec, info, _ ->
                dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                dec.isMutableRequired = true
                val w = info.size.width; val h = info.size.height
                val s = min(1f, maxPx.toFloat() / max(w, h))
                if (s < 1f) dec.setTargetSize(max(1, (w * s).toInt()), max(1, (h * s).toInt()))
            }
        } else {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, o)
            var sample = 1
            while (max(o.outWidth, o.outHeight) / (sample * 2) >= maxPx) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    } catch (e: Exception) { null }

    /** Runs background removal. Callback on the main thread with the sticker or an error text. */
    fun make(c: Context, src: File, out: File, outBorder: File, done: (ok: Boolean, err: String?) -> Unit) {
        val bmp = decode(c, src) ?: return done(false, "לא הצלחתי לקרוא את התמונה")
        val seg = SubjectSegmentation.getClient(
            SubjectSegmenterOptions.Builder().enableForegroundBitmap().build()
        )
        seg.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { res ->
                val fg = res.foregroundBitmap
                if (fg == null) { done(false, "לא נמצאה דמות בתמונה"); return@addOnSuccessListener }
                Thread {
                    val ok = runCatching {
                        val trimmed = trim(fg) ?: error("empty")
                        out.outputStream().use { trimmed.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        val sticker = outline(trimmed, max(4, (max(trimmed.width, trimmed.height) * 0.03f).toInt()))
                        outBorder.outputStream().use { sticker.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }.isSuccess
                    android.os.Handler(c.mainLooper).post {
                        done(ok, if (ok) null else "לא נמצאה דמות בתמונה")
                    }
                }.start()
                seg.close()
            }
            .addOnFailureListener { e ->
                seg.close()
                val msg = e.message ?: ""
                done(false, if (msg.contains("download", true) || msg.contains("waiting", true))
                    "רכיב גזירת הרקע עוד יורד בטלפון — נסה שוב בעוד דקה"
                else "גזירת הרקע נכשלה")
            }
    }

    /** Crops away fully transparent borders. */
    private fun trim(b: Bitmap): Bitmap? {
        val w = b.width; val h = b.height
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        var l = w; var t = h; var r = -1; var bt = -1
        for (y in 0 until h) for (x in 0 until w) {
            if ((px[y * w + x] ushr 24) > 24) {
                if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > bt) bt = y
            }
        }
        if (r < l || bt < t) return null
        return Bitmap.createBitmap(b, l, t, r - l + 1, bt - t + 1)
    }

    /** White sticker border plus a soft shadow. */
    private fun outline(src: Bitmap, stroke: Int): Bitmap {
        val pad = stroke * 2
        val out = Bitmap.createBitmap(src.width + pad * 2, src.height + pad * 2, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val alpha = src.extractAlpha()
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        // shadow
        p.color = 0x66000000
        p.maskFilter = BlurMaskFilter(stroke.toFloat(), BlurMaskFilter.Blur.NORMAL)
        cv.drawBitmap(alpha, pad.toFloat(), pad + stroke * 0.6f, p)
        p.maskFilter = null

        // white border: the silhouette stamped around a circle
        p.color = 0xFFFFFFFF.toInt()
        val steps = 24
        for (i in 0 until steps) {
            val a = 2 * PI * i / steps
            cv.drawBitmap(alpha, pad + (cos(a) * stroke).toFloat(), pad + (sin(a) * stroke).toFloat(), p)
        }
        cv.drawBitmap(alpha, pad.toFloat(), pad.toFloat(), p)
        cv.drawBitmap(src, pad.toFloat(), pad.toFloat(), null)
        return out
    }
}
