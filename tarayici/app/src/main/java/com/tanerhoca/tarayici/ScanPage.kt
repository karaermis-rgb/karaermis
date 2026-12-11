package com.tanerhoca.tarayici

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

enum class PageFilter(val label: String) {
    ORIGINAL("Orijinal"), GRAY("Gri"), BW("Siyah-beyaz");

    companion object {
        fun of(key: String?) = when (key) {
            "gray" -> GRAY
            "bw" -> BW
            else -> ORIGINAL
        }
    }
}

/**
 * Oturumdaki bir sayfa. Orijinal fotoğraf hiç değiştirilmez; kırpma, döndürme, filtre ve
 * iyileştirme her gösterimde/kayıtta yeniden uygulanır. Böylece kırpma sonradan genişletilebilir.
 */
class ScanPage(
    val id: Long,
    val original: String,
    /** Normalize köşeler (0..1), döndürülmüş görüntüye göre: sol-üst, sağ-üst, sağ-alt, sol-alt. */
    var corners: FloatArray,
    var rotation: Int,
    var filter: PageFilter,
    var enhance: Boolean
) {
    /** Her düzenlemede artar; önbellekteki eski önizlemeleri geçersiz kılar. */
    var version = 0

    fun key(kind: String) = "${id}_${version}_$kind"

    fun isFullFrame() = corners.indices.all { abs(corners[it] - FULL[it]) < 0.002f }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("original", original); put("rotation", rotation)
        put("filter", filter.name); put("enhance", enhance); put("version", version)
        put("corners", JSONArray().apply { corners.forEach { put(it.toDouble()) } })
    }

    companion object {
        val FULL = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)

        private var counter = System.nanoTime()
        fun newId(): Long = synchronized(this) { ++counter }

        fun fromJson(o: JSONObject): ScanPage {
            val c = o.getJSONArray("corners")
            return ScanPage(
                id = o.getLong("id"),
                original = o.getString("original"),
                corners = FloatArray(8) { c.getDouble(it).toFloat() },
                rotation = o.optInt("rotation", 0),
                filter = runCatching { PageFilter.valueOf(o.getString("filter")) }.getOrDefault(PageFilter.ORIGINAL),
                enhance = o.optBoolean("enhance", false)
            ).also { it.version = o.optInt("version", 0) }
        }

        fun listToJson(pages: List<ScanPage>): String =
            JSONArray().apply { pages.forEach { put(it.toJson()) } }.toString()

        fun listFromJson(s: String?): MutableList<ScanPage> {
            if (s.isNullOrEmpty()) return mutableListOf()
            val a = JSONArray(s)
            return MutableList(a.length()) { fromJson(a.getJSONObject(it)) }
        }

        /** Köşeleri görüntüyle birlikte 90° saat yönünde döndürür. */
        fun rotateCorners90(c: FloatArray): FloatArray {
            fun rx(i: Int) = 1f - c[i * 2 + 1]
            fun ry(i: Int) = c[i * 2]
            // Eski sol-alt yeni sol-üst olur.
            val order = intArrayOf(3, 0, 1, 2)
            return FloatArray(8).also { out ->
                order.forEachIndexed { n, old -> out[n * 2] = rx(old); out[n * 2 + 1] = ry(old) }
            }
        }
    }
}
