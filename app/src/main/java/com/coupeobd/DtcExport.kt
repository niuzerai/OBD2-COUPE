package com.coupeobd

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Rapport texte de la liste des défauts : partage (message, mail, Discord...) ou sauvegarde dans un fichier. */
object DtcExport {

    fun report(s: DtcSnapshot, only: DtcEntry? = null): String {
        val sb = StringBuilder()
        val date = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).format(Date(s.readAtMs))
        sb.append("VroumVroumScan - Défauts moteur\nLecture du ").append(date).append('\n')
        sb.append("Voyant moteur : ").append(when (s.mil) { true -> "allumé"; false -> "éteint"; null -> "inconnu" })
        sb.append(" · défauts annoncés : ").append(s.count ?: "?").append("\n\n")
        val list = if (only != null) listOf(only) else s.entries
        if (list.isEmpty()) sb.append("Aucun défaut détecté.\n")
        for (e in list) {
            sb.append(e.code).append(" — ").append(e.kind.label).append(" — gravité ").append(e.severity.label.lowercase())
                .append('\n').append("  ").append(e.description).append('\n')
        }
        val f = s.freeze
        if (f != null && only == null) {
            sb.append("\nDonnées figées").append(if (f.trigger != null) " (défaut ${f.trigger})" else "").append(" :\n")
            for (i in f.items) sb.append("  ").append(i.label).append(" : ").append(i.value).append(' ').append(i.unit).append('\n')
        }
        for (m in s.modes) if (m.state != ModeState.OK) sb.append("\nMode ").append(m.kind.mode).append(" (").append(m.kind.label.lowercase()).append(") : ").append(m.note)
        return sb.toString()
    }

    fun share(activity: Activity, text: String) {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "VroumVroumScan - Défauts moteur")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            activity.startActivity(Intent.createChooser(i, "Partager la liste des défauts"))
        } catch (e: Exception) {
            Toast.makeText(activity, "Aucune appli pour partager.", Toast.LENGTH_LONG).show()
        }
    }

    /** Sauvegarde le rapport (Téléchargements/VroumVroumScan, ou dossier de l'appli sur Android 8-9). Renvoie le nom du fichier ou null. */
    fun saveFile(context: Context, text: String): String? {
        val name = "defauts_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".txt"
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/VroumVroumScan")
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: return null
                context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) } ?: return null
            } else {
                val dir = CsvRecorder.legacyDir(context)
                dir.mkdirs()
                File(dir, name).writeText(text, Charsets.UTF_8)
            }
            name
        } catch (e: Exception) {
            null
        }
    }
}
