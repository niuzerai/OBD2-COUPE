package com.coupeobd

import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * Écran "Test de débit" : mesure ce qui limite la cadence (Bluetooth/adaptateur, calculateur/bus, téléphone)
 * et affiche la cadence réelle de rafraîchissement de chaque valeur en ce moment.
 */
class BenchUi(private val act: AppCompatActivity, private val goConnect: () -> Unit) {

    private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
    private fun vp(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = act.dp(top); bottomMargin = act.dp(bottom) }

    private lateinit var startBtn: Button
    private lateinit var cancelBtn: Button
    private lateinit var progressRow: LinearLayout
    private lateinit var progressText: TextView
    private lateinit var bar: ProgressBar
    private lateinit var results: LinearLayout
    private lateinit var cadence: LinearLayout
    private var renderKey = ""
    private var cadenceNames = ""
    private val cadenceViews = ArrayList<TextView>()
    private var lastCadence = 0L

    private fun color(l: Level) = when (l) {
        Level.OK -> Pal.ok
        Level.WARN -> Pal.warn
        Level.BAD -> Pal.bad
        Level.INFO -> Pal.cyan
    }

    fun build(): View {
        val c = act
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

        col.addView(c.label("Mesure ce qui limite la vitesse de lecture : la liaison Bluetooth et l'adaptateur, le calculateur de la voiture, ou le téléphone.", 15f, Pal.text), vp(bottom = 6))
        col.addView(c.label("La lecture en direct est mise en pause pendant le test (environ 30 secondes) et rien n'est modifié sur la voiture ni sur l'adaptateur.", 13f, Pal.dim), vp(bottom = 12))

        startBtn = c.button("Lancer le test de débit", Pal.cyan, selected = true) { onStart() }
        cancelBtn = c.button("Annuler", Pal.bad) { BenchController.cancel() }
        cancelBtn.visibility = View.GONE
        col.addView(startBtn, vp(bottom = 8))
        col.addView(cancelBtn, vp(bottom = 8))

        progressText = c.label("", 15f, Pal.cyan, true)
        bar = ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(Pal.cyan)
        }
        progressRow = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(progressText, vp(bottom = 6))
            addView(bar, LinearLayout.LayoutParams(MATCH, c.dp(12)))
        }
        col.addView(progressRow, vp(bottom = 12))

        results = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        col.addView(results, vp(bottom = 8))

        col.addView(c.label("RAFRAÎCHISSEMENT RÉEL EN CE MOMENT", 14f, Pal.cyan, true), vp(top = 8, bottom = 4))
        col.addView(c.label("Fréquence à laquelle chaque valeur est réellement mise à jour (20 dernières secondes). Une valeur lue toutes les 2 s apparaît dans le CSV sur de nombreuses lignes, mais ne change qu'une fois toutes les 2 s.", 13f, Pal.dim), vp(bottom = 8))
        cadence = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        col.addView(cadence)

        val scroll = ScrollView(c).apply { addView(col, LinearLayout.LayoutParams(MATCH, WRAP)) }
        return MaxWidthLayout(c, 720).apply { addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH)) }
    }

    private fun onStart() {
        BenchController.start(AppState.session, act.cacheDir)
        renderKey = ""
    }

    fun tick() {
        BenchState.watchdog()
        val s = AppState.session
        val connected = s != null && s.link == Link.CONNECTED
        val busy = BenchState.busy
        startBtn.isEnabled = connected && !busy
        startBtn.alpha = if (startBtn.isEnabled) 1f else 0.45f
        cancelBtn.visibility = if (busy) View.VISIBLE else View.GONE
        startBtn.visibility = if (busy) View.GONE else View.VISIBLE
        progressRow.visibility = if (busy) View.VISIBLE else View.GONE
        progressText.text = BenchState.text
        bar.progress = BenchState.percent

        val key = "${System.identityHashCode(BenchState.report)}|${BenchState.error}|$busy|$connected"
        if (key != renderKey) {
            renderKey = key
            renderResults(connected)
        }
        val now = System.currentTimeMillis()
        if (now - lastCadence > 1000) {
            lastCadence = now
            renderCadence(s)
        }
    }

    private fun card(accent: Int): LinearLayout = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        background = act.box(accent)
        setPadding(act.dp(16), act.dp(14), act.dp(16), act.dp(14))
    }

    private fun renderResults(connected: Boolean) {
        val c = act
        results.removeAllViews()
        val err = BenchState.error
        if (err != null) {
            val e = card(Pal.bad)
            e.addView(c.label("⚠️ Test impossible", 18f, Pal.bad, true))
            e.addView(c.label(err, 15f, Pal.text), vp(top = 6))
            if (!connected) e.addView(c.button("Aller à la connexion", Pal.bad) { goConnect() }, vp(top = 10))
            results.addView(e, vp(bottom = 10))
        }
        val r = BenchState.report ?: run {
            if (err == null && !connected) results.addView(c.label("Connecte l'adaptateur (ou lance le mode démo) pour lancer le test.", 14f, Pal.warn), vp())
            return
        }
        // verdict
        val vc = color(r.verdictLevel)
        val v = card(vc)
        v.addView(c.label("RÉSULTAT", 13f, Pal.dim, true))
        v.addView(c.label(r.verdict, 17f, vc, true), vp(top = 4))
        v.addView(c.label("Cadence maximale mesurée : %.1f valeurs/s".format(r.bestRate), 16f, Pal.text, true), vp(top = 8))
        results.addView(v, vp(bottom = 10))
        for (s in r.steps) {
            val k = color(s.level)
            val card = card(k)
            card.addView(c.label(s.title, 14f, Pal.dim, true))
            card.addView(c.label(s.value, 18f, k, true), vp(top = 2))
            card.addView(c.label(s.detail, 13f, Pal.dim), vp(top = 4))
            results.addView(card, vp(bottom = 8))
        }
        // conseils
        if (r.tips.isNotEmpty()) {
            val t = card(Pal.violet)
            t.addView(c.label("CONSEILS", 13f, Pal.dim, true))
            for (tip in r.tips) t.addView(c.label("• $tip", 14f, Pal.text), vp(top = 6))
            results.addView(t, vp(bottom = 10))
        }
        if (r.earlyOk && !Prefs.earlyReturn(c)) {
            results.addView(c.button("Activer la réponse anticipée", Pal.ok) {
                Prefs.setEarlyReturn(c, true)
                Toast.makeText(c, "Réponse anticipée activée", Toast.LENGTH_SHORT).show()
                renderKey = ""
            }, vp(bottom = 8))
        }
        results.addView(c.button("Partager le rapport", Pal.violet) { DtcExport.share(c, r.asText()) }, vp(bottom = 8))
    }

    /** Cadence réelle de mise à jour de chaque valeur, d'après l'historique de la session. */
    private fun renderCadence(s: ObdSession?) {
        val c = act
        if (s == null || s.link != Link.CONNECTED) {
            cadence.removeAllViews(); cadenceViews.clear(); cadenceNames = ""
            cadence.addView(c.label("Pas de connexion.", 14f, Pal.warn))
            return
        }
        val now = System.currentTimeMillis()
        val rows = ArrayList<Pair<String, String>>()
        for (d in s.allDefs()) {
            val ser = s.series[d.name] ?: continue
            val pts = ser.since(now - 20_000)
            if (pts.size < 2) { rows.add(d.label to "—"); continue }
            val period = (pts.last().first - pts.first().first) / 1000.0 / (pts.size - 1)
            rows.add(d.label to (if (period < 1.0) "%.1f /s".format(1.0 / period) else "toutes les %.1f s".format(period)))
        }
        val names = rows.joinToString("|") { it.first }
        if (names != cadenceNames) {
            cadence.removeAllViews(); cadenceViews.clear(); cadenceNames = names
            if (rows.isEmpty()) cadence.addView(c.label("Aucune valeur numérique pour l'instant.", 14f, Pal.dim))
            for (r in rows) {
                val line = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = c.dp(36) }
                line.addView(c.label(r.first, 14f, Pal.text), LinearLayout.LayoutParams(0, WRAP, 1f))
                val v = c.label(r.second, 14f, Pal.cyan, true)
                cadenceViews.add(v)
                line.addView(v)
                cadence.addView(line)
            }
        }
        for ((i, r) in rows.withIndex()) if (i < cadenceViews.size) cadenceViews[i].text = r.second
    }
}
