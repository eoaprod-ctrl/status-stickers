package com.eoaprod.stickers

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class Kind { IMAGE, BATTERY }

enum class Anim(val label: String, val baseMs: Long) {
    NONE("ללא", 1000),
    BOUNCE("קפיצה", 700),
    WIGGLE("נענוע", 900),
    SWING("נדנדה", 1400),
    PULSE("פעימה", 1200),
    FLOAT("ריחוף", 2600),
    SPIN("סיבוב", 2200),
    PEEK("הצצה", 3000),
}

class Item(
    val id: String = UUID.randomUUID().toString(),
    var kind: Kind = Kind.IMAGE,
    var file: String? = null,
    var xFrac: Float = 0.5f,   // horizontal center, fraction of screen width
    var yDp: Float = 2f,       // top offset from the top of the screen
    var sizeDp: Float = 26f,   // height
    var anim: Anim = Anim.BOUNCE,
    var speed: Float = 1f,
    var flip: Boolean = false,
    var color: Int = 0xFF3D8BFF.toInt(),
    var outline: Int = 0xFFFFFFFF.toInt(),
    var original: String? = null, // untouched copy of the picked image
    var cut: Boolean = false,      // background removed
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("kind", kind.name).put("file", file ?: "")
        .put("x", xFrac.toDouble()).put("y", yDp.toDouble()).put("size", sizeDp.toDouble())
        .put("anim", anim.name).put("speed", speed.toDouble()).put("flip", flip)
        .put("color", color).put("outline", outline)
        .put("original", original ?: "").put("cut", cut)

    companion object {
        fun fromJson(o: JSONObject) = Item(
            id = o.optString("id", UUID.randomUUID().toString()),
            kind = runCatching { Kind.valueOf(o.optString("kind")) }.getOrDefault(Kind.IMAGE),
            file = o.optString("file").ifEmpty { null },
            xFrac = o.optDouble("x", 0.5).toFloat(),
            yDp = o.optDouble("y", 2.0).toFloat(),
            sizeDp = o.optDouble("size", 26.0).toFloat(),
            anim = runCatching { Anim.valueOf(o.optString("anim")) }.getOrDefault(Anim.BOUNCE),
            speed = o.optDouble("speed", 1.0).toFloat(),
            flip = o.optBoolean("flip", false),
            color = o.optInt("color", 0xFF3D8BFF.toInt()),
            outline = o.optInt("outline", 0xFFFFFFFF.toInt()),
            original = o.optString("original").ifEmpty { null },
            cut = o.optBoolean("cut", false),
        )
    }
}

object Store {
    private const val P = "stickers"

    private fun prefs(c: Context) = c.getSharedPreferences(P, Context.MODE_PRIVATE)

    fun items(c: Context): MutableList<Item> {
        val raw = prefs(c).getString("items", "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        return MutableList(arr.length()) { Item.fromJson(arr.getJSONObject(it)) }
    }

    fun save(c: Context, list: List<Item>) {
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        prefs(c).edit().putString("items", arr.toString()).apply()
    }

    fun update(c: Context, id: String, block: (Item) -> Unit) {
        val list = items(c); list.firstOrNull { it.id == id }?.let(block); save(c, list)
    }

    var Context.enabled: Boolean
        get() = prefs(this).getBoolean("enabled", true)
        set(v) = prefs(this).edit().putBoolean("enabled", v).apply()

    var Context.hideFullscreen: Boolean
        get() = prefs(this).getBoolean("hideFullscreen", true)
        set(v) = prefs(this).edit().putBoolean("hideFullscreen", v).apply()

    var Context.hideLandscape: Boolean
        get() = prefs(this).getBoolean("hideLandscape", true)
        set(v) = prefs(this).edit().putBoolean("hideLandscape", v).apply()

    fun stickerDir(c: Context) = File(c.filesDir, "stickers").apply { mkdirs() }
}
