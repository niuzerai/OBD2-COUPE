package com.coupeobd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ClipData
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Outline
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.DragEvent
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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Une ligne de la grille des graphiques : indices des valeurs + poids de hauteur. */
class GRow(val idx: List<Int>, val w: Float)

class MainActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var content: FrameLayout
    private lateinit var topBar: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var scrim: View
    private lateinit var drawer: LinearLayout
    private var dockDot: TextView? = null
    private val navViews = HashMap<String, View>()
    private var screen: Screen? = null
    private var screenName = "home"
    private var land = false
    private var useDock = false
    private var drawerOpen = false

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { show("connect") }

    private val ticker = object : Runnable {
        override fun run() {
            screen?.tick()
            AppState.session?.let {
                it.speedMode = Prefs.speedMode(this@MainActivity)
                if (screenName != "graphs") it.focus = emptySet()
            }
            dockDot?.setTextColor(statusInfo().second)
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

    private fun navList() = listOf(
        Triple("home", "ACCUEIL", "🏠"),
        Triple("graphs", "GRAPHIQUES", "📈"),
        Triple("caps", "TESTS & CAPACITÉS", "🧪"),
        Triple("records", "ENREGISTREMENTS", "📁"),
        Triple("settings", "PARAMÈTRES", "⚙️")
    )

    // ---------------------------------------------------------------- cycle de vie
    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(Prefs.nightMode(this))
        super.onCreate(savedInstanceState)
        Pal.update(this)

        val car = Prefs.carMode(this)
        requestedOrientation = when {
            car || Prefs.orientation(this) == 2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Prefs.orientation(this) == 1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        useDock = land

        // mode voiture : plein écran sans barres système
        val ctrl = WindowCompat.getInsetsController(window, window.decorView)
        if (car) {
            ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctrl.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            ctrl.show(WindowInsetsCompat.Type.systemBars())
        }

        val frame = FrameLayout(this).apply { setBackgroundColor(Pal.bg) }
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(dp(12) + b.left, dp(8) + b.top, dp(12) + b.right, dp(8) + b.bottom)
            insets
        }

        val main = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (useDock) main.addView(buildDock(), LinearLayout.LayoutParams(dp(92), MATCH))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        topBar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        if (!useDock) {
            topBar.addView(button("☰", Pal.cyan) { setDrawer(!drawerOpen) }.apply { textSize = 20f })
        }
        titleView = label("", 20f, Pal.cyan, true).apply { setPadding(dp(14), 0, 0, 0) }
        topBar.addView(titleView)
        col.addView(topBar, lp(bottom = 8))
        content = FrameLayout(this)
        col.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        main.addView(col, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (useDock) leftMargin = dp(10) })
        frame.addView(main, FrameLayout.LayoutParams(MATCH, MATCH))

        scrim = View(this).apply {
            setBackgroundColor(0x99000000.toInt())
            visibility = View.GONE
            setOnClickListener { setDrawer(false) }
        }
        frame.addView(scrim, FrameLayout.LayoutParams(MATCH, MATCH))
        drawer = buildDrawer()
        frame.addView(drawer, FrameLayout.LayoutParams(dp(290), MATCH))
        drawer.translationX = -dp(310).toFloat()
        setContentView(frame)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    drawerOpen -> setDrawer(false)
                    screenName != "home" -> show("home")
                    else -> finish()
                }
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

    // ---------------------------------------------------------------- navigation : volet latéral (portrait) ou barre latérale (paysage)
    private fun setDrawer(open: Boolean) {
        drawerOpen = open
        scrim.visibility = if (open) View.VISIBLE else View.GONE
        drawer.animate().translationX(if (open) 0f else -dp(310).toFloat()).setDuration(180).start()
    }

    private fun drawerItem(key: String, text: String): TextView =
        label(text, 17f, Pal.text, true).apply {
            setPadding(dp(14), dp(16), dp(14), dp(16))
            setOnClickListener { setDrawer(false); show(key) }
        }

    private fun buildDrawer(): LinearLayout {
        val d = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Pal.panel)
            setPadding(dp(8), dp(28), dp(8), dp(16))
        }
        d.addView(label("VroumVroumScan", 20f, Pal.cyan, true).apply { setPadding(dp(14), dp(8), dp(14), dp(20)) })
        for ((key, name, icon) in navList()) {
            if (key != "settings") d.addView(drawerItem(key, "$icon  $name"))
        }
        d.addView(View(this), LinearLayout.LayoutParams(MATCH, 0, 1f))
        d.addView(drawerItem("settings", "⚙️  PARAMÈTRES"))
        return d
    }

    private fun buildDock(): LinearLayout {
        val short = mapOf("home" to "Accueil", "graphs" to "Graphiques", "caps" to "Tests", "records" to "Fichiers", "settings" to "Réglages")
        val d = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(Pal.edge)
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        for ((key, _, icon) in navList()) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setOnClickListener { show(key) }
            }
            item.addView(label(icon, 26f).apply { gravity = Gravity.CENTER })
            item.addView(label(short[key] ?: "", 11f, Pal.dim, true).apply { gravity = Gravity.CENTER })
            navViews[key] = item
            d.addView(item, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { bottomMargin = dp(4) })
        }
        dockDot = label("●", 22f, Pal.bad).apply { gravity = Gravity.CENTER }
        d.addView(dockDot, lp())
        return d
    }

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
        topBar.visibility = if (name == "home" || useDock) View.GONE else View.VISIBLE
        titleView.text = s.title
        for ((k, v) in navViews) v.background = if (k == name) box(Pal.cyan, Pal.bg) else null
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
            setPadding(dp(20), dp(16), dp(20), dp(16))
            addView(label(title, 20f, accent, true))
            addView(label(sub, 13f, Pal.dim))
            setOnClickListener { onClick() }
        }

    // ---------------------------------------------------------------- ACCUEIL
    inner class HomeScreen : Screen("") {
        private lateinit var st: TextView

        private fun addGrid(parent: LinearLayout, cards: List<View>, cols: Int) {
            var i = 0
            while (i < cards.size) {
                val row = LinearLayout(this@MainActivity)
                for (k in 0 until cols) {
                    if (i + k < cards.size) {
                        row.addView(cards[i + k], LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                            if (k > 0) leftMargin = dp(14)
                        })
                    } else {
                        row.addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = dp(14) })
                    }
                }
                parent.addView(row, lp(bottom = 16))
                i += cols
            }
        }

        override fun build(): View {
            val c = this@MainActivity
            val logo = ImageView(c).apply {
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
            val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
            head.addView(logo, LinearLayout.LayoutParams(dp(72), dp(72)))
            head.addView(label("VroumVroumScan", 28f, Pal.cyan, true).apply { setPadding(dp(16), 0, 0, 0) })

            val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            col.addView(head, lp(top = 6, bottom = 26))
            val cards = listOf(
                menuCard("Adaptateur Bluetooth", "Connecter ou changer d'adaptateur", Pal.cyan) { show("connect") },
                menuCard("Graphiques", "Valeurs en direct, courbes, enregistrement", Pal.pink) { show("graphs") },
                menuCard("Tests & capacités", "Ce que le calculateur accepte (lecture seule)", Pal.warn) { show("caps") },
                menuCard("Enregistrements", "Retrouver, ouvrir ou partager tes CSV", Pal.violet) { show("records") }
            )
            addGrid(col, cards, if (land) 2 else 1)

            st = label("", 18f, Pal.bad, true).apply {
                gravity = Gravity.CENTER
                background = box()
                setPadding(dp(12), dp(14), dp(12), dp(14))
                setOnClickListener { show("connect") }
            }
            val root = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            root.addView(ScrollView(c).apply { addView(col) }, LinearLayout.LayoutParams(MATCH, 0, 1f))
            root.addView(menuCard("Paramètres", "Thème, orientation, mode voiture, options", Pal.ok) { show("settings") }, lp(top = 8))
            root.addView(st, lp(top = 14))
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
        private var tab = Prefs.tab(this@MainActivity)
        private val tabBtns = ArrayList<Button>()
        private val blocks = ArrayList<SignalBlock>()
        private var names = ArrayList<String>()
        private lateinit var grid: LinearLayout
        private lateinit var scroll: ScrollView
        private lateinit var recBtn: Button
        private lateinit var pickBtn: Button
        private lateinit var info: TextView
        private var signature = ""
        private var pendingRec: Boolean? = null
        private var pendingSince = 0L
        private var rows: List<GRow> = emptyList()
        private val rowViews = ArrayList<LinearLayout>()
        private var lastAreaH = -1

        private val CLASSIC = listOf("SPEED", "RPM", "COOLANT_TEMP", "THROTTLE_POS", "ENGINE_LOAD", "CALC_CONSUMPTION", "INTAKE_TEMP", "FUEL_LEVEL")

        override fun build(): View {
            val c = this@MainActivity
            val tabs = LinearLayout(c)
            for ((i, n) in listOf("Classique", "Mécanique", "Électronique", "Perso").withIndex()) {
                val b = button(n, Pal.cyan, i == tab) { tab = i; Prefs.setTab(c, i); signature = "" }
                b.maxLines = 1
                b.setPadding(dp(4), dp(8), dp(4), dp(8))
                b.setAutoSizeTextTypeUniformWithConfiguration(9, 15, 1, TypedValue.COMPLEX_UNIT_SP)
                tabBtns.add(b)
                tabs.addView(b, side(left = if (i == 0) 0 else 6))
            }
            recBtn = button("●  Démarrer l'enregistrement", Pal.pink) { toggleRec() }
            recBtn.maxLines = 1
            recBtn.setAutoSizeTextTypeUniformWithConfiguration(9, 15, 1, TypedValue.COMPLEX_UNIT_SP)
            info = label("", 12f, Pal.dim, true)
            pickBtn = button("Choisir les valeurs…", Pal.violet) { AppState.session?.let { pickCustom(it) } }
            pickBtn.visibility = View.GONE

            val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            if (land) {
                val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
                row.addView(tabs, LinearLayout.LayoutParams(0, WRAP, 1.3f))
                row.addView(recBtn, side(1f, 8))
                row.addView(info, side(0.7f, 8))
                row.addView(pickBtn, side(0.8f, 8))
                col.addView(row, lp(bottom = 6))
            } else {
                col.addView(tabs, lp(bottom = 8))
                val rec = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
                rec.addView(recBtn)
                rec.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(10) })
                col.addView(rec, lp(bottom = 8))
                col.addView(pickBtn, lp(bottom = 8))
            }
            grid = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            scroll = ScrollView(c).apply { addView(grid, LinearLayout.LayoutParams(MATCH, WRAP)) }
            col.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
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

        /** Répartition : ≤ 8 valeurs sans défilement ; impair → la première en grand ; paysage → colonnes. */
        private fun layoutRows(n: Int): List<GRow> {
            val out = ArrayList<GRow>()
            if (n == 0) return out
            if (land) {
                val cols = if (n <= 3) n else if (n <= 8) (n + 1) / 2 else 4
                var i = 0
                while (i < n) {
                    val e = Math.min(n, i + cols)
                    out.add(GRow((i until e).toList(), 1f))
                    i = e
                }
                return out
            }
            when (n) {
                1 -> out.add(GRow(listOf(0), 1f))
                2, 4 -> for (k in 0 until n) out.add(GRow(listOf(k), 1f))
                3 -> { out.add(GRow(listOf(0), 1.5f)); out.add(GRow(listOf(1), 1f)); out.add(GRow(listOf(2), 1f)) }
                else -> {
                    var i = 0
                    if (n % 2 == 1) { out.add(GRow(listOf(0), 1.5f)); i = 1 }
                    while (i < n) { out.add(GRow(listOf(i, i + 1), 1f)); i += 2 }
                }
            }
            return out
        }

        private fun move(from: String, to: String) {
            val a = names.indexOf(from)
            val b = names.indexOf(to)
            if (a < 0 || b < 0 || a == b) return
            names[a] = to
            names[b] = from
            Prefs.setOrder(this@MainActivity, tab, names)
        }

        private fun makeBlock(d: PidDef, i: Int): SignalBlock {
            val b = SignalBlock(this@MainActivity, d.name, d.label, d.unit, Pal.series(i), d.num == null)
            // appui long puis glisser : réorganiser les valeurs
            b.setOnLongClickListener { v ->
                v.startDragAndDrop(ClipData.newPlainText("n", d.name), View.DragShadowBuilder(v), null, 0)
                true
            }
            b.setOnDragListener { v, ev ->
                when (ev.action) {
                    DragEvent.ACTION_DRAG_ENTERED -> (v as SignalBlock).highlight(true)
                    DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> (v as SignalBlock).highlight(false)
                    DragEvent.ACTION_DROP -> {
                        (v as SignalBlock).highlight(false)
                        val from = ev.clipData?.getItemAt(0)?.text?.toString()
                        if (from != null) move(from, d.name)
                    }
                }
                true
            }
            return b
        }

        private fun rebuild(s: ObdSession?) {
            grid.removeAllViews()
            blocks.clear()
            rowViews.clear()
            rows = emptyList()
            lastAreaH = -1
            if (s == null || s.link == Link.IDLE || s.link == Link.ERROR && s.defs.isEmpty()) {
                grid.addView(label("Pas de connexion.\nConnecte l'adaptateur ou lance le mode démo depuis le menu Adaptateur.", 15f, Pal.warn), lp(top = 12))
                grid.addView(button("Aller à la connexion") { show("connect") }, lp(top = 10))
                return
            }
            val saved = Prefs.order(this@MainActivity, tab)
            val defs = tabDefs(s).sortedBy { val i = saved.indexOf(it.name); if (i < 0) Int.MAX_VALUE else i }
            names = ArrayList(defs.map { it.name })
            if (defs.isEmpty()) {
                grid.addView(label("Rien à afficher dans cet onglet pour cette voiture.", 14f, Pal.dim), lp(top = 8))
                return
            }
            for ((i, d) in defs.withIndex()) blocks.add(makeBlock(d, i))
            rows = layoutRows(defs.size)
            for (r in rows) {
                val row = LinearLayout(this@MainActivity)
                for (idx in r.idx) {
                    row.addView(blocks[idx], LinearLayout.LayoutParams(0, MATCH, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
                }
                grid.addView(row, LinearLayout.LayoutParams(MATCH, dp(120)))
                rowViews.add(row)
            }
        }

        /** Hauteur des lignes : tout tient à l'écran jusqu'à 8 valeurs, au-delà on défile. */
        private fun applyHeights() {
            val area = scroll.height
            if (area <= 0 || area == lastAreaH || rows.isEmpty()) return
            lastAreaH = area
            val sumW = rows.sumOf { it.w.toDouble() }.toFloat()
            val div = if (blocks.size <= 8) sumW else if (land) 2f else 4f
            for ((i, r) in rows.withIndex()) {
                val p = rowViews[i].layoutParams
                p.height = (area * r.w / div).toInt()
                rowViews[i].layoutParams = p
            }
        }

        override fun tick() {
            val c = this@MainActivity
            val s = AppState.session
            val sig = "$tab|${s?.link}|${s?.defs?.size}|${Prefs.custom(c)}|${Prefs.order(c, tab)}"
            if (sig != signature) {
                signature = sig
                styleTabs()
                rebuild(s)
            }
            pickBtn.visibility = if (tab == 3 && s != null) View.VISIBLE else View.GONE
            if (s == null) { recBtn.isEnabled = false; return }
            applyHeights()
            s.focus = blocks.map { it.name }.toSet()
            val win = Prefs.windowMs(c)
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

        private fun choice(title: String, labels: Array<String>, current: Int, save: (Int) -> Unit, after: () -> Unit = { show("settings") }) {
            AlertDialog.Builder(this@MainActivity).setTitle(title)
                .setSingleChoiceItems(labels, current) { d, i ->
                    save(i)
                    d.dismiss()
                    after()
                }.setNegativeButton("Annuler", null).show()
        }

        override fun build(): View {
            val c = this@MainActivity
            val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            col.addView(toggle("Mode voiture (style CarPlay)", Prefs.carMode(c)) {
                Prefs.setCarMode(c, it)
                recreate()
            }, lp(bottom = 4))
            col.addView(label("Plein écran en paysage avec barre latérale. Android Auto et CarPlay officiels n'acceptent pas ce type d'appli : c'est un affichage équivalent sur ton écran.", 12f, Pal.dim), lp(bottom = 12))
            col.addView(row("Orientation", Prefs.ORIENT_LABELS[Prefs.orientation(c)]) {
                choice("Orientation", Prefs.ORIENT_LABELS, Prefs.orientation(c), { Prefs.setOrientation(c, it) }, { recreate() })
            }, lp(bottom = 12))
            col.addView(row("Thème", Prefs.THEME_LABELS[Prefs.theme(c)]) {
                choice("Thème", Prefs.THEME_LABELS, Prefs.theme(c), { Prefs.setTheme(c, it) }, {
                    AppCompatDelegate.setDefaultNightMode(Prefs.nightMode(c))
                    show("settings")
                })
            }, lp(bottom = 12))
            col.addView(row("Durée affichée sur les courbes", Prefs.WINDOW_LABELS[Prefs.windowIdx(c)]) {
                choice("Durée des courbes", Prefs.WINDOW_LABELS, Prefs.windowIdx(c), { Prefs.setWindowIdx(c, it) })
            }, lp(bottom = 12))
            col.addView(row("Vitesse de lecture", Prefs.SPEED_LABELS[Prefs.speedMode(c)]) {
                choice("Vitesse de lecture", Prefs.SPEED_LABELS, Prefs.speedMode(c), { Prefs.setSpeedMode(c, it) })
            }, lp(bottom = 12))
            col.addView(toggle("Garder l'écran allumé pendant la connexion", Prefs.keepScreen(c)) { Prefs.setKeepScreen(c, it) }, lp(bottom = 12))
            col.addView(toggle("Lecture rapide (requêtes groupées)", Prefs.batching(c)) { Prefs.setBatching(c, it) }, lp(bottom = 4))
            col.addView(label("La lecture rapide est testée à chaque connexion : si le calculateur ne la supporte pas, elle est désactivée automatiquement. Changement pris en compte à la prochaine connexion.", 12f, Pal.dim), lp(bottom = 12))
            col.addView(label("Les fichiers sont enregistrés dans Téléchargements/VroumVroumScan. Les valeurs que ta voiture ne mesure pas restent vides dans le CSV.", 12f, Pal.dim), lp())
            return ScrollView(c).apply { addView(col) }
        }
    }
}
