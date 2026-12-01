package com.coupeobd

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CsvRecorder(private val context: Context) {
    private var writer: BufferedWriter? = null
    var fileName: String = ""
        private set
    var lines: Int = 0
        private set
    val isOpen: Boolean get() = writer != null

    fun open(columns: List<String>) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        fileName = "enregistrement_$stamp.csv"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "text/csv")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CoupeOBD")
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Impossible de créer le fichier")
        val os = context.contentResolver.openOutputStream(uri)
            ?: throw IllegalStateException("Impossible d'ouvrir le fichier")
        os.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
        writer = BufferedWriter(OutputStreamWriter(os, Charsets.UTF_8), 8192)
        lines = 0
        writeLine(listOf("heure") + columns)
    }

    fun writeRow(cells: List<String>) {
        writeLine(cells)
        lines++
    }

    fun close() {
        try {
            writer?.flush()
            writer?.close()
        } catch (_: Exception) {
        }
        writer = null
    }

    private fun writeLine(cells: List<String>) {
        val w = writer ?: return
        w.write(cells.joinToString(";"))
        w.write("\r\n")
        if (lines % 5 == 0) {
            w.flush()
        }
    }
}