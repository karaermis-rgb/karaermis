package com.tanerhoca.tarayici

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Kaydedilmiş bir tarama. Dosyalar telefonun ortak klasörlerinde, bu kayıt uygulamanın içindedir. */
data class ScanRecord(
    val id: String,
    var name: String,
    var cls: String,
    val profile: Profile,
    val createdAt: Long,
    val pageCount: Int,
    val pdfUri: String?,
    val imageUris: List<String>,
    val suffixes: List<String>,
    /** Drive'a yüklendi mi. */
    var driveDone: Boolean = false,
    /** Son Drive yükleme hatası; null = hata yok. */
    var driveError: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("cls", cls); put("profile", profile.name)
        put("createdAt", createdAt); put("pageCount", pageCount); put("pdfUri", pdfUri ?: "")
        put("imageUris", JSONArray(imageUris)); put("suffixes", JSONArray(suffixes))
        put("driveDone", driveDone); put("driveError", driveError ?: "")
    }

    companion object {
        fun fromJson(o: JSONObject): ScanRecord {
            fun list(key: String): List<String> {
                val a = o.optJSONArray(key) ?: return emptyList()
                return List(a.length()) { a.getString(it) }
            }
            return ScanRecord(
                id = o.getString("id"),
                name = o.getString("name"),
                cls = o.optString("cls", Prefs.OTHER_CLASS),
                profile = runCatching { Profile.valueOf(o.getString("profile")) }.getOrDefault(Profile.MULTI),
                createdAt = o.getLong("createdAt"),
                pageCount = o.getInt("pageCount"),
                pdfUri = o.optString("pdfUri").ifEmpty { null },
                imageUris = list("imageUris"),
                suffixes = list("suffixes"),
                driveDone = o.optBoolean("driveDone", false),
                driveError = o.optString("driveError").ifEmpty { null }
            )
        }
    }
}

object RecordStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "records.json")

    fun thumbFile(ctx: Context, id: String): File =
        File(ctx.filesDir, "thumbs").apply { mkdirs() }.let { File(it, "$id.jpg") }

    @Synchronized
    fun load(ctx: Context): MutableList<ScanRecord> {
        val f = file(ctx)
        if (!f.exists()) return mutableListOf()
        return runCatching {
            val a = JSONArray(f.readText())
            MutableList(a.length()) { ScanRecord.fromJson(a.getJSONObject(it)) }
        }.getOrDefault(mutableListOf())
            .sortedByDescending { it.createdAt }.toMutableList()
    }

    @Synchronized
    fun save(ctx: Context, list: List<ScanRecord>) {
        val a = JSONArray()
        list.forEach { a.put(it.toJson()) }
        val tmp = File(ctx.filesDir, "records.json.tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(file(ctx))
    }

    fun add(ctx: Context, r: ScanRecord) = save(ctx, load(ctx).apply { add(0, r) })

    fun get(ctx: Context, id: String) = load(ctx).firstOrNull { it.id == id }

    fun update(ctx: Context, r: ScanRecord) =
        save(ctx, load(ctx).map { if (it.id == r.id) r else it })

    fun remove(ctx: Context, id: String) {
        save(ctx, load(ctx).filterNot { it.id == id })
        thumbFile(ctx, id).delete()
    }
}
