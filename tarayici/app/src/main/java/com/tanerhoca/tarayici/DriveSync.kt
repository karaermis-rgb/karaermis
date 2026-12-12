package com.tanerhoca.tarayici

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Google Drive'a doğrudan yükleme (Drive REST v3).
 * Yalnızca "drive.file" izni istenir: uygulama sadece kendi oluşturduğu dosya ve klasörleri görür.
 * Dosyalar Drive'da <Belge Tarayıcı>/<sınıf>/ klasörüne gider.
 */
object DriveSync {
    private const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val API = "https://www.googleapis.com/drive/v3/files"
    private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
    private const val FOLDER_MIME = "application/vnd.google-apps.folder"

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** Ana ekran açıkken yükleme bitince listeyi yenilemek için. */
    @Volatile var listener: (() -> Unit)? = null

    class NeedsConsent : IOException("Drive izni gerekli: Ayarlar → Google Drive → \"Drive hesabını bağla\".")
    private class HttpError(val code: Int, msg: String) : IOException(msg)

    fun request(): AuthorizationRequest =
        AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    /** Arka planda (ana iş parçacığı dışında) erişim anahtarı alır; kullanıcı onayı gerekiyorsa hata verir. */
    private fun token(ctx: Context): String {
        val r = Tasks.await(Identity.getAuthorizationClient(ctx).authorize(request()), 30, TimeUnit.SECONDS)
        if (r.hasResolution()) throw NeedsConsent()
        return r.accessToken ?: throw IOException("Drive erişim anahtarı alınamadı.")
    }

    /** Kaydı kuyruğa ekler; bitince kayıt güncellenir ve kısa bir bildirim gösterilir. */
    fun enqueue(ctx: Context, recordId: String, quiet: Boolean = false) {
        val app = ctx.applicationContext
        exec.execute {
            val r = RecordStore.get(app, recordId) ?: return@execute
            val result = runCatching { withToken(app) { t -> uploadRecord(app, t, r) } }
            r.driveDone = result.isSuccess
            r.driveError = result.exceptionOrNull()?.let { it.localizedMessage ?: it.toString() }
            RecordStore.update(app, r)
            main.post {
                listener?.invoke()
                val msg = if (result.isSuccess) "Drive'a yüklendi: ${r.name}"
                else "Drive'a yüklenemedi: ${r.driveError}"
                if (!quiet || result.isFailure) Toast.makeText(app, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Bağlantıyı dener: kök klasörü bulur ya da oluşturur. Ana iş parçacığı dışında çağırın. */
    fun test(ctx: Context) {
        withToken(ctx) { t -> folderPath(ctx, t, listOf(Prefs.driveFolder(ctx))) }
    }

    /** 401 gelirse eski anahtarı silip bir kez daha dener. */
    private fun <T> withToken(ctx: Context, block: (String) -> T): T {
        val t = token(ctx)
        return try {
            block(t)
        } catch (e: HttpError) {
            if (e.code != 401) throw e
            runCatching { GoogleAuthUtil.clearToken(ctx, t) }
            block(token(ctx))
        }
    }

    private fun uploadRecord(ctx: Context, t: String, r: ScanRecord) {
        val folder = folderPath(ctx, t, listOf(Prefs.driveFolder(ctx), Prefs.folderName(r.cls)))
        val pdf = r.pdfUri ?: throw IOException("Bu kaydın PDF'i yok.")
        uploadFile(ctx, t, Uri.parse(pdf), "${r.name}.pdf", "application/pdf", folder)
        if (Prefs.driveImages(ctx)) {
            r.imageUris.forEachIndexed { i, u ->
                val suffix = r.suffixes.getOrElse(i) { "s%02d".format(i + 1) }
                uploadFile(ctx, t, Uri.parse(u), "${r.name}_$suffix.jpg", "image/jpeg", folder)
            }
        }
    }

    /** Klasör yolunu (gerekirse oluşturarak) bulur ve son klasörün kimliğini döndürür. */
    private fun folderPath(ctx: Context, t: String, names: List<String>): String {
        var parent: String? = null
        val path = StringBuilder()
        for (name in names) {
            path.append('/').append(name)
            val key = path.toString()
            val cached = Prefs.cachedFolderId(ctx, key)
            val id = cached?.takeIf { folderAlive(t, it) }
                ?: (findFolder(t, name, parent) ?: createFolder(t, name, parent))
            if (id != cached) Prefs.setCachedFolderId(ctx, key, id)
            parent = id
        }
        return parent!!
    }

    private fun folderAlive(t: String, id: String): Boolean = try {
        val o = JSONObject(http(t, "GET", "$API/$id?fields=id,trashed"))
        !o.optBoolean("trashed", false)
    } catch (e: HttpError) {
        if (e.code == 404) false else throw e
    }

    private fun findFolder(t: String, name: String, parent: String?): String? {
        val esc = name.replace("\\", "\\\\").replace("'", "\\'")
        val q = "name = '$esc' and mimeType = '$FOLDER_MIME' and trashed = false and " +
            "'${parent ?: "root"}' in parents"
        val res = JSONObject(http(t, "GET", "$API?fields=files(id)&spaces=drive&q=" + URLEncoder.encode(q, "UTF-8")))
        return res.optJSONArray("files")?.optJSONObject(0)?.optString("id")?.ifEmpty { null }
    }

    private fun createFolder(t: String, name: String, parent: String?): String {
        val body = JSONObject().put("name", name).put("mimeType", FOLDER_MIME)
        if (parent != null) body.put("parents", JSONArray().put(parent))
        return JSONObject(http(t, "POST", "$API?fields=id", body.toString())).getString("id")
    }

    /** Sürdürülebilir (resumable) yükleme: 5 MB'tan büyük PDF'ler için de çalışır. */
    private fun uploadFile(ctx: Context, t: String, uri: Uri, name: String, mime: String, parent: String) {
        val size = ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
            ?: throw IOException("$name telefonda bulunamadı.")
        val meta = JSONObject().put("name", name).put("parents", JSONArray().put(parent)).toString()

        val init = (URL("$UPLOAD?uploadType=resumable&fields=id").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Authorization", "Bearer $t")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("X-Upload-Content-Type", mime)
            if (size >= 0) setRequestProperty("X-Upload-Content-Length", size.toString())
        }
        val session = try {
            init.outputStream.use { it.write(meta.toByteArray()) }
            check(init)
            init.getHeaderField("Location") ?: throw IOException("Drive yükleme adresi vermedi.")
        } finally { init.disconnect() }

        val put = (URL(session).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            setRequestProperty("Content-Type", mime)
            if (size >= 0) setFixedLengthStreamingMode(size) else setChunkedStreamingMode(256 * 1024)
            connectTimeout = 30_000; readTimeout = 120_000
        }
        try {
            ctx.contentResolver.openInputStream(uri).use { input ->
                put.outputStream.use { requireNotNull(input) { "$name okunamadı" }.copyTo(it) }
            }
            check(put)
        } finally { put.disconnect() }
    }

    private fun http(t: String, method: String, url: String, json: String? = null): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            setRequestProperty("Authorization", "Bearer $t")
            connectTimeout = 30_000; readTimeout = 60_000
            if (json != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
        }
        try {
            if (json != null) c.outputStream.use { it.write(json.toByteArray()) }
            check(c)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    private fun check(c: HttpURLConnection) {
        val code = c.responseCode
        if (code in 200..299) return
        val body = runCatching { c.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty()
        val msg = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrNull()
        throw HttpError(code, when (code) {
            401 -> "Drive oturumu geçersiz (401)."
            403 -> "Drive erişimi reddedildi (403): ${msg ?: "Drive API açık mı?"}"
            else -> "Drive hatası $code: ${msg ?: body.take(200)}"
        })
    }
}
