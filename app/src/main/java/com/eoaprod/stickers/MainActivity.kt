package com.eoaprod.stickers

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import com.eoaprod.stickers.Store.barColor
import com.eoaprod.stickers.Store.barOn
import com.eoaprod.stickers.Store.batteryColor
import com.eoaprod.stickers.Store.enabled
import com.eoaprod.stickers.Store.hideFullscreen
import com.eoaprod.stickers.Store.hideLandscape
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import java.io.File

class MainActivity : AppCompatActivity() {

    // palette
    private val BG = 0xFF111218.toInt()
    private val CARD = 0xFF1B1D26.toInt()
    private val CARD2 = 0xFF252836.toInt()
    private val ACCENT = 0xFFFF7A45.toInt()
    private val TEXT = 0xFFF2F2F5.toInt()
    private val MUTED = 0xFF9A9DAE.toInt()
    private val GOOD = 0xFF3DDC84.toInt()
    private val BAD = 0xFFFF5A5A.toInt()

    private lateinit var page: LinearLayout
    private lateinit var statusPill: TextView
    private lateinit var permCard: View
    private lateinit var tiles: LinearLayout
    private lateinit var editorBox: LinearLayout
    private lateinit var fab: TextView
    private lateinit var editHint: TextView
    private lateinit var busy: View
    private var selectedId: String? = null
    private var notifRow: View? = null
    private val liveDrawables = mutableListOf<Drawable>()

    private val pick = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(8)) { uris ->
        if (!uris.isNullOrEmpty()) importImages(uris)
    }

    private val pickCamera = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@registerForActivityResult
        val list = Store.items(this)
        list.filter { it.kind == Kind.CAMERA }.forEach { deleteFiles(it) }
        list.removeAll { it.kind == Kind.CAMERA }
        val item = Item(kind = Kind.CAMERA, anim = Anim.NONE)
        val src = File(Store.stickerDir(this), item.id + ".src")
        val ok = runCatching {
            contentResolver.openInputStream(uri)!!.use { i -> src.outputStream().use { i.copyTo(it) } }
        }.isSuccess
        if (!ok) { toast("לא הצלחתי לקרוא את התמונה"); return@registerForActivityResult }
        item.original = src.name; item.file = src.name
        list += item; Store.save(this, list); selectedId = item.id
        applyChanges(); renderTiles(); renderEditor()
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun dp(v: Int) = dp(v.toFloat())

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL

        val root = FrameLayout(this).apply { setBackgroundColor(BG) }
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(28), dp(18), dp(120))
        }
        root.addView(ScrollView(this).apply { addView(page); isFillViewport = true })

        // header
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = "מדבקות סטטוס"; textSize = 26f; setTextColor(TEXT); setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        statusPill = TextView(this).apply {
            textSize = 12f; setPadding(dp(12), dp(6), dp(12), dp(6)); setTypeface(typeface, Typeface.BOLD)
        }
        head.addView(statusPill)
        page.addView(head)
        page.addView(TextView(this).apply {
            text = "מדבקות משלך שחיות בשורת הסטטוס"
            textSize = 14f; setTextColor(MUTED); setPadding(0, dp(2), 0, dp(14))
        })

        permCard = buildPermissionCard(); page.addView(permCard)

        page.addView(sectionTitle("המדבקות שלי"))
        tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        page.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(tiles)
        })

        editorBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(editorBox)

        page.addView(sectionTitle("שורת הסטטוס"))
        page.addView(card().apply {
            addView(toggleRow("שורת סטטוס מעוצבת (שעון, קליטה, סוללה)", barOn) { barOn = it; applyChanges() })
            addView(label("צבע השורה"))
            addView(colorRow(listOf(0xFFFFFFFF, 0xFF000000, 0xFFFFD6E0, 0xFFCDEFD9, 0xFFCFE6FF, 0xFFE4D7FF, 0xFFFFE8B0), barColor) { col ->
                barColor = col; applyChanges(); recreate()
            })
            addView(label("צבע הסוללה"))
            addView(colorRow(listOf(0xFF3D8BFF, 0xFF34C759, 0xFFFFC23D, 0xFFFF7A45, 0xFFE84393, 0xFF9B59B6), batteryColor) { col ->
                batteryColor = col; applyChanges(); recreate()
            })
            addView(divider())
            notifRow = toggleRow("אייקוני התראות בשורה", NotificationManagerCompat.getEnabledListenerPackages(this@MainActivity).contains(packageName)) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            addView(notifRow)
        })

        page.addView(sectionTitle("הגדרות"))
        page.addView(card().apply {
            addView(toggleRow("הצג מדבקות", enabled) { enabled = it; applyChanges() })
            addView(divider())
            addView(toggleRow("הסתר בסרטונים ומשחקים במסך מלא", hideFullscreen) { hideFullscreen = it; applyChanges() })
            addView(divider())
            addView(toggleRow("הסתר כשהטלפון לרוחב", hideLandscape) { hideLandscape = it; applyChanges() })
        })

        // floating "move with finger" button
        fab = TextView(this).apply {
            textSize = 17f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            background = round(ACCENT, dp(30).toFloat())
            elevation = dp(8).toFloat()
            setOnClickListener { toggleEdit() }
        }
        root.addView(fab, FrameLayout.LayoutParams(-1, dp(58), Gravity.BOTTOM).apply {
            setMargins(dp(18), 0, dp(18), dp(22))
        })

        editHint = TextView(this).apply {
            text = "☝️ גרור את המדבקות למקום שלהן בשורת הסטטוס למעלה"
            textSize = 15f; setTextColor(TEXT); gravity = Gravity.CENTER
            background = round(CARD2, dp(16).toFloat()); setPadding(dp(16), dp(14), dp(16), dp(14))
            visibility = View.GONE
        }
        root.addView(editHint, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(dp(18), 0, dp(18), dp(92))
        })

        busy = FrameLayout(this).apply {
            setBackgroundColor(0xAA000000.toInt()); visibility = View.GONE; isClickable = true
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                addView(ProgressBar(this@MainActivity).apply { indeterminateTintList = ColorStateList.valueOf(ACCENT) })
                addView(TextView(this@MainActivity).apply {
                    text = "גוזר רקע…"; setTextColor(TEXT); textSize = 16f; setPadding(0, dp(12), 0, 0)
                })
            }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        root.addView(busy, FrameLayout.LayoutParams(-1, -1))

        setContentView(root)
        OverlayService.onStateChanged = { runOnUiThread { refreshStatus() } }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus(); renderTiles(); renderEditor()
        val on = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        ((notifRow as? LinearLayout)?.getChildAt(1) as? MaterialSwitch)?.let { sw ->
            sw.setOnCheckedChangeListener(null); sw.isChecked = on
            sw.setOnCheckedChangeListener { _, _ -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }
    }

    override fun onStop() {
        super.onStop()
        if (OverlayService.instance?.editMode == true) OverlayService.instance?.setEdit(false)
        refreshStatus()
    }

    override fun onDestroy() {
        OverlayService.onStateChanged = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- actions

    private fun importImages(uris: List<Uri>) {
        val dir = Store.stickerDir(this)
        val pending = uris.toMutableList()
        busy.visibility = View.VISIBLE
        fun next() {
            if (pending.isEmpty()) { busy.visibility = View.GONE; applyChanges(); renderTiles(); renderEditor(); return }
            val uri = pending.removeAt(0)
            val count = Store.items(this).size
            val item = Item(kind = Kind.IMAGE, xFrac = (0.38f + 0.08f * (count % 5)), yDp = 1f, sizeDp = 28f)
            val src = File(dir, item.id + ".src")
            val ok = runCatching {
                contentResolver.openInputStream(uri)!!.use { i -> src.outputStream().use { i.copyTo(it) } }
            }.isSuccess
            if (!ok || ImageLoader.load(this, src, 64) == null) { toast("לא הצלחתי לקרוא תמונה"); next(); return }
            item.original = src.name
            item.file = src.name
            val isGif = contentResolver.getType(uri)?.contains("gif") == true
            if (isGif) { addItem(item); next(); return }
            val out = File(dir, item.id + ".png")
            Cutout.make(this, src, out, File(dir, item.id + ".b.png")) { done, err ->
                if (done) { item.file = out.name; item.cut = true } else err?.let { toast(it) }
                addItem(item); next()
            }
        }
        next()
    }

    private fun addItem(item: Item) {
        val list = Store.items(this); list += item; Store.save(this, list); selectedId = item.id
    }

    private fun setCut(item: Item, on: Boolean) {
        val dir = Store.stickerDir(this)
        val orig = item.original ?: return
        if (!on) {
            Store.update(this, item.id) { it.file = orig; it.cut = false }
            applyChanges(); renderTiles(); renderEditor(); return
        }
        busy.visibility = View.VISIBLE
        val out = File(dir, item.id + ".png")
        Cutout.make(this, File(dir, orig), out, File(dir, item.id + ".b.png")) { done, err ->
            busy.visibility = View.GONE
            if (done) Store.update(this, item.id) {
                it.cut = true; it.file = if (it.border) item.id + ".b.png" else out.name
            } else err?.let { toast(it) }
            applyChanges(); renderTiles(); renderEditor()
        }
    }

    private fun deleteFiles(item: Item) {
        Store.stickerDir(this).listFiles()?.filter { it.name.startsWith(item.id) }?.forEach { it.delete() }
    }

    private fun toggleEdit() {
        val s = OverlayService.instance ?: run { toast("קודם צריך להפעיל את ההרשאה"); return }
        s.setEdit(!s.editMode)
        refreshStatus()
        if (!s.editMode) renderEditor()
    }

    private fun applyChanges() { OverlayService.instance?.rebuild(); refreshStatus() }

    private fun refreshStatus() {
        val s = OverlayService.instance
        val (txt, col) = when {
            s == null -> "כבוי" to BAD
            !enabled -> "מוסתר" to MUTED
            s.hiddenByFullscreen -> "מסך מלא" to MUTED
            else -> "פעיל" to GOOD
        }
        statusPill.text = "● $txt"; statusPill.setTextColor(col)
        statusPill.background = round((col and 0x00FFFFFF) or 0x22000000, dp(20).toFloat())
        permCard.visibility = if (s == null) View.VISIBLE else View.GONE
        val editing = s?.editMode == true
        fab.text = if (editing) "✔  סיום" else "✋  הזזה באצבע"
        fab.background = round(if (editing) GOOD else ACCENT, dp(30).toFloat())
        fab.visibility = if (Store.items(this).isEmpty() && !editing) View.GONE else View.VISIBLE
        editHint.visibility = if (editing) View.VISIBLE else View.GONE
    }

    // ---------------------------------------------------------------- sticker tiles

    private fun renderTiles() {
        liveDrawables.forEach { ImageLoader.stop(it) }; liveDrawables.clear()
        tiles.removeAllViews()
        val items = Store.items(this)
        if (selectedId == null || items.none { it.id == selectedId }) selectedId = items.firstOrNull()?.id
        items.forEach { item ->
            val sel = item.id == selectedId
            val t = FrameLayout(this).apply {
                background = round(CARD, dp(20).toFloat(), if (sel) ACCENT else 0, dp(3))
                setPadding(dp(10), dp(10), dp(10), dp(10))
                setOnClickListener { selectedId = item.id; renderTiles(); renderEditor() }
            }
            t.addView(preview(item), FrameLayout.LayoutParams(-1, -1))
            tiles.addView(t, LinearLayout.LayoutParams(dp(86), dp(86)).apply { marginEnd = dp(10) })
        }
        tiles.addView(addTile("＋", "תמונה") {
            pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }, LinearLayout.LayoutParams(dp(86), dp(86)).apply { marginEnd = dp(10) })
        tiles.addView(addTile("🔋", "סוללה") {
            addItem(Item(kind = Kind.BATTERY, xFrac = 0.86f, yDp = 5f, sizeDp = 16f, anim = Anim.NONE))
            applyChanges(); renderTiles(); renderEditor()
        }, LinearLayout.LayoutParams(dp(86), dp(86)).apply { marginEnd = dp(10) })
        if (items.none { it.kind == Kind.CAMERA })
            tiles.addView(addTile("📷", "מסביב למצלמה") {
                pickCamera.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }, LinearLayout.LayoutParams(dp(86), dp(86)))
        refreshStatus()
    }

    private fun preview(item: Item): View = if (item.kind == Kind.BATTERY) {
        FrameLayout(this).apply {
            addView(BatteryView(this@MainActivity).apply { level = 64; fillColor = item.color; outlineColor = item.outline },
                FrameLayout.LayoutParams(dp(58), dp(25), Gravity.CENTER))
        }
    } else {
        val d = item.file?.let { ImageLoader.load(this, File(Store.stickerDir(this), it), 220) }
        d?.let { liveDrawables += it }
        ImageView(this).apply {
            setImageDrawable(d); scaleType = ImageView.ScaleType.FIT_CENTER; if (item.flip) scaleX = -1f
        }
    }

    private fun addTile(icon: String, label: String, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat(); setColor(0)
            setStroke(dp(2), 0xFF4A4D5C.toInt(), dp(6).toFloat(), dp(5).toFloat())
        }
        addView(TextView(this@MainActivity).apply { text = icon; textSize = 24f; setTextColor(ACCENT); gravity = Gravity.CENTER })
        addView(TextView(this@MainActivity).apply { text = label; textSize = 12f; setTextColor(MUTED); gravity = Gravity.CENTER })
        setOnClickListener { onClick() }
    }

    // ---------------------------------------------------------------- editor

    private fun renderEditor() {
        editorBox.removeAllViews()
        val item = Store.items(this).firstOrNull { it.id == selectedId }
        if (item == null) {
            editorBox.addView(card().apply {
                addView(TextView(this@MainActivity).apply {
                    text = "בחר תמונה מהגלריה — הרקע ייגזר אוטומטית והיא תהפוך למדבקה.\nהכי טוב: תמונה עם דמות אחת ברורה."
                    textSize = 15f; setTextColor(MUTED); gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10))
                })
            })
            return
        }
        val c = card()

        // title row
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(TextView(this).apply {
            text = when (item.kind) { Kind.BATTERY -> "סוללה"; Kind.CAMERA -> "תמונה מסביב למצלמה"; else -> "מדבקה" }
            textSize = 18f; setTextColor(TEXT); setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(pill("🗑  מחיקה", false, BAD) {
            val list = Store.items(this); list.removeAll { it.id == item.id }
            deleteFiles(item)
            Store.save(this, list); selectedId = null
            applyChanges(); renderTiles(); renderEditor()
        })
        c.addView(row)

        if (item.kind == Kind.CAMERA) {
            c.addView(TextView(this).apply {
                text = "התמונה מופיעה בתוך מסגרת שחורה מעוגלת סביב המצלמה הקדמית."
                textSize = 14f; setTextColor(MUTED); setPadding(0, dp(10), 0, dp(12))
            })
            c.addView(pill("🖼  החלפת תמונה", true) {
                pickCamera.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            })
            editorBox.addView(c)
            return
        }

        // size
        c.addView(label("גודל"))
        c.addView(slider(10f, 80f, item.sizeDp) { v -> Store.update(this, item.id) { it.sizeDp = v } })

        // fine position
        c.addView(label("כיוון עדין (או \"הזזה באצבע\" למטה)"))
        val pad = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun nudge(t: String, dx: Float, dy: Float) = pad.addView(pill(t, false) {
            Store.update(this, item.id) {
                it.xFrac = (it.xFrac + dx).coerceIn(0f, 1f); it.yDp = (it.yDp + dy).coerceIn(-10f, 80f)
            }
            applyChanges()
        }, LinearLayout.LayoutParams(dp(62), dp(46)).apply { marginEnd = dp(8) })
        nudge("▶", 0.01f, 0f); nudge("▲", 0f, -1f); nudge("▼", 0f, 1f); nudge("◀", -0.01f, 0f)
        c.addView(pad)

        // animation
        c.addView(label("אנימציה"))
        val anims = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val emoji = mapOf(Anim.NONE to "⏸", Anim.BOUNCE to "🦘", Anim.WIGGLE to "〰️", Anim.SWING to "🎐",
            Anim.PULSE to "💓", Anim.FLOAT to "🫧", Anim.SPIN to "🌀", Anim.PEEK to "👀")
        Anim.entries.forEach { a ->
            anims.addView(pill("${emoji[a]} ${a.label}", a == item.anim) {
                Store.update(this, item.id) { it.anim = a }; applyChanges(); renderEditor()
            }, LinearLayout.LayoutParams(-2, dp(42)).apply { marginEnd = dp(8) })
        }
        c.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(anims) })

        if (item.anim != Anim.NONE) {
            c.addView(label("מהירות"))
            c.addView(slider(0.3f, 3f, item.speed) { v -> Store.update(this, item.id) { it.speed = v } })
        }

        if (item.kind == Kind.IMAGE) {
            c.addView(divider())
            if (item.original?.endsWith(".src") == true)
                c.addView(toggleRow("גזירת רקע", item.cut) { setCut(item, it) })
            if (item.cut) c.addView(toggleRow("מסגרת לבנה", item.border) { on ->
                Store.update(this, item.id) { it.border = on; it.file = item.id + if (on) ".b.png" else ".png" }
                applyChanges(); renderTiles()
            })
            c.addView(toggleRow("היפוך מראה", item.flip) { on ->
                Store.update(this, item.id) { it.flip = on }; applyChanges(); renderTiles()
            })
        } else {
            c.addView(label("צבע"))
            c.addView(colorRow(listOf(0xFF3D8BFF, 0xFF3DDC84, 0xFFFFC23D, 0xFFFF7A45, 0xFFE84393, 0xFF9B59B6), item.color) { col ->
                Store.update(this, item.id) { it.color = col }; applyChanges(); renderTiles(); renderEditor()
            })
            c.addView(label("מסגרת וטקסט"))
            c.addView(colorRow(listOf(0xFFFFFFFF, 0xFF000000), item.outline) { col ->
                Store.update(this, item.id) { it.outline = col }; applyChanges(); renderTiles(); renderEditor()
            })
        }
        editorBox.addView(c)
    }

    // ---------------------------------------------------------------- permission

    private fun buildPermissionCard(): View = card().apply {
        background = round(0xFF2A1A16.toInt(), dp(22).toFloat(), 0xFF6B3322.toInt(), dp(1))
        addView(TextView(this@MainActivity).apply {
            text = "צעד אחד לפני שמתחילים"; textSize = 17f; setTextColor(TEXT); setTypeface(typeface, Typeface.BOLD)
        })
        addView(TextView(this@MainActivity).apply {
            text = "כדי לצייר על שורת הסטטוס צריך להפעיל לאפליקציה הרשאת נגישות.\n" +
                "נגישות ← אפליקציות שהורדו ← מדבקות סטטוס ← הפעלה.\n" +
                "אם האפשרות אפורה: פרטי האפליקציה ← ⋮ למעלה ← אפשר הגדרות מוגבלות."
            textSize = 14f; setTextColor(0xFFD8C4BC.toInt()); setPadding(0, dp(6), 0, dp(12))
        })
        val r = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        r.addView(pill("הפעלת הרשאה", true) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
        r.addView(pill("פרטי האפליקציה", false) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }, LinearLayout.LayoutParams(0, dp(46), 1f))
        addView(r)
    }

    // ---------------------------------------------------------------- ui kit

    private fun round(color: Int, r: Float, stroke: Int = 0, sw: Int = 0) = GradientDrawable().apply {
        cornerRadius = r; setColor(color); if (stroke != 0) setStroke(sw, stroke)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = round(CARD, dp(22).toFloat())
        setPadding(dp(18), dp(16), dp(18), dp(16))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
    }

    private fun sectionTitle(t: String) = TextView(this).apply {
        text = t; textSize = 15f; setTextColor(MUTED); setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(4), dp(18), dp(4), dp(8))
    }

    private fun label(t: String) = TextView(this).apply {
        text = t; textSize = 13f; setTextColor(MUTED); setPadding(0, dp(14), 0, dp(6))
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(0xFF2C2F3D.toInt())
        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(4) }
    }

    private fun pill(t: String, selected: Boolean, color: Int = ACCENT, onClick: () -> Unit) = TextView(this).apply {
        text = t; textSize = 14f; gravity = Gravity.CENTER
        setPadding(dp(16), 0, dp(16), 0); minHeight = dp(42)
        setTextColor(if (selected) 0xFFFFFFFF.toInt() else if (color == ACCENT) TEXT else color)
        background = if (selected) round(color, dp(21).toFloat()) else round(CARD2, dp(21).toFloat())
        setOnClickListener { onClick() }
    }

    private fun toggleRow(t: String, value: Boolean, onChange: (Boolean) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), 0, dp(6))
        addView(TextView(this@MainActivity).apply { text = t; textSize = 15f; setTextColor(TEXT) },
            LinearLayout.LayoutParams(0, -2, 1f))
        addView(MaterialSwitch(this@MainActivity).apply {
            isChecked = value; setOnCheckedChangeListener { _, on -> onChange(on) }
        })
    }

    private fun slider(from: Float, to: Float, value: Float, onDone: (Float) -> Unit) = Slider(this).apply {
        valueFrom = from; valueTo = to; this.value = value.coerceIn(from, to)
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        trackActiveTintList = ColorStateList.valueOf(ACCENT)
        trackInactiveTintList = ColorStateList.valueOf(0xFF2C2F3D.toInt())
        thumbTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
        haloTintList = ColorStateList.valueOf(0x33FF7A45)
        trackHeight = dp(6)
        thumbRadius = dp(11)
        labelBehavior = com.google.android.material.slider.LabelFormatter.LABEL_GONE
        addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}
            override fun onStopTrackingTouch(slider: Slider) { onDone(slider.value); applyChanges() }
        })
    }

    private fun colorRow(colors: List<Long>, current: Int, onPick: (Int) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        colors.forEach { cl ->
            val col = cl.toInt()
            addView(View(this@MainActivity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setColor(col)
                    setStroke(dp(if (col == current) 3 else 1), if (col == current) ACCENT else 0xFF4A4D5C.toInt())
                }
                setOnClickListener { onPick(col) }
            }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(10) })
        }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
}
