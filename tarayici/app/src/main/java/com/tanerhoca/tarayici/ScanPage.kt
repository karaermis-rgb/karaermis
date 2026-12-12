package com.tanerhoca.tarayici

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

enum class PageFilter(val label: String) {
    ORIGINAL("Orijinal"), GRAY("Gri"), BW("Siyah-beyaz"), WHITEBOARD("Beyaz tahta");

    companion object {
        fun of(key: String?) = when (key) {
            "gray" -> GRAY
            "bw" -> BW
            "whiteboard" -> WHITEBOARD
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

        /**
         * Açık kitap çekimini iki sayfaya böler. [aspect]: döndürülmüş görüntünün genişlik/yükseklik oranı.
         * Kitap yatık duruyorsa (sırt yatay, Adobe'deki gibi 1 üstte 2 altta) üst/alt yarılara bölünür ve
         * her yarı dik okunacak şekilde 90° sola çevrilir. Kitap dik duruyorsa sol/sağ yarılara bölünür.
         */
        fun splitBook(p: ScanPage, aspect: Float): List<ScanPage> {
            val c = p.corners
            fun pt(i: Int) = floatArrayOf(c[i * 2], c[i * 2 + 1])
            fun mid(a: FloatArray, b: FloatArray) = floatArrayOf((a[0] + b[0]) / 2, (a[1] + b[1]) / 2)
            fun quad(vararg q: FloatArray) = FloatArray(8) { q[it / 2][it % 2] }
            fun len(a: FloatArray, b: FloatArray) =
                kotlin.math.hypot((a[0] - b[0]) * aspect, a[1] - b[1])
            val tl = pt(0); val tr = pt(1); val br = pt(2); val bl = pt(3)
            val width = (len(tl, tr) + len(bl, br)) / 2
            val height = (len(tl, bl) + len(tr, br)) / 2

            fun make(q: FloatArray, turns: Int): ScanPage {
                var cc = q; var rot = p.rotation
                repeat(turns) { cc = rotateCorners90(cc); rot = (rot + 90) % 360 }
                return ScanPage(newId(), p.original, cc, rot, p.filter, p.enhance)
            }
            return if (height >= width) {
                val ml = mid(tl, bl); val mr = mid(tr, br)
                // 3 kez 90° sağa = 90° sola
                listOf(make(quad(tl, tr, mr, ml), 3), make(quad(ml, mr, br, bl), 3))
            } else {
                val mt = mid(tl, tr); val mb = mid(bl, br)
                listOf(make(quad(tl, mt, mb, bl), 0), make(quad(mt, tr, br, mb), 0))
            }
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
