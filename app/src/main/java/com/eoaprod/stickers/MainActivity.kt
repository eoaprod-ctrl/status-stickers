package com.eoaprod.stickers

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.eoaprod.stickers.Store.enabled
import com.eoaprod.stickers.Store.hideFullscreen
import com.eoaprod.stickers.Store.hideLandscape
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var page: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var enableBtn: MaterialButton
    private lateinit var editBtn: MaterialButton
    private lateinit var list: LinearLayout
    private val thumbs = mutableListOf<android.graphics.drawable.Drawable>()

    private val pick = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(8)) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        val items = Store.items(this)
        var added = 0
        uris.forEachIndexed { i, uri ->
            val item = Item(kind = Kind.IMAGE, xFrac = (0.3f + 0.1f * ((items.size + i) % 6)).coerceAtMost(0.85f))
            val name = item.id
            val ok = runCatching {
                contentResolver.openInputStream(uri)!!.use { input ->
                    File(Store.stickerDir(this), name).outputStream().use { input.copyTo(it) }
                }
            }.isSuccess
            if (ok && ImageLoader.load(this, File(Store.stickerDir(this), name), 64) != null) {
                item.file = name; items += item; added++
            }
        }
        Store.save(this, items)
        toast(if (added > 0) "נוספו $added מדבקות" else "לא הצלחתי לקרוא את התמונה")
        applyChanges(); renderList()
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL

        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(40f), dp(16f), dp(40f))
        }
        setContentView(ScrollView(this).apply { addView(page) })

        page.addView(TextView(this).apply {
            text = "מדבקות סטטוס"; textSize = 26f; setTypeface(typeface, Typeface.BOLD)
        })
        page.addView(TextView(this).apply {
            text = "בוחרים תמונות, והן יושבות בשורת הסטטוס עם אנימציה. מומלץ PNG עם רקע שקוף, וגם GIF מונפש עובד."
            textSize = 14f; alpha = 0.75f; setPadding(0, dp(4f), 0, dp(12f))
        })

        // --- service status
        val statusCard = card()
        val sc = vbox()
        statusText = TextView(this).apply { textSize = 16f; setTypeface(typeface, Typeface.BOLD) }
        sc.addView(statusText)
        enableBtn = button("הפעלת הרשאת נגישות") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        sc.addView(enableBtn)
        sc.addView(TextView(this).apply {
            text = "בהגדרות נגישות: אפליקציות שהורדו ← מדבקות סטטוס ← הפעלה.\nאם האפשרות אפורה: בכפתור למטה ← שלוש נקודות למעלה ← אפשר הגדרות מוגבלות, ואז שוב לנגישות."
            textSize = 13f; alpha = 0.75f
        })
        sc.addView(button("פרטי האפליקציה (הגדרות מוגבלות)", outlined = true) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
        statusCard.addView(sc); page.addView(statusCard)

        // --- global switches
        val sw = card(); val swb = vbox()
        swb.addView(switch("הצג מדבקות", enabled) { enabled = it; applyChanges() })
        swb.addView(switch("הסתר בסרטונים ומשחקים במסך מלא", hideFullscreen) { hideFullscreen = it; applyChanges() })
        swb.addView(switch("הסתר כשהטלפון לרוחב", hideLandscape) { hideLandscape = it; applyChanges() })
        sw.addView(swb); page.addView(sw)

        // --- actions
        page.addView(button("➕  הוספת תמונות מהגלריה") {
            pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        })
        page.addView(button("🔋  הוספת סוללה מעוצבת", outlined = true) {
            val items = Store.items(this)
            items += Item(kind = Kind.BATTERY, xFrac = 0.85f, yDp = 4f, sizeDp = 16f, anim = Anim.NONE)
            Store.save(this, items); applyChanges(); renderList()
        })
        editBtn = button("✋  מצב גרירה: להזיז מדבקות בשורת הסטטוס", outlined = true) { toggleEdit() }
        page.addView(editBtn)

        list = vbox(); page.addView(list)

        OverlayService.onStateChanged = { runOnUiThread { refreshStatus() } }
        renderList()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus(); renderList()
    }

    override fun onStop() {
        super.onStop()
        // never leave the touchable editing strip on top of other apps
        if (OverlayService.instance?.editMode == true) OverlayService.instance?.setEdit(false)
        page.setPadding(dp(16f), dp(40f), dp(16f), dp(40f))
    }

    override fun onDestroy() {
        if (OverlayService.onStateChanged != null) OverlayService.onStateChanged = null
        super.onDestroy()
    }

    private fun toggleEdit() {
        val s = OverlayService.instance
        if (s == null) { toast("קודם צריך להפעיל את הרשאת הנגישות"); return }
        val on = !s.editMode
        s.setEdit(on)
        page.setPadding(dp(16f), dp(if (on) 130f else 40f), dp(16f), dp(40f))
        if (!on) renderList()
    }

    private fun applyChanges() { OverlayService.instance?.rebuild(); refreshStatus() }

    private fun refreshStatus() {
        val s = OverlayService.instance
        statusText.text = when {
            s == null -> "⚠️ השירות כבוי — צריך להפעיל הרשאת נגישות"
            !enabled -> "השירות פעיל, המדבקות מוסתרות"
            s.hiddenByFullscreen -> "✅ פעיל (מוסתר כרגע — מסך מלא)"
            else -> "✅ פעיל — המדבקות מוצגות"
        }
        statusText.setTextColor(if (s == null) Color.rgb(230, 70, 60) else Color.rgb(40, 170, 90))
        enableBtn.visibility = if (s == null) View.VISIBLE else View.GONE
        val editing = s?.editMode == true
        editBtn.text = if (editing) "✔️  סיום גרירה" else "✋  מצב גרירה: להזיז מדבקות בשורת הסטטוס"
    }

    // ---------------- list of stickers ----------------

    private fun renderList() {
        thumbs.forEach { ImageLoader.stop(it) }; thumbs.clear()
        list.removeAllViews()
        val items = Store.items(this)
        if (items.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "עוד אין מדבקות. לחץ על הוספת תמונות."
                gravity = Gravity.CENTER; alpha = 0.6f; setPadding(0, dp(24f), 0, 0)
            })
            return
        }
        items.forEachIndexed { idx, item -> list.addView(itemCard(item, idx)) }
    }

    private fun itemCard(item: Item, idx: Int): View {
        val c = card(); val b = vbox()

        // header: thumb + title + delete
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val thumbBox = FrameLayout(this).apply { setBackgroundColor(0xFF22283A.toInt()) }
        if (item.kind == Kind.BATTERY) {
            thumbBox.addView(BatteryView(this).apply { level = 64; fillColor = item.color; outlineColor = item.outline },
                FrameLayout.LayoutParams(dp(52f), dp(22f), Gravity.CENTER))
        } else {
            val d = item.file?.let { ImageLoader.load(this, File(Store.stickerDir(this), it), 160) }
            d?.let { thumbs += it }
            thumbBox.addView(ImageView(this).apply {
                setImageDrawable(d); scaleType = ImageView.ScaleType.FIT_CENTER; if (item.flip) scaleX = -1f
            }, FrameLayout.LayoutParams(dp(56f), dp(56f), Gravity.CENTER))
        }
        head.addView(thumbBox, LinearLayout.LayoutParams(dp(64f), dp(64f)))
        head.addView(TextView(this).apply {
            text = if (item.kind == Kind.BATTERY) "סוללה מעוצבת" else "מדבקה ${idx + 1}"
            textSize = 17f; setTypeface(typeface, Typeface.BOLD); setPadding(dp(12f), 0, dp(12f), 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(TextView(this).apply {
            text = "🗑"; textSize = 24f; setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            setOnClickListener {
                val items = Store.items(this@MainActivity)
                items.removeAll { it.id == item.id }
                item.file?.let { File(Store.stickerDir(this@MainActivity), it).delete() }
                Store.save(this@MainActivity, items); applyChanges(); renderList()
            }
        })
        b.addView(head)

        b.addView(slider("גודל", 8f, 90f, item.sizeDp) { v -> Store.update(this, item.id) { it.sizeDp = v } })
        b.addView(slider("מיקום ימינה/שמאלה", 0f, 100f, item.xFrac * 100f) { v -> Store.update(this, item.id) { it.xFrac = v / 100f } })
        b.addView(slider("גובה", -10f, 60f, item.yDp) { v -> Store.update(this, item.id) { it.yDp = v } })

        b.addView(label("אנימציה"))
        val chips = ChipGroup(this).apply { isSingleSelection = true; isSelectionRequired = true }
        Anim.entries.forEach { a ->
            chips.addView(Chip(this).apply {
                text = a.label; isCheckable = true; isChecked = a == item.anim
                setOnClickListener { Store.update(this@MainActivity, item.id) { it.anim = a }; applyChanges() }
            })
        }
        b.addView(chips)
        b.addView(slider("מהירות", 0.3f, 3f, item.speed) { v -> Store.update(this, item.id) { it.speed = v } })

        if (item.kind == Kind.IMAGE) {
            b.addView(switch("היפוך (מראה)", item.flip) { on ->
                Store.update(this, item.id) { it.flip = on }; applyChanges()
            })
        } else {
            b.addView(label("צבע מילוי"))
            b.addView(colorRow(listOf(0xFF3D8BFF, 0xFF2ECC71, 0xFFFFC23D, 0xFFFF6A3D, 0xFFE84393, 0xFF9B59B6, 0xFFFFFFFF), item.color) { col ->
                Store.update(this, item.id) { it.color = col }; applyChanges(); renderList()
            })
            b.addView(label("צבע מסגרת וטקסט"))
            b.addView(colorRow(listOf(0xFFFFFFFF, 0xFF000000), item.outline) { col ->
                Store.update(this, item.id) { it.outline = col }; applyChanges(); renderList()
            })
        }
        c.addView(b)
        return c
    }

    // ---------------- small UI helpers ----------------

    private fun card() = MaterialCardView(this).apply {
        radius = dp(16f).toFloat()
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(10f) }
    }

    private fun vbox() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
    }

    private fun label(t: String) = TextView(this).apply {
        text = t; textSize = 14f; setPadding(0, dp(8f), 0, dp(2f)); alpha = 0.85f
    }

    private fun button(t: String, outlined: Boolean = false, onClick: () -> Unit): MaterialButton {
        val btn = if (outlined)
            MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        else MaterialButton(this)
        return btn.apply {
            text = t; isAllCaps = false; setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(6f) }
        }
    }

    private fun switch(t: String, value: Boolean, onChange: (Boolean) -> Unit) = MaterialSwitch(this).apply {
        text = t; textSize = 15f; isChecked = value
        setOnCheckedChangeListener { _, on -> onChange(on) }
    }

    private fun slider(t: String, from: Float, to: Float, value: Float, onDone: (Float) -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val l = label(t); box.addView(l)
        box.addView(Slider(this).apply {
            valueFrom = from; valueTo = to; this.value = value.coerceIn(from, to)
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) {}
                override fun onStopTrackingTouch(slider: Slider) { onDone(slider.value); applyChanges() }
            })
        })
        return box
    }

    private fun colorRow(colors: List<Long>, current: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        colors.forEach { cl ->
            val col = cl.toInt()
            row.addView(View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(col)
                    setStroke(dp(if (col == current) 4f else 1f), if (col == current) 0xFFFF6A3D.toInt() else 0xFF888888.toInt())
                }
                setOnClickListener { onPick(col) }
            }, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { marginEnd = dp(8f) })
        }
        return row
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}
