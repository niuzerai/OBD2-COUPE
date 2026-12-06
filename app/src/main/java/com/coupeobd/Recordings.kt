package com.coupeobd

import android.app.Activity
import android.content.ClipData
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Recording(val uri: Uri, val name: String, val size: Long, val dateMs: Long, val file: File? = null) {
    val label: String
        get() {
            val d = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).format(Date(dateMs))
            return "$name\n$d  ·  ${size / 1024} Ko"
        }
}

/** Liste, ouvre, partage et supprime les CSV enregistrés par l'appli. */
object Recordings {

    fun list(context: Context): List<Recording> =
        if (Build.VERSION.SDK_INT >= 29) listMediaStore(context) else listFiles(context)

    private fun listFiles(context: Context): List<Recording> {
        val files = CsvRecorder.legacyDir(context).listFiles { f -> f.name.endsWith(".csv") } ?: return emptyList()
        return files.sortedByDescending { it.lastModified() }.map {
            Recording(FileProvider.getUriForFile(context, context.packageName + ".fileprovider", it),
                it.name, it.length(), it.lastModified(), it)
        }
    }

    private fun listMediaStore(context: Context): List<Recording> {
        val result = ArrayList<Recording>()
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.DATE_ADDED
        )
        val selection =
            "(${MediaStore.Downloads.RELATIVE_PATH} LIKE ? OR ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?) AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ?"
        val args = arrayOf(
            Environment.DIRECTORY_DOWNLOADS + "/VroumVroumScan%",
            Environment.DIRECTORY_DOWNLOADS + "/CoupeOBD%", // anciens enregistrements
            "%.csv"
        )
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, selection, args,
            "${MediaStore.Downloads.DATE_ADDED} DESC"
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Downloads._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
            val iSize = c.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
            val iDate = c.getColumnIndexOrThrow(MediaStore.Downloads.DATE_ADDED)
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(iId))
                result.add(Recording(uri, c.getString(iName) ?: "?", c.getLong(iSize), c.getLong(iDate) * 1000))
            }
        }
        return result
    }

    /** Ouvre le CSV avec l'appli de ton choix (Excel, Sheets, LibreOffice...). */
    fun open(activity: Activity, r: Recording) {
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(r.uri, "text/csv")
            clipData = ClipData.newRawUri("", r.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            activity.startActivity(Intent.createChooser(i, "Ouvrir avec"))
        } catch (e: Exception) {
            Toast.makeText(
                activity, "Aucune appli pour ouvrir un CSV (installe Excel, Sheets ou LibreOffice).",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    /** Partage le CSV (messagerie, Drive, mail, Bluetooth...). */
    fun share(activity: Activity, r: Recording) {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, r.uri)
            putExtra(Intent.EXTRA_SUBJECT, r.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            activity.startActivity(Intent.createChooser(i, "Partager"))
        } catch (e: Exception) {
            Toast.makeText(activity, "Aucune appli pour partager.", Toast.LENGTH_LONG).show()
        }
    }

    fun delete(context: Context, r: Recording): Boolean =
        try {
            val f = r.file
            if (f != null) f.delete() else context.contentResolver.delete(r.uri, null, null) > 0
        } catch (e: Exception) {
            false
        }
}
