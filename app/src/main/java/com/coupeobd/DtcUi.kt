package com.coupeobd

import android.content.DialogInterface
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Écran "Défauts moteur". Utilise le thème et les composants existants (Pal, label, button, box, MaxWidthLayout).
 * Portrait : en-tête, bouton Lire, liste, puis Exporter / Effacer (danger) en bas, séparés.
 * Paysage  : panneau de commandes à gauche, liste des défauts à droite.
 */
class DtcUi(private val act: AppCompatActivity, private val goConnect: () -> Unit) {

    private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    private fun vp(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = act.dp(top); bottomMargin = act.dp(bottom) }

    private fun hw(weight: Float, left: Int = 0) =
        LinearLayout.LayoutParams(0, WRAP, weight).apply { leftMargin = act.dp(left) }

    private lateinit var milTitle: TextView
    private lateinit var milSub: TextView
    private lateinit var milTime: TextView
    private lateinit var progressRow: LinearLayout
    private lateinit var progressText: TextView
    private lateinit var list: LinearLayout
    private lateinit var readBtn: Button
    private lateinit var exportBtn: Button
    private lateinit var clearBtn: Button
    private var renderKey = ""

    fun build(): View {
        val c = act
        val land = c.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        // --- en-tête : état du voyant + nombre de défauts
        milTitle = c.label("", 22f, Pal.dim, true)
        milSub = c.label("", 16f)
        milTime = c.label("", 13f, Pal.dim)
        val header = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = c.box()
            setPadding(c.dp(16), c.dp(14), c.dp(16), c.dp(14))
            addView(milTitle)
            addView(milSub, vp(top = 4))
            addView(milTime, vp(top = 2))
        }

        // --- indicateur de chargement
        progressText = c.label("", 15f, Pal.cyan, true)
        val bar = ProgressBar(c).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Pal.cyan)
        }
        progressRow = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(bar, LinearLayout.LayoutParams(c.dp(28), c.dp(28)))
            addView(progressText, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = c.dp(12) })
        }

        // --- actions (zones tactiles >= 48 dp via button())
        readBtn = c.button("Lire les défauts", Pal.cyan, selected = true) { onRead() }
        exportBtn = c.button("Exporter / partager", Pal.violet) { onExport() }
        clearBtn = c.button("Effacer les défauts", Pal.bad, selected = true) { onClear() }   // style danger : plein, rouge

        list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(c).apply { addView(list, LinearLayout.LayoutParams(MATCH, WRAP)) }

        if (land) {
            val left = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            left.addView(header, vp(bottom = 10))
            left.addView(progressRow, vp(bottom = 10))
            left.addView(readBtn, vp(bottom = 10))
            left.addView(exportBtn, vp(bottom = 10))
            left.addView(View(c), LinearLayout.LayoutParams(MATCH, 0, 1f))   // espace : le bouton danger reste à part
            left.addView(clearBtn, vp(top = 16))
            val leftScroll = ScrollView(c).apply { isFillViewport = true; addView(left) }
            return LinearLayout(c).apply {
                addView(leftScroll, LinearLayout.LayoutParams(0, MATCH, 0.42f))
                addView(scroll, LinearLayout.LayoutParams(0, MATCH, 0.58f).apply { leftMargin = c.dp(16) })
            }
        }

        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        col.addView(header, vp(bottom = 10))
        col.addView(progressRow, vp(bottom = 10))
        col.addView(readBtn, vp(bottom = 10))
        col.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        col.addView(View(c).apply { setBackgroundColor(Pal.edge) }, LinearLayout.LayoutParams(MATCH, 1).apply {
            topMargin = c.dp(10); bottomMargin = c.dp(10)
        })
        val actions = LinearLayout(c)
        actions.addView(exportBtn, hw(1f))
        actions.addView(clearBtn, hw(1f, 24))     // écart large : on n'efface pas par erreur
        col.addView(actions, vp())
        return MaxWidthLayout(c, 640).apply { addView(col, FrameLayout.LayoutParams(MATCH, MATCH)) }
    }

    fun tick() {
        DtcState.watchdog()
        val s = AppState.session
        val connected = s != null && s.link == Link.CONNECTED
        val snap = DtcState.snapshot
        val busy = DtcState.busy
        progressRow.visibility = if (busy) View.VISIBLE else View.GONE
        progressText.text = DtcState.busyText
        enable(readBtn, connected && !busy)
        enable(exportBtn, snap != null && !busy)
        enable(clearBtn, connected && snap != null && !busy)   // désactivé tant qu'aucune lecture n'a été faite
        val key = "${System.identityHashCode(snap)}|${DtcState.error}|$busy|${System.identityHashCode(DtcState.outcome)}|$connected"
        if (key != renderKey) {
            renderKey = key
            render(snap, connected)
        }
    }

    private fun enable(b: Button, on: Boolean) {
        b.isEnabled = on
        b.alpha = if (on) 1f else 0.45f
    }

    // ------------------------------------------------------------------ actions
    private fun onRead() {
        DtcController.read(AppState.session)
        renderKey = ""
    }

    private fun onExport() {
        val snap = DtcState.snapshot ?: return
        DtcExport.share(act, DtcExport.report(snap))
        DtcState.exported = true
    }

    private fun onClear() {
        val snap = DtcState.snapshot ?: return
        val msg = "Cette action :\n\n" +
            "• efface les codes mémorisés et en attente ;\n" +
            "• remet à zéro les moniteurs de préparation (il faudra quelques cycles de conduite avant un contrôle technique) ;\n" +
            "• peut supprimer les données figées (freeze frame) ;\n" +
            "• ne répare PAS la panne : le voyant se rallumera si elle est toujours là ;\n" +
            "• ne supprime pas les codes permanents.\n\n" +
            "Conseil : contact mis, moteur coupé.\n\n" +
            (if (DtcState.exported) "✓ La liste a déjà été exportée." else "Tu peux d'abord exporter la liste.")
        val d = AlertDialog.Builder(act)
            .setTitle("Effacer les défauts ?")
            .setMessage(msg)
            .setPositiveButton("Effacer") { _, _ -> doClear(snap) }
            .setNeutralButton("Exporter d'abord") { _, _ -> onExport() }
            .setNegativeButton("Annuler", null)
            .create()
        d.show()
        d.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(Pal.bad)
    }

    private fun doClear(snap: DtcSnapshot) {
        // sauvegarde automatique de la liste avant l'effacement
        val saved = DtcExport.saveFile(act, DtcExport.report(snap))
        DtcController.clear(AppState.session, saved?.let { "${CsvRecorder.folderLabel()}/$it" })
        renderKey = ""
    }

    // ------------------------------------------------------------------ affichage
    private fun sevColor(s: Severity) = when (s) {
        Severity.HIGH -> Pal.bad
        Severity.MEDIUM -> Pal.warn
        Severity.LOW -> Pal.cyan
    }

    private fun render(snap: DtcSnapshot?, connected: Boolean) {
        if (snap == null) {
            milTitle.text = "Voyant moteur : —"
            milTitle.setTextColor(Pal.dim)
            milSub.text = "Aucune lecture effectuée"
            milTime.text = ""
        } else {
            when (snap.mil) {
                true -> { milTitle.text = "● Voyant moteur ALLUMÉ"; milTitle.setTextColor(Pal.bad) }
                false -> { milTitle.text = "● Voyant moteur éteint"; milTitle.setTextColor(Pal.ok) }
                null -> { milTitle.text = "Voyant moteur : inconnu"; milTitle.setTextColor(Pal.dim) }
            }
            val st = snap.entries.count { it.kind == DtcKind.STORED }
            val pe = snap.entries.count { it.kind == DtcKind.PENDING }
            val pm = snap.entries.count { it.kind == DtcKind.PERMANENT }
            milSub.text = "${snap.entries.size} défaut(s) · $st mémorisé(s), $pe en attente, $pm permanent(s)"
            milTime.text = "Lecture à " + SimpleDateFormat("HH:mm:ss", Locale.FRANCE).format(Date(snap.readAtMs))
        }

        list.removeAllViews()
        val out = DtcState.outcome
        if (out != null) {
            val (title, color) = when (out.state) {
                ClearState.SUCCESS -> "Effacement réussi" to Pal.ok
                ClearState.CODES_RETURNED -> "Défauts revenus" to Pal.warn
                ClearState.UNSUPPORTED -> "Effacement non supporté" to Pal.bad
                else -> "Effacement impossible" to Pal.bad
            }
            list.addView(infoCard(if (out.state == ClearState.SUCCESS) "✓" else "⚠️", title, out.message, color, null, null), vp(bottom = 10))
        }
        val err = DtcState.error
        if (err != null) {
            list.addView(
                if (connected) infoCard("⚠️", "Lecture impossible", err, Pal.bad, "Réessayer") { onRead() }
                else infoCard("⚠️", "Lecture impossible", err, Pal.bad, "Aller à la connexion") { goConnect() },
                vp(bottom = 10))
        }
        when {
            snap == null && err == null && !connected ->
                list.addView(infoCard("🔌", "Pas de connexion", "Connecte l'adaptateur (ou lance le mode démo), puis lis les défauts.", Pal.warn, "Aller à la connexion") { goConnect() }, vp())
            snap == null && err == null ->
                list.addView(infoCard("🔧", "Prêt à lire", "Mets le contact (moteur coupé ou au ralenti), puis appuie sur « Lire les défauts ».", Pal.cyan, null, null), vp())
            snap != null && snap.entries.isEmpty() ->
                list.addView(infoCard("✓", "Aucun défaut détecté", "Le calculateur ne signale aucun code mémorisé, en attente ou permanent.", Pal.ok, null, null), vp(bottom = 10))
            snap != null -> for (e in snap.entries) list.addView(entryCard(e, snap), vp(bottom = 10))
        }
        if (snap != null) {
            for (m in snap.modes) if (m.state != ModeState.OK) {
                list.addView(act.label("Mode ${m.kind.mode} (${m.kind.label.lowercase()}) : ${m.note}", 13f, Pal.dim), vp(top = 2, bottom = 2))
            }
        }
    }

    private fun infoCard(icon: String, title: String, text: String, accent: Int, btnLabel: String?, onBtn: (() -> Unit)?): View {
        val c = act
        val card = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = c.box(accent)
            setPadding(c.dp(16), c.dp(16), c.dp(16), c.dp(16))
        }
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(c.label(icon, 28f, accent, true))
        head.addView(c.label(title, 19f, accent, true).apply { setPadding(c.dp(12), 0, 0, 0) })
        card.addView(head)
        card.addView(c.label(text, 15f, Pal.text), vp(top = 8))
        if (btnLabel != null && onBtn != null) card.addView(c.button(btnLabel, accent) { onBtn() }, vp(top = 12))
        return card
    }

    private fun entryCard(e: DtcEntry, snap: DtcSnapshot): View {
        val c = act
        val sev = sevColor(e.severity)
        val card = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = c.box(sev)
            setPadding(c.dp(16), c.dp(12), c.dp(16), c.dp(12))
            minimumHeight = c.dp(64)
            isClickable = true
            contentDescription = "${e.code}, ${e.kind.label}, gravité ${e.severity.label}. ${e.description}"
            setOnClickListener { showDetail(e, snap) }
        }
        val top = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(c.label(e.code, 26f, sev, true))
        top.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(c.label(e.kind.label, 13f, Pal.text, true).apply {
            background = c.box(Pal.edge, Pal.panel)
            setPadding(c.dp(10), c.dp(4), c.dp(10), c.dp(4))
        })
        card.addView(top)
        card.addView(c.label(e.description, 16f, Pal.text), vp(top = 6))
        // gravité : couleur + icône + mot (jamais la couleur seule)
        card.addView(c.label("${e.severity.icon} ${e.severity.label} · ${e.system}" + (if (e.generic) "" else " · constructeur"), 13f, Pal.dim), vp(top = 6))
        return card
    }

    private fun showDetail(e: DtcEntry, snap: DtcSnapshot) {
        val sb = StringBuilder()
        sb.append(e.description).append("\n\n")
        sb.append("Type : ").append(e.kind.label).append('\n')
        sb.append("Système : ").append(e.system).append(if (e.generic) " (code normalisé)" else " (code constructeur)").append('\n')
        sb.append("Gravité estimée : ").append(e.severity.icon).append(' ').append(e.severity.label)
        val f = snap.freeze
        if (f != null) {
            if (f.trigger == null || f.trigger == e.code) {
                sb.append("\n\nDonnées figées au moment du défaut :\n")
                for (i in f.items) sb.append("• ").append(i.label).append(" : ").append(i.value).append(' ').append(i.unit).append('\n')
            } else {
                sb.append("\n\nDonnées figées disponibles pour le défaut ").append(f.trigger).append('.')
            }
        } else if (e.kind == DtcKind.STORED) {
            sb.append("\n\nCe véhicule ne fournit pas de données figées.")
        }
        AlertDialog.Builder(act)
            .setTitle(e.code)
            .setMessage(sb.toString().trim())
            .setPositiveButton("Fermer", null)
            .setNeutralButton("Partager ce code") { _, _ -> DtcExport.share(act, DtcExport.report(snap, e)) }
            .show()
    }
}
