package com.notia.mobile.sys

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Scanned PDFs are kept in the phone's Documents/Notia folder by default, where the file manager and other apps can find them. */
object ScanStore {
    const val FOLDER = "Notia"

    /** Copies [src] into Documents/Notia. Blocking. Returns the folder shown to the user, or null when it could not be saved. */
    fun save(ctx: Context, src: File): String? = try {
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, src.name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/" + FOLDER)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Files.getContentUri("external"), cv) ?: throw java.io.IOException("insert")
            try {
                ctx.contentResolver.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
                ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) { ctx.contentResolver.delete(uri, null, null); throw e }
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), FOLDER)
            if (!dir.exists() && !dir.mkdirs()) throw java.io.IOException("mkdir")
            val out = File(dir, src.name)
            src.copyTo(out, true)
            android.media.MediaScannerConnection.scanFile(ctx, arrayOf(out.path), arrayOf("application/pdf"), null)
        }
        "Documents/$FOLDER"
    } catch (e: Exception) { null }
}
