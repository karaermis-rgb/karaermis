package com.tanerhoca.tarayici

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.OutputStream

/** Telefonun ortak klasörlerine (İndirilenler / Resimler) yazma, adlandırma, taşıma ve silme. */
object MediaSaver {
    fun pdfPath(cls: String) = "${Environment.DIRECTORY_DOWNLOADS}/Tarayici/${Prefs.folderName(cls)}"
    fun imagePath(cls: String) = "${Environment.DIRECTORY_PICTURES}/Tarayici/${Prefs.folderName(cls)}"

    fun insert(ctx: Context, name: String, mime: String, cls: String, writer: (OutputStream) -> Unit): Uri {
        val isImage = mime.startsWith("image/")
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (isImage) imagePath(cls) else pdfPath(cls))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (isImage)
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

        val resolver = ctx.contentResolver
        val uri = resolver.insert(collection, values) ?: throw IllegalStateException("$name oluşturulamadı")
        try {
            resolver.openOutputStream(uri).use { out ->
                requireNotNull(out) { "$name yazılamadı" }
                writer(out)
            }
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    fun rename(ctx: Context, uri: Uri, newName: String): Boolean = runCatching {
        val v = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
        ctx.contentResolver.update(uri, v, null, null) > 0
    }.getOrDefault(false)

    fun move(ctx: Context, uri: Uri, relativePath: String): Boolean = runCatching {
        val v = ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath) }
        ctx.contentResolver.update(uri, v, null, null) > 0
    }.getOrDefault(false)

    /** Silinemeyen (ör. uygulama yeniden kurulduğu için sahipliği kalmamış) dosyaları döndürür. */
    fun delete(ctx: Context, uris: List<Uri>): List<Uri> = uris.filter { uri ->
        runCatching { ctx.contentResolver.delete(uri, null, null) }
            .fold(onSuccess = { false }, onFailure = { it is SecurityException })
    }

    fun exists(ctx: Context, uri: Uri): Boolean = runCatching {
        ctx.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
    }.getOrDefault(false)
}
