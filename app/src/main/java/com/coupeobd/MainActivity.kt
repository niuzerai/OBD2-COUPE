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
import android.graphics.Color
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
    private var bottomNav = false
    private var drawerOpen = false

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { show("connect") }

    private val ticker = object : Runnable {
        override fun run() {
            screen?.tick()
            AppState.session?.let {
                it.speedMode = Prefs.speedMode(this@MainActivity)
                it.earlyReturn = Prefs.earlyReturn(this@MainActivity)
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
        Triple("dtc", "DÉFAUTS MOTEUR", "🔧"),
        Triple("bench", "TEST DE DÉBIT", "⏱️"),
        Triple("records", "ENREGISTREMENTS", "📁"),
        Triple("settings", "PARAMÈTRES", "⚙️")
    )

    // ---------------------------------------------------------------- cycle de vie
    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(Prefs.nightMode(this))
        super.onCreate(savedInstanceState)
        Pal.update(this)
        Pal.scale = Prefs.SCALES[Prefs.uiScale(this)]
        Pal.compact = resources.configuration.screenHeightDp < 360

        // dessin sous les barres système + zones sûres (encoche, barre de navigation) gérées par les marges
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 28) {
            val wp = window.attributes
            wp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = wp
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !Pal.dark
            isAppearanceLightNavigationBars = !Pal.dark
        }

        requestedOrientation = when {
            Prefs.orientation(this) == 2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Prefs.orientation(this) == 1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        useDock = land
        bottomNav = !useDock && Prefs.navBottom(this)

        val frame = FrameLayout(this).apply { setBackgroundColor(Pal.bg) }
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val m = if (Pal.compact) 6 else 12
            v.setPadding(dp(m) + b.left, dp(m - 2) + b.top, dp(m) + b.right, dp(m - 2) + b.bottom)
            insets
        }

        val main = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (useDock) main.addView(buildNav(false), LinearLayout.LayoutParams(dp(if (resources.configuration.screenHeightDp < 330) 64 else 92), MATCH))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        topBar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        if (!useDock && !bottomNav) {
            topBar.addView(button("☰", Pal.cyan) { setDrawer(!drawerOpen) }.apply { textSize = 22f; contentDescription = "Menu" })
        }
        titleView = label("", 20f, Pal.cyan, true).apply { setPadding(dp(14), 0, 0, 0) }
        topBar.addView(titleView)
        col.addView(topBar, lp(bottom = 8))
        content = FrameLayout(this)
        col.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        if (bottomNav) col.addView(buildNav(true), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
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

    private fun buildNav(horizontal: Boolean): View {
        val short = mapOf("home" to "Accueil", "graphs" to "Graphiques", "caps" to "Tests", "dtc" to "Défauts", "bench" to "Débit", "records" to "Fichiers", "settings" to "Réglages")
        val hDp = resources.configuration.screenHeightDp
        val itemH = (hDp - 40) / navList().size
        val showLabel = if (horizontal) resources.configuration.screenWidthDp / navList().size >= 62 else itemH >= 56
        val iconSp = if (horizontal) 22f else Math.max(18f, Math.min(28f, itemH * 0.42f))
        val d = LinearLayout(this).apply {
            orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            background = box(Pal.edge)
            setPadding(dp(5), dp(4), dp(5), dp(4))
        }
        for ((key, _, icon) in navList()) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                contentDescription = short[key]          // lecteurs d'écran, même quand le libellé est masqué
                setOnClickListener { show(key) }
            }
            item.addView(label(icon, iconSp).apply { gravity = Gravity.CENTER })
            if (showLabel) item.addView(label(short[key] ?: "", 12f, Pal.dim, true).apply { gravity = Gravity.CENTER; maxLines = 1 })
            navViews[key] = item
            d.addView(item, if (horizontal) LinearLayout.LayoutParams(0, WRAP, 1f)
                else LinearLayout.LayoutParams(MATCH, 0, 1f).apply { bottomMargin = dp(3) })
        }
        if (horizontal) return d
        dockDot = label("●", if (showLabel) 22f else 16f, Pal.bad).apply { gravity = Gravity.CENTER }
        d.addView(dockDot, lp())
        // si l'écran est vraiment très court, la barre défile au lieu de rendre les cibles trop petites
        return ScrollView(this).apply { isFillViewport = true; addView(d) }
    }

    private fun show(name: String) {
        screenName = name
        val s: Screen = when (name) {
            "connect" -> ConnectScreen()
            "graphs" -> GraphsScreen()
            "caps" -> CapsScreen()
            "dtc" -> DtcScreen()
            "bench" -> BenchScreen()
            "records" -> RecordsScreen()
            "settings" -> SettingsScreen()
            else -> HomeScreen()
        }
        screen = s
        content.removeAllViews()
        val v = s.build()
        // largeur de lecture limitée (tablette portrait, grand écran) ; les graphiques utilisent toute la largeur
        val capped = name in listOf("connect", "caps", "records", "settings") || (name == "home" && !land)
        if (capped) {
            content.addView(MaxWidthLayout(this, 640).apply { addView(v, FrameLayout.LayoutParams(MATCH, MATCH)) },
                FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER_HORIZONTAL))
        } else {
            content.addView(v)
        }
        topBar.visibility = if (name == "home" || useDock || bottomNav) View.GONE else View.VISIBLE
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
        private lateinit var statusTile: MenuTile

        override fun build(): View {
            val c = this@MainActivity
            val root = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            val hDp = resources.configuration.screenHeightDp
            if (!land || hDp >= 380) {
                val size = if (land) 44 else 72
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
                head.addView(logo, LinearLayout.LayoutParams(dp(size), dp(size)))
                head.addView(label("VroumVroumScan", if (land) 22f else 28f, Pal.cyan, true).apply { setPadding(dp(14), 0, 0, 0) })
                root.addView(head, lp(top = 2, bottom = if (land) 8 else 16))
            }
            // les cases remplissent toute la place disponible, quelle que soit la forme de l'écran
            val grid = TileGrid(c).apply {
                gap = dp(if (Pal.compact) 8 else 14)
                forceCols = if (land) 0 else 1
                target = 2.2f
                maxCellH = if (land) 0 else dp(132)
            }
            grid.addView(MenuTile(c, "Adaptateur Bluetooth", "Connecter ou changer d'adaptateur", Pal.cyan) { show("connect") })
            grid.addView(MenuTile(c, "Graphiques", "Valeurs en direct, courbes, enregistrement", Pal.pink) { show("graphs") })
            grid.addView(MenuTile(c, "Tests & capacités", "Ce que le calculateur accepte", Pal.warn) { show("caps") })
            grid.addView(MenuTile(c, "Défauts moteur", "Lire et effacer les codes", Pal.bad) { show("dtc") })
            grid.addView(MenuTile(c, "Test de débit", "Qu'est-ce qui limite la vitesse ?", Pal.violet) { show("bench") })
            grid.addView(MenuTile(c, "Enregistrements", "Retrouver, ouvrir ou partager tes CSV", Pal.violet) { show("records") })
            grid.addView(MenuTile(c, "Paramètres", "Thème, orientation, taille, options", Pal.ok) { show("settings") })
            statusTile = MenuTile(c, "", "", Pal.edge) { show("connect") }
            grid.addView(statusTile)
            root.addView(grid, LinearLayout.LayoutParams(MATCH, 0, 1f))
            return root
        }

        override fun tick() {
            val (txt, col) = statusInfo()
            statusTile.setTitle("● $txt", col)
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
        private var areaW = -1
        private var areaH = -1
        private var refRows = 4

        private val CLASSIC = listOf("SPEED", "RPM", "COOLANT_TEMP", "THROTTLE_POS", "ENGINE_LOAD", "CALC_CONSUMPTION", "INTAKE_TEMP", "FUEL_LEVEL")

        override fun build(): View {
            val c = this@MainActivity
            val tabs = LinearLayout(c)
            for ((i, n) in listOf("Classique", "Mécanique", "Électronique", "Perso").withIndex()) {
                val b = button(n, Pal.cyan, i == tab) { tab = i; Prefs.setTab(c, i); signature = "" }
                b.maxLines = 1
                b.setPadding(dp(3), dp(if (Pal.compact) 5 else 8), dp(3), dp(if (Pal.compact) 5 else 8))
                tabBtns.add(b)
                tabs.addView(b, side(left = if (i == 0) 0 else 6))
            }
            recBtn = button("●  Démarrer l'enregistrement", Pal.pink) { toggleRec() }
            info = label("", 12f, Pal.dim, true)
            pickBtn = button("Choisir les valeurs…", Pal.violet) { AppState.session?.let { pickCustom(it) } }
            pickBtn.visibility = View.GONE

            val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            if (land) {
                val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
                row.addView(tabs, LinearLayout.LayoutParams(0, WRAP, 1.6f))
                row.addView(recBtn, side(1.3f, 8))
                row.addView(info, side(0.8f, 8))
                row.addView(pickBtn, side(1.1f, 8))
                col.addView(row, lp(bottom = if (Pal.compact) 4 else 8))
            } else {
                col.addView(tabs, lp(bottom = 8))
                val rec = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
                rec.addView(recBtn, LinearLayout.LayoutParams(0, WRAP, 1.4f))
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

        /**
         * Répartition des cases selon la forme de la zone :
         * - zone large (paysage, autoradio 1 DIN) : meilleure grille lignes x colonnes ;
         * - zone haute (portrait) : tes règles (impair : première en grand, 3 = 1 grande + 2, etc.).
         * Jusqu'à 8 valeurs tout tient sans défiler ; au-delà on défile.
         */
        private fun planRows(n: Int, w: Int, h: Int): List<GRow> {
            val out = ArrayList<GRow>()
            if (n == 0) return out
            if (w.toFloat() / h > 1.15f) {
                val ref = bestGrid(Math.min(n, 8), w.toFloat(), h.toFloat(), dp(8).toFloat(), 1.7f)
                refRows = ref.first
                var i = 0
                while (i < n) {
                    val e = Math.min(n, i + ref.second)
                    out.add(GRow((i until e).toList(), 1f))
                    i = e
                }
                return out
            }
            refRows = 4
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
            for (r in rowViews) r.removeAllViews()
            grid.removeAllViews()
            blocks.clear()
            rowViews.clear()
            rows = emptyList()
            areaW = -1
            areaH = -1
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
        }

        /** Place les cases dès que la taille de la zone est connue (et quand elle change : rotation, autre écran). */
        private fun arrange() {
            val w = scroll.width
            val h = scroll.height
            if (blocks.isEmpty() || w <= 0 || h <= 0 || (w == areaW && h == areaH)) return
            areaW = w
            areaH = h
            for (r in rowViews) r.removeAllViews()
            grid.removeAllViews()
            rowViews.clear()
            rows = planRows(blocks.size, w, h)
            val sumW = rows.sumOf { it.w.toDouble() }.toFloat()
            val div = if (blocks.size <= 8) sumW else refRows.toFloat()
            var total = 0
            for (r in rows) {
                val row = LinearLayout(this@MainActivity)
                for (idx in r.idx) {
                    row.addView(blocks[idx], LinearLayout.LayoutParams(0, MATCH, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
                }
                // une case ne devient jamais plus haute que ~1,15 x sa largeur (écran haut et étroit)
                val cap = ((w / r.idx.size) * 1.15f * r.w).toInt()
                val rh = Math.max(dp(96), Math.min((h * r.w / div).toInt(), cap))
                total += rh
                grid.addView(row, LinearLayout.LayoutParams(MATCH, rh))
                rowViews.add(row)
            }
            // le reste de l'espace est réparti en haut et en bas plutôt qu'en grand vide d'un seul côté
            grid.setPadding(0, Math.max(0, (h - total) / 2), 0, 0)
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
            val fullTabs = listOf("Classique", "Mécanique", "Électronique", "Perso")
            val shortTabs = listOf("Class.", "Méca.", "Élec.", "Perso")
            for ((i, b) in tabBtns.withIndex()) b.setFitText(fullTabs[i], shortTabs[i], 12f, 15f)
            pickBtn.setFitText("Choisir les valeurs…", "Valeurs…", 12f, 15f)
            if (s == null) { recBtn.isEnabled = false; return }
            arrange()
            s.focus = blocks.map { it.name }.toSet()
            val win = Prefs.windowMs(c)
            val t0 = System.currentTimeMillis() - win
            for (b in blocks) {
                b.update(s.values[b.name], if (b.isText) emptyList() else s.series[b.name]?.since(t0) ?: emptyList(), win)
            }
            val target = pendingRec
            if (target != null && (s.recording == target || System.currentTimeMillis() - pendingSince > 6000)) pendingRec = null
            recBtn.isEnabled = s.link == Link.CONNECTED && pendingRec == null
            val (recFull, recShort) = when {
                pendingRec != null -> "..." to "..."
                s.recording -> "■  Arrêter l'enregistrement" to "■ STOP"
                else -> "●  Démarrer l'enregistrement" to "● REC"
            }
            recBtn.setFitText(recFull, recShort, 12f, 15f)
            info.text = if (s.recording) "● REC ${s.recLines} lignes · %.1f valeurs/s".format(s.rate)
            else s.message.ifEmpty { "%.1f valeurs/s".format(s.rate) }
            info.setTextColor(if (s.recording) Pal.pink else Pal.dim)
        }
    }

    // ---------------------------------------------------------------- DÉFAUTS MOTEUR (écran : voir DtcUi.kt)
    inner class DtcScreen : Screen("Défauts moteur") {
        private val ui = DtcUi(this@MainActivity) { show("connect") }
        override fun build(): View = ui.build()
        override fun tick() = ui.tick()
    }

    // ---------------------------------------------------------------- TEST DE DÉBIT (écran : voir BenchUi.kt)
    inner class BenchScreen : Screen("Test de débit") {
        private val ui = BenchUi(this@MainActivity) { show("connect") }
        override fun build(): View = ui.build()
        override fun tick() = ui.tick()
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
            col.addView(row("Taille de l'interface", Prefs.SCALE_LABELS[Prefs.uiScale(c)]) {
                choice("Taille de l'interface", Prefs.SCALE_LABELS, Prefs.uiScale(c), { Prefs.setUiScale(c, it) }, { recreate() })
            }, lp(bottom = 12))
            col.addView(toggle("Barre de navigation en bas (portrait)", Prefs.navBottom(c)) {
                Prefs.setNavBottom(c, it)
                recreate()
            }, lp(bottom = 4))
            col.addView(label("Remplace le menu ☰ du haut par une barre en bas de l'écran, plus facile à atteindre au pouce.", 13f, Pal.dim), lp(bottom = 12))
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
            col.addView(label("ANDROID AUTO", 14f, Pal.cyan, true), lp(top = 8, bottom = 4))
            col.addView(label("Sur le téléphone : ouvre l'appli Android Auto, touche 10 fois « Version » pour activer le mode développeur, puis menu ⋮ > Paramètres pour développeurs > coche « Sources inconnues ». Reconnecte-toi à la voiture : VroumVroumScan apparaît dans la liste des applis, avec les valeurs de l'onglet Perso (6 maximum) et un bouton REC. Il faut avoir choisi l'adaptateur au moins une fois dans l'appli.", 12f, Pal.dim), lp(bottom = 12))
            col.addView(toggle("Réponse anticipée de l'adaptateur (expérimental)", Prefs.earlyReturn(c)) { Prefs.setEarlyReturn(c, it) }, lp(bottom = 4))
            col.addView(label("Précise à l'adaptateur le nombre de réponses attendues : il n'attend plus le délai complet. À activer si le Test de débit le recommande ; repli automatique si l'adaptateur ne la supporte pas.", 13f, Pal.dim), lp(bottom = 12))
            col.addView(label("Les fichiers sont enregistrés dans " + CsvRecorder.folderLabel() + ". Les valeurs que ta voiture ne mesure pas restent vides dans le CSV.", 12f, Pal.dim), lp())
            return ScrollView(c).apply { addView(col) }
        }
    }
}
