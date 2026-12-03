package com.coupeobd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Outline
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var content: FrameLayout
    private lateinit var backBtn: Button
    private lateinit var titleView: TextView
    private var screen: Screen? = null
    private var screenName = "home"

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { show("connect") }

    private val ticker = object : Runnable {
        override fun run() {
            screen?.tick()
            AppState.session?.let {
                it.speedMode = Prefs.speedMode(this@MainActivity)
                if (screenName != "graphs") it.focus = emptySet()
            }
            applyKeepScreen()
            handler.postDelayed(this, 250)
        }
    }

    private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    private fun lp(top: Int = 0, bottom: Int = 0, weight: Float = 0f, height: Int = WRAP) =
        LinearLayout.LayoutParams(if (weight > 0f) 0 else MATCH, height, weight).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        }

    private fun side(w: Float = 1f, left: Int = 0) =
        LinearLayout.LayoutParams(0, WRAP, w).apply { leftMargin = dp(left) }

    // ---------------------------------------------------------------- cycle de vie
    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(Prefs.nightMode(this))
        super.onCreate(savedInstanceState)
        Pal.update(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Pal.bg)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(dp(14) + b.left, dp(10) + b.top, dp(14) + b.right, dp(10) + b.bottom)
            insets
        }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        backBtn = button("◀ Retour", Pal.dim) { goHome() }
        titleView = label("", 20f, Pal.cyan, true).apply { setPadding(dp(12), 0, 0, 0) }
        bar.addView(backBtn)
        bar.addView(titleView)
        root.addView(bar, lp(bottom = 8))
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (screenName != "home") goHome() else finish()
            }
        })
        show(savedInstanceState?.getString("screen") ?: "home")
        handler.post(ticker)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("screen", screenName)
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        if (isFinishing) AppState.session?.shutdown()
        super.onDestroy()
    }

    private fun goHome() = show("home")

    private fun show(name: String) {
        screenName = name
        val s: Screen = when (name) {
            "connect" -> ConnectScreen()
            "graphs" -> GraphsScreen()
            "caps" -> CapsScreen()
            "records" -> RecordsScreen()
            "settings" -> SettingsScreen()
            else -> HomeScreen()
        }
        screen = s
        content.removeAllViews()
        content.addView(s.build())
        backBtn.visibility = if (name == "home") View.GONE else View.VISIBLE
        titleView.text = s.title
        s.tick()
    }

    private fun applyKeepScreen() {
        val s = AppState.session
        val keep = Prefs.keepScreen(this) && s != null && s.isAlive && s.link != Link.ERROR
        if (keep) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    abstract inner class Screen(val title: String) {
        abstract fun build(): View
        open fun tick() {}
    }

    // ---------------------------------------------------------------- état de connexion
    private fun statusInfo(): Pair<String, Int> {
        val s = AppState.session
        return when {
            s == null || s.link == Link.IDLE -> "Déconnecté" to Pal.bad
            s.link == Link.CONNECTED -> (if (s.demo) "Connecté (mode démo)" else "Connecté") to Pal.ok
            s.link == Link.ERROR -> "Erreur : ${s.status}" to Pal.bad
            else -> s.status to Pal.warn
        }
    }

    private fun menuCard(title: String, sub: String, accent: Int, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(accent)
            setPadding(dp(18), dp(14), dp(18), dp(14))
            addView(label(title, 20f, accent, true))
            addView(label(sub, 13f, Pal.dim))
            setOnClickListener { onClick() }
        }

    // ---------------------------------------------------------------- ACCUEIL
    inner class HomeScreen : Screen("") {
        private lateinit var st: TextView
        override fun build(): View {
            val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            val logo = ImageView(this@MainActivity).apply {
                setImageDrawable(LayerDrawable(arrayOf(
                    resources.getDrawable(R.drawable.ic_launcher_background, theme),
                    resources.getDrawable(R.drawable.ic_launcher_foreground, theme)
                )))
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: Outline) {
                        o.setRoundRect(0, 0, v.width, v.height, v.width * 0.22f)
                    }
                }
            }
            val head = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            head.addView(logo, LinearLayout.LayoutParams(dp(84), dp(84)))
            val names = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), 0, 0, 0)
                addView(label("VroumVroumScan", 28f, Pal.cyan, true))
                addView(label("Scan OBD · valeurs en direct · enregistrement", 13f, Pal.dim))
            }
            head.addView(names)
            col.addView(head, lp(top = 4, bottom = 16))
            col.addView(menuCard("Adaptateur Bluetooth", "Connecter ou changer d'adaptateur", Pal.cyan) { show("connect") }, lp(bottom = 10))
            col.addView(menuCard("Graphiques", "Valeurs en direct, courbes, enregistrement", Pal.pink) { show("graphs") }, lp(bottom = 10))
            col.addView(menuCard("Tests & capacités", "Ce que le calculateur accepte (lecture seule)", Pal.warn) { show("caps") }, lp(bottom = 10))
            col.addView(menuCard("Enregistrements", "Retrouver, ouvrir ou partager tes CSV", Pal.violet) { show("records") }, lp(bottom = 10))
            col.addView(menuCard("Paramètres", "Thème, durée des courbes, options", Pal.ok) { show("settings") }, lp(bottom = 10))
            st = label("", 18f, Pal.bad, true).apply {
                gravity = Gravity.CENTER
                background = box()
                setPadding(dp(12), dp(14), dp(12), dp(14))
                setOnClickListener { show("connect") }
            }
            val root = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            root.addView(ScrollView(this@MainActivity).apply { addView(col) }, LinearLayout.LayoutParams(MATCH, 0, 1f))
            root.addView(st, lp(top = 8))
            return root
        }

        override fun tick() {
            val (txt, col) = statusInfo()
            st.text = "● $txt"
            st.setTextColor(col)
        }
    }

    // ---------------------------------------------------------------- CONNEXION
    private fun hasBtPermission() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun startSession(device: BluetoothDevice?, demo: Boolean) {
        AppState.session?.shutdown()
        if (device != null) Prefs.setLastMac(this, device.address)
        AppState.session = ObdSession(applicationContext, device, demo, Prefs.batching(this)).also { it.start() }
    }

    @SuppressLint("MissingPermission")
    private fun lastDevice(): BluetoothDevice? {
        val mac = Prefs.lastMac(this) ?: return null
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter ?: return null
        return try { adapter.getRemoteDevice(mac) } catch (e: Exception) { null }
    }

    inner class ConnectScreen : Screen("Adaptateur Bluetooth") {
        private lateinit var stView: TextView
        private lateinit var detailView: TextView
        private lateinit var disconnectBtn: Button
        private lateinit var retryBtn: Button

        @SuppressLint("MissingPermission")
        override fun build(): View {
            val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            stView = label("", 22f, Pal.bad, true)
            detailView = label("", 14f, Pal.text)
            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = box()
                setPadding(dp(16), dp(14), dp(16), dp(14))
                addView(stView)
                addView(detailView, lp(top = 6))
            }
            col.addView(card, lp(bottom = 10))

            val row = LinearLayout(this@MainActivity)
            disconnectBtn = button("Déconnecter", Pal.bad) {
                AppState.session?.shutdown()
            }
            retryBtn = button("Réessayer", Pal.warn) { startSession(lastDevice(), false) }
            row.addView(disconnectBtn, side())
            row.addView(retryBtn, side(left = 8))
            row.addView(button("Mode démo", Pal.violet) { startSession(null, true) }, side(left = 8))
            col.addView(row, lp(bottom = 14))

            col.addView(label("Appareils Bluetooth associés", 16f, Pal.cyan, true), lp(bottom = 6))
            if (!hasBtPermission()) {
                col.addView(label("Autorisation Bluetooth nécessaire.", 14f, Pal.dim), lp(bottom = 6))
                col.addView(button("Autoriser le Bluetooth") { permLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) }, lp())
                return ScrollView(this@MainActivity).apply { addView(col) }
            }
            val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            if (adapter == null || !adapter.isEnabled) {
                col.addView(label("Le Bluetooth est désactivé : active-le puis reviens ici.", 14f, Pal.warn), lp())
            } else {
                val last = Prefs.lastMac(this@MainActivity)
                val devices = adapter.bondedDevices
                    .sortedWith(compareByDescending<BluetoothDevice> { it.address == last }.thenBy { it.name ?: "" })
                if (devices.isEmpty()) {
                    col.addView(label("Aucun appareil associé. Associe d'abord l'adaptateur dans Paramètres > Bluetooth du téléphone (code 1234 ou 0000, contact mis).", 14f, Pal.warn), lp())
                }
                for (d in devices) {
                    val item = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = box(if (d.address == last) Pal.cyan else Pal.edge)
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                        addView(label((if (d.address == last) "★ " else "") + (d.name ?: "Sans nom"), 17f, Pal.text, true))
                        addView(label(d.address, 12f, Pal.dim))
                        setOnClickListener { startSession(d, false) }
                    }
                    col.addView(item, lp(bottom = 8))
                }
            }
            return ScrollView(this@MainActivity).apply { addView(col) }
        }

        override fun tick() {
            val s = AppState.session
            val (txt, color) = statusInfo()
            stView.text = "● $txt"
            stView.setTextColor(color)
            detailView.text = when {
                s == null -> "Touche ton adaptateur dans la liste pour te connecter."
                s.link == Link.CONNECTED -> "Protocole : ${s.protocolName}  ·  ${s.defs.size} paramètres détectés" +
                    (if (s.demo) "\nValeurs simulées." else "")
                s.link == Link.IDLE -> "Touche ton adaptateur dans la liste pour te connecter."
                else -> s.detail
            }
            disconnectBtn.visibility = if (s != null && s.link != Link.IDLE) View.VISIBLE else View.GONE
            retryBtn.visibility = if (s != null && s.link == Link.ERROR && !s.demo) View.VISIBLE else View.GONE
        }
    }

    // ---------------------------------------------------------------- GRAPHIQUES
    inner class GraphsScreen : Screen("Graphiques") {
        private var tab = 0
        private val tabBtns = ArrayList<Button>()
        private val blocks = ArrayList<SignalBlock>()
        private lateinit var list: LinearLayout
        private lateinit var recBtn: Button
        private lateinit var info: TextView
        private var signature = ""
        private var pendingRec: Boolean? = null
        private var pendingSince = 0L
        private var rev = 0

        private val CLASSIC = listOf("SPEED", "RPM", "COOLANT_TEMP", "THROTTLE_POS", "ENGINE_LOAD", "CALC_CONSUMPTION", "INTAKE_TEMP", "FUEL_LEVEL")

        override fun build(): View {
            val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            val tabs = LinearLayout(this@MainActivity)
            val names = listOf("Classique", "Mécanique", "Électronique", "Perso")
            for ((i, n) in names.withIndex()) {
                val b = button(n, Pal.cyan, i == tab) { tab = i; styleTabs(); signature = "" }
                tabBtns.add(b)
                tabs.addView(b, side(left = if (i == 0) 0 else 6))
            }
            col.addView(tabs, lp(bottom = 8))
            val rec = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            recBtn = button("●  Démarrer l'enregistrement", Pal.pink) { toggleRec() }
            info = label("", 12f, Pal.dim, true)
            rec.addView(recBtn)
            rec.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(10) })
            col.addView(rec, lp(bottom = 8))
            list = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            col.addView(ScrollView(this@MainActivity).apply { addView(list) }, LinearLayout.LayoutParams(MATCH, 0, 1f))
            return col
        }

        private fun styleTabs() {
            for ((i, b) in tabBtns.withIndex()) {
                b.setTextColor(if (i == tab) Pal.bg else Pal.cyan)
                b.background = box(Pal.cyan, if (i == tab) Pal.cyan else Pal.panel)
            }
        }

        private fun toggleRec() {
            val s = AppState.session ?: return
            if (s.recording) { pendingRec = false; s.stopRecording() } else { pendingRec = true; s.startRecording() }
            pendingSince = System.currentTimeMillis()
        }

        private fun tabDefs(s: ObdSession): List<PidDef> {
            val all = s.allDefs()
            return when (tab) {
                0 -> CLASSIC.mapNotNull { n -> all.firstOrNull { it.name == n } }
                1 -> all.filter { it.cat == 1 }
                2 -> all.filter { it.cat == 2 }
                else -> {
                    val chosen = Prefs.custom(this@MainActivity)
                    all.filter { it.name in chosen }
                }
            }
        }

        private fun pickCustom(s: ObdSession) {
            val all = s.allDefs()
            val chosen = Prefs.custom(this@MainActivity).toMutableSet()
            val checked = BooleanArray(all.size) { all[it].name in chosen }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Valeurs à afficher")
                .setMultiChoiceItems(all.map { it.label + (if (it.unit.isNotEmpty()) " (${it.unit})" else "") }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
                .setPositiveButton("OK") { _, _ ->
                    Prefs.setCustom(this@MainActivity, all.filterIndexed { i, _ -> checked[i] }.map { it.name })
                    signature = ""
                }
                .setNegativeButton("Annuler", null)
                .show()
        }

        private fun rebuild(s: ObdSession?) {
            list.removeAllViews()
            blocks.clear()
            if (s == null || s.link == Link.IDLE || s.link == Link.ERROR && s.defs.isEmpty()) {
                list.addView(label("Pas de connexion.\nConnecte l'adaptateur ou lance le mode démo depuis le menu Adaptateur.", 15f, Pal.warn), lp(top = 12))
                list.addView(button("Aller à la connexion") { show("connect") }, lp(top = 10))
                return
            }
            if (tab == 3) {
                list.addView(button("Choisir les valeurs…", Pal.violet) { pickCustom(s) }, lp(bottom = 8))
            }
            val defs = tabDefs(s)
            if (defs.isEmpty()) list.addView(label("Rien à afficher dans cet onglet pour cette voiture.", 14f, Pal.dim), lp(top = 8))
            for ((i, d) in defs.withIndex()) {
                val b = SignalBlock(this@MainActivity, d.name, d.label, d.unit, Pal.series(i), d.num == null)
                blocks.add(b)
                list.addView(b, lp(bottom = 8))
            }
        }

        override fun tick() {
            val s = AppState.session
            val sig = "$tab|${s?.link}|${s?.defs?.size}|${Prefs.custom(this@MainActivity)}"
            if (sig != signature) {
                signature = sig
                styleTabs()
                rebuild(s)
            }
            if (s == null) { recBtn.isEnabled = false; return }
            s.focus = blocks.map { it.name }.toSet()
            val win = Prefs.windowMs(this@MainActivity)
            val t0 = System.currentTimeMillis() - win
            for (b in blocks) {
                b.update(s.values[b.name], if (b.isText) emptyList() else s.series[b.name]?.since(t0) ?: emptyList(), win)
            }
            val target = pendingRec
            if (target != null && (s.recording == target || System.currentTimeMillis() - pendingSince > 6000)) pendingRec = null
            recBtn.isEnabled = s.link == Link.CONNECTED && pendingRec == null
            recBtn.text = when {
                pendingRec != null -> "..."
                s.recording -> "■  Arrêter l'enregistrement"
                else -> "●  Démarrer l'enregistrement"
            }
            info.text = if (s.recording) "● REC ${s.recLines} lignes · %.1f valeurs/s".format(s.rate)
            else s.message.ifEmpty { "%.1f valeurs/s".format(s.rate) }
            info.setTextColor(if (s.recording) Pal.pink else Pal.dim)
        }
    }

    // ---------------------------------------------------------------- TESTS & CAPACITÉS
    inner class CapsScreen : Screen("Tests & capacités") {
        private lateinit var box: LinearLayout
        private lateinit var go: Button
        private lateinit var msg: TextView
        private var shown: List<CapResult>? = null

        override fun build(): View {
            val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            col.addView(label("Détection en lecture seule : l'appli demande au calculateur ce qu'il supporte, sans commander aucun composant ni activer aucune vanne.", 13f, Pal.dim), lp(bottom = 10))
            go = button("Détecter les capacités", Pal.cyan) {
                val s = AppState.session
                if (s == null || s.link != Link.CONNECTED) show("connect") else { shown = null; s.requestCaps() }
            }
            col.addView(go, lp(bottom = 10))
            msg = label("", 14f, Pal.warn)
            col.addView(msg, lp(bottom = 8))
            box = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            col.addView(box)
            col.addView(label("Les tests de vannes et d'actionneurs passent par des commandes propres à Hyundai, non incluses pour l'instant.", 12f, Pal.dim), lp(top = 10))
            return ScrollView(this@MainActivity).apply { addView(col) }
        }

        override fun tick() {
            val s = AppState.session
            if (s == null || s.link != Link.CONNECTED) {
                msg.text = "Connecte d'abord l'adaptateur (ou le mode démo)."
                go.text = "Aller à la connexion"
                return
            }
            go.text = "Détecter les capacités"
            go.isEnabled = !s.capsBusy
            msg.text = if (s.capsBusy) "Détection en cours…" else ""
            val c = s.caps
            if (c !== shown && !s.capsBusy) {
                shown = c
                box.removeAllViews()
                for (r in c) {
                    val item = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = box(if (r.ok) Pal.ok else Pal.edge)
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                        addView(label(r.title, 15f, Pal.text, true))
                        addView(label(r.detail, 13f, if (r.ok) Pal.ok else Pal.dim))
                    }
                    box.addView(item, lp(bottom = 8))
                }
            }
        }
    }

    // ---------------------------------------------------------------- ENREGISTREMENTS
    inner class RecordsScreen : Screen("Enregistrements") {
        override fun build(): View {
            val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            val list = Recordings.list(this@MainActivity)
            if (list.isEmpty()) {
                col.addView(label("Aucun enregistrement pour l'instant.\nLance-en un depuis le menu Graphiques.", 15f, Pal.dim), lp(top = 12))
            }
            for (r in list) {
                col.addView(menuCard(r.name, r.label.substringAfter("\n"), Pal.violet) { actions(r) }, lp(bottom = 8))
            }
            return ScrollView(this@MainActivity).apply { addView(col) }
        }

        private fun actions(r: Recording) {
            AlertDialog.Builder(this@MainActivity)
                .setTitle(r.name)
                .setItems(arrayOf("Ouvrir avec…", "Partager…", "Supprimer")) { _, which ->
                    when (which) {
                        0 -> Recordings.open(this@MainActivity, r)
                        1 -> Recordings.share(this@MainActivity, r)
                        2 -> AlertDialog.Builder(this@MainActivity)
                            .setTitle("Supprimer ce fichier ?")
                            .setMessage(r.name)
                            .setPositiveButton("Supprimer") { _, _ ->
                                val ok = Recordings.delete(this@MainActivity, r)
                                Toast.makeText(this@MainActivity, if (ok) "Fichier supprimé" else "Suppression impossible", Toast.LENGTH_SHORT).show()
                                show("records")
                            }
                            .setNegativeButton("Annuler", null)
                            .show()
                    }
                }
                .setNegativeButton("Fermer", null)
                .show()
        }
    }

    // ---------------------------------------------------------------- PARAMÈTRES
    inner class SettingsScreen : Screen("Paramètres") {
        private fun row(title: String, value: String, onClick: () -> Unit): View =
            LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = box()
                setPadding(dp(16), dp(12), dp(16), dp(12))
                addView(label(title, 16f, Pal.text, true))
                addView(label(value, 14f, Pal.cyan))
                setOnClickListener { onClick() }
            }

        private fun toggle(title: String, on: Boolean, onChange: (Boolean) -> Unit): View =
            Switch(this@MainActivity).apply {
                text = title
                isChecked = on
                setTextColor(Pal.text)
                textSize = 16f
                background = box()
                setPadding(dp(16), dp(12), dp(16), dp(12))
                setOnCheckedChangeListener { _, c -> onChange(c) }
            }

        override fun build(): View {
            val c = this@MainActivity
            val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            col.addView(row("Thème", Prefs.THEME_LABELS[Prefs.theme(c)]) {
                AlertDialog.Builder(c).setTitle("Thème")
                    .setSingleChoiceItems(Prefs.THEME_LABELS, Prefs.theme(c)) { d, i ->
                        Prefs.setTheme(c, i)
                        d.dismiss()
                        AppCompatDelegate.setDefaultNightMode(Prefs.nightMode(c))
                        show("settings")
                    }.setNegativeButton("Annuler", null).show()
            }, lp(bottom = 10))
            col.addView(row("Durée affichée sur les courbes", Prefs.WINDOW_LABELS[Prefs.windowIdx(c)]) {
                AlertDialog.Builder(c).setTitle("Durée des courbes")
                    .setSingleChoiceItems(Prefs.WINDOW_LABELS, Prefs.windowIdx(c)) { d, i ->
                        Prefs.setWindowIdx(c, i)
                        d.dismiss()
                        show("settings")
                    }.setNegativeButton("Annuler", null).show()
            }, lp(bottom = 10))
            col.addView(row("Vitesse de lecture", Prefs.SPEED_LABELS[Prefs.speedMode(c)]) {
                AlertDialog.Builder(c).setTitle("Vitesse de lecture")
                    .setSingleChoiceItems(Prefs.SPEED_LABELS, Prefs.speedMode(c)) { d, i ->
                        Prefs.setSpeedMode(c, i)
                        d.dismiss()
                        show("settings")
                    }.setNegativeButton("Annuler", null).show()
            }, lp(bottom = 10))
            col.addView(toggle("Garder l'écran allumé pendant la connexion", Prefs.keepScreen(c)) { Prefs.setKeepScreen(c, it) }, lp(bottom = 10))
            col.addView(toggle("Lecture rapide (requêtes groupées)", Prefs.batching(c)) { Prefs.setBatching(c, it) }, lp(bottom = 4))
            col.addView(label("La lecture rapide est testée à chaque connexion : si le calculateur ne la supporte pas, elle est désactivée automatiquement. Changement pris en compte à la prochaine connexion.", 12f, Pal.dim), lp(bottom = 10))
            col.addView(label("Les fichiers sont enregistrés dans Téléchargements/VroumVroumScan. Les valeurs que ta voiture ne mesure pas restent vides dans le CSV.", 12f, Pal.dim), lp())
            return ScrollView(c).apply { addView(col) }
        }
    }
}
