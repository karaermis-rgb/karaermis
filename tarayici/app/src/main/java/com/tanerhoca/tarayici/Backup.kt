package com.tanerhoca.tarayici

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Tüm taramaları (PDF + JPEG + küçük resim) ve ayarları tek ZIP dosyasına yedekler / geri yükler.
 * ZIP'in ilk girdisi backup.json'dur; dosyalar files/<kayıt-id>/<ad> altında durur.
 */
object Backup {
    private const val MANIFEST = "backup.json"
    /** Cihaza özgü ya da geçici ayarlar yedeğe girmez. */
    private fun skipPref(k: String) = k == "drive_connected" || k.startsWith("drive_fid_") || k == "last_method"

    class Result(val records: Int, val files: Int, val missing: Int, val skipped: Int)

    fun write(ctx: Context, target: Uri): Result {
        val records = RecordStore.load(ctx)
        val resolver = ctx.contentResolver
        var files = 0; var missing = 0

        // Önce hangi dosyanın ZIP'te nereye gideceğini belirle.
        class Item(val entry: String, val uri: Uri)
        val items = mutableListOf<Item>()
        val recArr = JSONArray()
        records.forEach { r ->
            val o = r.toJson()
            r.pdfUri?.let {
                val e = "files/${r.id}/${r.name}.pdf"
                items += Item(e, Uri.parse(it)); o.put("pdfEntry", e)
            }
            val imgs = JSONArray()
            r.imageUris.forEachIndexed { i, u ->
                val suffix = r.suffixes.getOrElse(i) { "s%02d".format(i + 1) }
                val e = "files/${r.id}/${r.name}_$suffix.jpg"
                items += Item(e, Uri.parse(u)); imgs.put(e)
            }
            o.put("imageEntries", imgs)
            recArr.put(o)
        }

        val prefs = JSONObject()
        Prefs.p(ctx).all.forEach { (k, v) ->
            if (skipPref(k)) return@forEach
            when (v) {
                is String -> prefs.put(k, JSONObject().put("t", "s").put("v", v))
                is Boolean -> prefs.put(k, JSONObject().put("t", "b").put("v", v))
                is Int -> prefs.put(k, JSONObject().put("t", "i").put("v", v))
            }
        }
        val manifest = JSONObject()
            .put("app", "BelgeTarayici").put("version", 1)
            .put("created", System.currentTimeMillis())
            .put("records", recArr).put("prefs", prefs)

        resolver.openOutputStream(target, "wt").use { raw ->
            ZipOutputStream(requireNotNull(raw) { "Yedek dosyası açılamadı" }.buffered()).use { zip ->
                zip.setLevel(1) // JPEG/PDF zaten sıkıştırılmış; hız öncelikli
                zip.putNextEntry(ZipEntry(MANIFEST))
                zip.write(manifest.toString().toByteArray())
                zip.closeEntry()
                for (it in items) {
                    val input = runCatching { resolver.openInputStream(it.uri) }.getOrNull()
                    if (input == null) { missing++; continue }
                    input.use { inp ->
                        zip.putNextEntry(ZipEntry(it.entry)); inp.copyTo(zip); zip.closeEntry()
                    }
                    files++
                }
                records.forEach { r ->
                    val tf = RecordStore.thumbFile(ctx, r.id)
                    if (tf.exists()) {
                        zip.putNextEntry(ZipEntry("thumbs/${r.id}.jpg")); tf.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
                    }
                }
            }
        }
        return Result(records.size, files, missing, 0)
    }

    fun restore(ctx: Context, source: Uri): Result {
        val existing = RecordStore.load(ctx).map { it.id }.toSet()
        var manifest: JSONObject? = null
        // entry -> (kayıt id, pdf mi, resim sırası)
        val wanted = HashMap<String, Triple<String, Boolean, Int>>()
        val recJson = LinkedHashMap<String, JSONObject>()
        val pdfUris = HashMap<String, String>()
        val imgUris = HashMap<String, MutableMap<Int, String>>()
        var files = 0; var skipped = 0

        ctx.contentResolver.openInputStream(source).use { raw ->
            ZipInputStream(requireNotNull(raw) { "Yedek dosyası açılamadı" }.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name
                    if (name.contains("..")) continue
                    if (name == MANIFEST) {
                        val m = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                        if (m.optString("app") != "BelgeTarayici") throw IOException("Bu dosya Belge Tarayıcı yedeği değil.")
                        manifest = m
                        val arr = m.getJSONArray("records")
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            val id = o.getString("id")
                            if (id in existing) { skipped++; continue }
                            recJson[id] = o
                            o.optString("pdfEntry").takeIf { it.isNotEmpty() }?.let { wanted[it] = Triple(id, true, 0) }
                            o.optJSONArray("imageEntries")?.let { a ->
                                for (j in 0 until a.length()) wanted[a.getString(j)] = Triple(id, false, j)
                            }
                        }
                        continue
                    }
                    if (manifest == null) throw IOException("Yedek dosyası bozuk (backup.json başta değil).")
                    if (name.startsWith("thumbs/")) {
                        val id = name.removePrefix("thumbs/").removeSuffix(".jpg")
                        if (id in recJson) RecordStore.thumbFile(ctx, id).outputStream().use { zip.copyTo(it) }
                        continue
                    }
                    val w = wanted[name] ?: continue
                    val o = recJson[w.first] ?: continue
                    val cls = o.optString("cls", Prefs.OTHER_CLASS)
                    val display = File(name).name
                    val uri = MediaSaver.insert(ctx, display, if (w.second) "application/pdf" else "image/jpeg", cls) {
                        zip.copyTo(it)
                    }
                    if (w.second) pdfUris[w.first] = uri.toString()
                    else imgUris.getOrPut(w.first) { sortedMapOf() }[w.third] = uri.toString()
                    files++
                }
            }
        }
        val m = manifest ?: throw IOException("Yedek dosyasında backup.json yok.")

        // Ayarlar (sınıf listesi, kalite vb.)
        val prefs = m.optJSONObject("prefs")
        if (prefs != null) {
            val ed = Prefs.p(ctx).edit()
            prefs.keys().forEach { k ->
                if (skipPref(k)) return@forEach
                val o = prefs.getJSONObject(k)
                when (o.getString("t")) {
                    "s" -> ed.putString(k, o.getString("v"))
                    "b" -> ed.putBoolean(k, o.getBoolean("v"))
                    "i" -> ed.putInt(k, o.getInt("v"))
                }
            }
            ed.apply()
        }

        val restored = recJson.map { (id, o) ->
            o.put("pdfUri", pdfUris[id] ?: "")
            val imgs = imgUris[id] ?: emptyMap()
            val oldSuffixes = o.optJSONArray("suffixes")
            o.put("imageUris", JSONArray(imgs.values.toList()))
            // Eksik resim varsa ekleri de aynı sıraya indir.
            o.put("suffixes", JSONArray(imgs.keys.map { oldSuffixes?.optString(it) ?: "s%02d".format(it + 1) }))
            o.put("pageCount", o.optInt("pageCount", imgs.size))
            // Yeni telefonda Drive'a yeniden yüklenmesi gerekmez; durum korunur.
            ScanRecord.fromJson(o)
        }
        if (restored.isNotEmpty()) RecordStore.save(ctx, RecordStore.load(ctx) + restored)
        return Result(restored.size, files, 0, skipped)
    }
}
