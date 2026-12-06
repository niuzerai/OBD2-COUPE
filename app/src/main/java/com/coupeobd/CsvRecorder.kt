package com.coupeobd

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Écrit un CSV (séparateur ";", virgule décimale, UTF-8 avec BOM : s'ouvre en colonnes dans Excel et LibreOffice).
 * Android 10 et plus : dossier Téléchargements/VroumVroumScan, aucune permission.
 * Android 8 et 9 (beaucoup d'autoradios) : dossier de l'appli, aucune permission non plus.
 * Chaque ligne est sauvegardée immédiatement (flush).
 */
class CsvRecorder(private val context: Context) {
    private var writer: BufferedWriter? = null
    var fileName: String = ""
        private set
    var lines: Int = 0
        private set
    val isOpen: Boolean get() = writer != null

    companion object {
        fun folderLabel(): String =
            if (Build.VERSION.SDK_INT >= 29) "Téléchargements/VroumVroumScan"
            else "Android/data/com.coupeobd/files/VroumVroumScan"

        fun legacyDir(context: Context): File =
            File(context.getExternalFilesDir(null) ?: context.filesDir, "VroumVroumScan")
    }

    fun open(columns: List<String>) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        fileName = "enregistrement_$stamp.csv"
        val os = if (Build.VERSION.SDK_INT >= 29) openMediaStore() else openFile()
        os.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())) // BOM UTF-8
        writer = BufferedWriter(OutputStreamWriter(os, Charsets.UTF_8))
        lines = 0
        writeLine(listOf("heure") + columns)
    }

    @RequiresApi(29)
    private fun openMediaStore(): OutputStream {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "text/csv")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/VroumVroumScan")
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Impossible de créer le fichier")
        return context.contentResolver.openOutputStream(uri)
            ?: throw IllegalStateException("Impossible d'ouvrir le fichier")
    }

    private fun openFile(): OutputStream {
        val dir = legacyDir(context)
        dir.mkdirs()
        return FileOutputStream(File(dir, fileName))
    }

    /** cells = heure + une valeur par colonne */
    fun writeRow(cells: List<String>) {
        writeLine(cells)
        lines++
    }

    fun close() {
        try {
            writer?.close()
        } catch (e: Exception) {
            // rien à faire : le fichier est déjà sauvegardé ligne par ligne
        }
        writer = null
    }

    private fun writeLine(cells: List<String>) {
        val w = writer ?: return
        w.write(cells.joinToString(";"))
        w.write("\r\n")
        w.flush()
    }
}
