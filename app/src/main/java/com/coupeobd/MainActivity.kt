package com.coupeobd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.Locale

private enum class Screen {
    HOME, BLUETOOTH, GRAPHS, RECORDINGS, SETTINGS
}

private enum class GraphTab(val title: String) {
    CLASSIC("Classique"),
    MECHANICAL("Mécanique"),
    ELECTRONIC("Électronique"),
    CUSTOM("Personnalisé")
}

private class SparklineView(context: Context) : View(context) {
    private var samples: List<TimeSample> = emptyList()
    private var windowMs: Long = 30_000L
    private var lineColor: Int = Color.parseColor("#01CDFE")

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = Color.argb(45, 160, 175, 200)
    }

    fun updateData(newSamples: List<TimeSample>, newWindowMs: Long, color: Int) {
        samples = newSamples
        windowMs = newWindowMs
        lineColor = color
        linePaint.color = lineColor
        fillPaint.color = Color.argb(38, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor))
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        canvas.drawLine(0f, h * 0.25f, w, h * 0.25f, gridPaint)
        canvas.drawLine(0f, h * 0.50f, w, h * 0.50f, gridPaint)
        canvas.drawLine(0f, h * 0.75f, w, h * 0.75f, gridPaint)

        if (samples.size < 2) return

        val now = System.currentTimeMillis()
        val startMs = now - windowMs
        val minVal = samples.minOf { it.value }
        val maxVal = samples.maxOf { it.value }
        val spanVal = if ((maxVal - minVal) < 0.0001) 1.0 else (maxVal - minVal)

        val padY = 8f
        val drawH = (h - padY * 2f).coerceAtLeast(1f)

        val strokePath = Path()
        val fillPath = Path()

        samples.forEachIndexed { idx, s ->
            val xFrac = ((s.timeMs - startMs).toFloat() / windowMs.toFloat()).coerceIn(0f, 1f)
            val x = xFrac * w
            val yFrac = ((s.value - minVal) / spanVal).toFloat().coerceIn(0f, 1f)
            val y = padY + (1f - yFrac) * drawH

            if (idx == 0) {
                strokePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                strokePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
            if (idx == samples.lastIndex) {
                fillPath.lineTo(x, h)
                fillPath.close()
            }
        }

        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(strokePath, linePaint)
    }
}

class MainActivity : AppCompatActivity() {

    private var session: ObdSession? = null
    private var currentScreen = Screen.HOME
    private var currentGraphTab = GraphTab.CLASSIC

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("coupeobd", MODE_PRIVATE) }

    private lateinit var rootContainer: LinearLayout
    private lateinit var contentContainer: LinearLayout
    private lateinit var footerStatusView: TextView

    private var btSubStatusView: TextView? = null
    private var btSubDetailView: TextView? = null
    private var graphRecBtn: Button? = null
    private var graphRecInfoView: TextView? = null
    private var graphChartsContainer: LinearLayout? = null

    private var pendingRec: Boolean? = null
    private var pendingSince = 0L

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                renderScreen()
            } else {
                Toast.makeText(
                    this,
                    "Permission Bluetooth refusée : autorise-la dans les réglages.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

    private val refresh = object : Runnable {
        override fun run() {
            updateLiveUi()
            handler.postDelayed(this, 200)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun isNightActive(): Boolean {
        val mode = prefs.getString("theme_mode", "system") ?: "system"
        return when (mode) {
            "light" -> false
            "dark" -> true
            else -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
    }

    private fun applySavedTheme() {
        when (prefs.getString("theme_mode", "system")) {
            "light" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
            "dark" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
            else -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        }
    }

    private fun getWindowMs(): Long {
        return when (prefs.getLong("graph_window_ms", 30_000L)) {
            10_000L -> 10_000L
            30_000L -> 30_000L
            60_000L -> 60_000L
            600_000L -> 600_000L
            else -> 30_000L
        }
    }

    private fun getCustomPids(): Set<String> {
        return prefs.getStringSet("custom_pids", setOf("SPEED", "RPM", "COOLANT_TEMP", "THROTTLE_POS"))
            ?.toSet() ?: emptySet()
    }

    private fun setCustomPids(values: Set<String>) {
        prefs.edit().putStringSet("custom_pids", values).apply()
    }

    private fun getSelectedRecordPids(): Set<String>? {
        val raw = prefs.getString("record_pids_csv", null) ?: return null
        if (raw.isBlank()) return null
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    private fun setSelectedRecordPids(values: Set<String>?) {
        if (values == null) {
            prefs.edit().remove("record_pids_csv").apply()
        } else {
            prefs.edit().putString("record_pids_csv", values.joinToString(",")).apply()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applySavedTheme()
        super.onCreate(savedInstanceState)

        val night = isNightActive()
        val bgColor = if (night) Color.parseColor("#0B0B12") else Color.parseColor("#F4F6FA")
        val footerBg = if (night) Color.parseColor("#161826") else Color.parseColor("#E3E8F2")
        val footerText = if (night) Color.parseColor("#05FFA1") else Color.parseColor("#0B5ED7")

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }

        rootContainer.addView(
            contentContainer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        footerStatusView = TextView(this).apply {
            text = "Statut : Déconnecté"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(footerText)
            setBackgroundColor(footerBg)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        rootContainer.addView(
            footerStatusView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        setContentView(rootContainer)
        renderScreen()
        handler.post(refresh)
    }

    private fun renderScreen() {
        val night = isNightActive()
        val bgColor = if (night) Color.parseColor("#0B0B12") else Color.parseColor("#F4F6FA")
        val textColor = if (night) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
        val accentColor = if (night) Color.parseColor("#01CDFE") else Color.parseColor("#0284C7")
        val footerBg = if (night) Color.parseColor("#161826") else Color.parseColor("#E3E8F2")
        val footerText = if (night) Color.parseColor("#05FFA1") else Color.parseColor("#0B5ED7")

        rootContainer.setBackgroundColor(bgColor)
        footerStatusView.setBackgroundColor(footerBg)
        footerStatusView.setTextColor(footerText)

        contentContainer.removeAllViews()
        btSubStatusView = null
        btSubDetailView = null
        graphRecBtn = null
        graphRecInfoView = null
        graphChartsContainer = null

        when (currentScreen) {
            Screen.HOME -> buildHomeScreen(textColor, accentColor)
            Screen.BLUETOOTH -> buildBluetoothScreen(textColor, accentColor)
            Screen.GRAPHS -> buildGraphsScreen(textColor, accentColor)
            Screen.RECORDINGS -> buildRecordingsScreen(textColor, accentColor)
            Screen.SETTINGS -> buildSettingsScreen(textColor, accentColor)
        }
        updateLiveUi()
    }

    private fun makeHeader(title: String, accentColor: Int, showBack: Boolean = true): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
            if (showBack) {
                addView(Button(this@MainActivity).apply {
                    text = "← Accueil"
                    setOnClickListener {
                        currentScreen = Screen.HOME
                        renderScreen()
                    }
                })
            }
            addView(TextView(this@MainActivity).apply {
                text = title
                textSize = 20f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accentColor)
                setPadding(if (showBack) dp(12) else 0, 0, 0, 0)
            })
        }
    }

    // ---------------- MENU D'ACCUEIL ----------------
    private fun buildHomeScreen(textColor: Int, accentColor: Int) {
        contentContainer.addView(makeHeader("HYUNDAI COUPE · OBD", accentColor, showBack = false))

        contentContainer.addView(TextView(this).apply {
            text = "Menu principal"
            textSize = 15f
            setTextColor(textColor)
            setPadding(0, 0, 0, dp(12))
        })

        contentContainer.addView(Button(this).apply {
            text = "Connecter un adaptateur Bluetooth"
            setPadding(dp(14), dp(16), dp(14), dp(16))
            setOnClickListener {
                currentScreen = Screen.BLUETOOTH
                renderScreen()
            }
        })

        contentContainer.addView(Button(this).apply {
            text = "Graphiques & Enregistrement CSV"
            setPadding(dp(14), dp(16), dp(14), dp(16))
            setOnClickListener {
                currentScreen = Screen.GRAPHS
                renderScreen()
            }
        })

        contentContainer.addView(Button(this).apply {
            text = "Mes enregistrements (Ouvrir / Partager)"
            setPadding(dp(14), dp(16), dp(14), dp(16))
            setOnClickListener {
                currentScreen = Screen.RECORDINGS
                renderScreen()
            }
        })

        contentContainer.addView(Button(this).apply {
            text = "Paramètres"
            setPadding(dp(14), dp(16), dp(14), dp(16))
            setOnClickListener {
                currentScreen = Screen.SETTINGS
                renderScreen()
            }
        })

        contentContainer.addView(Button(this).apply {
            text = "Mode démo (simulation)"
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setOnClickListener { startDemo() }
        })
    }

    // ---------------- SOUS-MENU BLUETOOTH ----------------
    private fun hasBluetoothPermission() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun buildBluetoothScreen(textColor: Int, accentColor: Int) {
        contentContainer.addView(makeHeader("Adaptateur Bluetooth", accentColor))

        btSubStatusView = TextView(this).apply {
            text = "Statut connexion : En attente"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            setPadding(0, dp(4), 0, dp(6))
        }
        contentContainer.addView(btSubStatusView)

        btSubDetailView = TextView(this).apply {
            text = ""
            textSize = 14f
            setTextColor(Color.parseColor("#FF71CE"))
            setPadding(0, 0, 0, dp(10))
        }
        contentContainer.addView(btSubDetailView)

        if (!hasBluetoothPermission()) {
            contentContainer.addView(Button(this).apply {
                text = "Autoriser l'accès Bluetooth"
                setOnClickListener { permLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) }
            })
            return
        }

        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) {
            btSubStatusView?.text = "Statut : Bluetooth désactivé"
            btSubDetailView?.text = "Active le Bluetooth du téléphone puis réessaie."
            contentContainer.addView(Button(this).apply {
                text = "Réessayer"
                setOnClickListener { renderScreen() }
            })
            return
        }

        val lastMac = prefs.getString("last_mac", null)
        val devices = adapter.bondedDevices
            .sortedWith(compareByDescending<BluetoothDevice> { it.address == lastMac }.thenBy { it.name ?: "" })

        if (devices.isEmpty()) {
            btSubStatusView?.text = "Statut : Aucun périphérique appairé"
            btSubDetailView?.text = "Associe d'abord l'ELM327 dans Paramètres > Bluetooth (code 1234 ou 0000)."
            contentContainer.addView(Button(this).apply {
                text = "Actualiser la liste"
                setOnClickListener { renderScreen() }
            })
            return
        }

        contentContainer.addView(TextView(this).apply {
            text = "Périphériques appairés :"
            textSize = 15f
            setTextColor(textColor)
            setPadding(0, 0, 0, dp(8))
        })

        val listLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        devices.forEach { dev ->
            val star = if (dev.address == lastMac) "★ " else ""
            val title = "$star${dev.name ?: "Adaptateur sans nom"} (${dev.address})"
            listLayout.addView(Button(this).apply {
                text = title
                setOnClickListener { connectTo(dev) }
            })
        }

        listLayout.addView(Button(this).apply {
            text = "Réessayer la connexion"
            setOnClickListener {
                val target = devices.firstOrNull { it.address == prefs.getString("last_mac", null) } ?: devices.first()
                connectTo(target)
            }
        })

        contentContainer.addView(
            ScrollView(this).apply { addView(listLayout) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )
    }

    private fun resetSessionForNewConnection() {
        session?.shutdown()
        pendingRec = null
    }

    private fun connectTo(device: BluetoothDevice) {
        resetSessionForNewConnection()
        prefs.edit().putString("last_mac", device.address).apply()
        session = ObdSession(
            context = applicationContext,
            device = device,
            demo = false,
            selectedRecordPids = getSelectedRecordPids(),
            activeCategoryProvider = {
                when (currentGraphTab) {
                    GraphTab.CLASSIC -> PidCategory.CLASSIC
                    GraphTab.MECHANICAL -> PidCategory.MECHANICAL
                    GraphTab.ELECTRONIC -> PidCategory.ELECTRONIC
                    GraphTab.CUSTOM -> PidCategory.CLASSIC
                }
            },
            customPidsProvider = { getCustomPids() }
        ).also { it.start() }
        updateLiveUi()
    }

    private fun startDemo() {
        resetSessionForNewConnection()
        session = ObdSession(
            context = applicationContext,
            device = null,
            demo = true,
            selectedRecordPids = getSelectedRecordPids(),
            activeCategoryProvider = {
                when (currentGraphTab) {
                    GraphTab.CLASSIC -> PidCategory.CLASSIC
                    GraphTab.MECHANICAL -> PidCategory.MECHANICAL
                    GraphTab.ELECTRONIC -> PidCategory.ELECTRONIC
                    GraphTab.CUSTOM -> PidCategory.CLASSIC
                }
            },
            customPidsProvider = { getCustomPids() }
        ).also { it.start() }
        currentScreen = Screen.GRAPHS
        renderScreen()
    }

    // ---------------- SOUS-MENU GRAPHIQUES ----------------
    private fun buildGraphsScreen(textColor: Int, accentColor: Int) {
        contentContainer.addView(makeHeader("Graphiques & CSV", accentColor))

        val tabRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val tabRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        GraphTab.entries.forEachIndexed { index, tab ->
            val btn = Button(this).apply {
                text = if (currentGraphTab == tab) "[${tab.title}]" else tab.title
                setOnClickListener {
                    currentGraphTab = tab
                    renderScreen()
                }
            }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (index < 2) tabRow1.addView(btn, lp) else tabRow2.addView(btn, lp)
        }
        contentContainer.addView(tabRow1)
        contentContainer.addView(tabRow2)

        if (currentGraphTab == GraphTab.CUSTOM) {
            contentContainer.addView(Button(this).apply {
                text = "Choisir les valeurs personnalisées"
                setOnClickListener { openCustomPidsDialog() }
            })
        }

        val recRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(6))
        }
        graphRecBtn = Button(this).apply {
            text = "● Enregistrer CSV"
            setOnClickListener { toggleRecording() }
        }
        graphRecInfoView = TextView(this).apply {
            text = ""
            textSize = 13f
            setTextColor(textColor)
            setPadding(dp(10), 0, 0, 0)
        }
        recRow.addView(graphRecBtn)
        recRow.addView(graphRecInfoView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        contentContainer.addView(recRow)

        graphChartsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        contentContainer.addView(
            ScrollView(this).apply { addView(graphChartsContainer) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        rebuildGraphCards(textColor)
    }

    private fun pidsForCurrentTab(): List<PidDef> {
        val s = session
        val available = if (s != null && s.scannableNames.isNotEmpty()) {
            Pids.all.filter { it.name in s.scannableNames }
        } else {
            Pids.all
        }
        return when (currentGraphTab) {
            GraphTab.CLASSIC -> available.filter { it.category == PidCategory.CLASSIC }
            GraphTab.MECHANICAL -> available.filter { it.category == PidCategory.MECHANICAL }
            GraphTab.ELECTRONIC -> available.filter { it.category == PidCategory.ELECTRONIC }
            GraphTab.CUSTOM -> {
                val chosen = getCustomPids()
                available.filter { it.name in chosen }
            }
        }
    }

    private fun rebuildGraphCards(textColor: Int) {
        val container = graphChartsContainer ?: return
        container.removeAllViews()

        val night = isNightActive()
        val cardBg = if (night) Color.parseColor("#141724") else Color.parseColor("#FFFFFF")
        val lineColor = if (night) Color.parseColor("#01CDFE") else Color.parseColor("#0284C7")
        val windowSec = getWindowMs() / 1000L

        val defs = pidsForCurrentTab()
        if (defs.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "Aucun paramètre disponible sur cet onglet (connecte l'adaptateur ou choisis des valeurs)."
                setTextColor(textColor)
                setPadding(0, dp(12), 0, dp(12))
            })
            return
        }

        defs.forEach { def ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(cardBg)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(0, 0, 0, dp(10))
                layoutParams = lp
            }

            val instantView = TextView(this).apply {
                text = "${def.labelFr} (${def.name}) : -- ${def.unit}"
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(textColor)
                tag = "instant_${def.name}"
            }
            card.addView(instantView)

            val subLabel = TextView(this).apply {
                text = "Fenêtre : ${windowSec}s"
                textSize = 12f
                setTextColor(if (night) Color.parseColor("#9CA3AF") else Color.parseColor("#4B5563"))
                setPadding(0, dp(2), 0, dp(6))
            }
            card.addView(subLabel)

            val spark = SparklineView(this).apply {
                tag = "chart_${def.name}"
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(95))
            }
            card.addView(spark)
            container.addView(card)
        }
        updateGraphValuesOnly()
    }

    private fun updateGraphValuesOnly() {
        val container = graphChartsContainer ?: return
        val s = session
        val winMs = getWindowMs()
        val night = isNightActive()
        val lineColor = if (night) Color.parseColor("#01CDFE") else Color.parseColor("#0284C7")

        pidsForCurrentTab().forEach { def ->
            val instantView = container.findViewWithTag<TextView>("instant_${def.name}")
            val spark = container.findViewWithTag<SparklineView>("chart_${def.name}")

            if (def.numeric != null) {
                val latest = s?.getLatestNumeric(def.name)
                val formatted = latest?.let {
                    var str = String.format(Locale.US, "%.2f", it).trimEnd('0').trimEnd('.')
                    if (str == "-0" || str.isEmpty()) str = "0"
                    str
                } ?: "--"
                instantView?.text = "${def.labelFr} : $formatted ${def.unit}".trim()
                val hist = s?.getHistory(def.name, winMs).orEmpty()
                spark?.updateData(hist, winMs, lineColor)
            } else {
                val txt = s?.getLatestText(def.name) ?: "--"
                instantView?.text = "${def.labelFr} : $txt"
                spark?.updateData(emptyList(), winMs, lineColor)
            }
        }
    }

    private fun openCustomPidsDialog() {
        val s = session
        val candidates = if (s != null && s.scannableNames.isNotEmpty()) {
            Pids.all.filter { it.name in s.scannableNames }
        } else {
            Pids.all
        }
        val names = candidates.map { "${it.labelFr} (${it.name})" }.toTypedArray()
        val keys = candidates.map { it.name }
        val current = getCustomPids().toMutableSet()
        val checked = BooleanArray(keys.size) { idx -> keys[idx] in current }

        AlertDialog.Builder(this)
            .setTitle("Valeurs personnalisées")
            .setMultiChoiceItems(names, checked) { _, which, isChecked ->
                if (isChecked) current.add(keys[which]) else current.remove(keys[which])
            }
            .setPositiveButton("Valider") { _, _ ->
                setCustomPids(current)
                renderScreen()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun toggleRecording() {
        val s = session ?: return
        if (s.recording) {
            pendingRec = false
            s.stopRecording()
        } else {
            pendingRec = true
            s.startRecording()
        }
        pendingSince = System.currentTimeMillis()
    }

    // ---------------- SOUS-MENU ENREGISTREMENTS ----------------
    private fun buildRecordingsScreen(textColor: Int, accentColor: Int) {
        contentContainer.addView(makeHeader("Mes enregistrements", accentColor))

        val list = Recordings.list(this)
        if (list.isEmpty()) {
            contentContainer.addView(TextView(this).apply {
                text = "Aucun fichier CSV enregistré dans Téléchargements/CoupeOBD."
                setTextColor(textColor)
            })
            return
        }

        val itemsLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        list.forEach { rec ->
            itemsLayout.addView(Button(this).apply {
                text = rec.label
                setOnClickListener { openRecordingMenu(rec) }
            })
        }
        contentContainer.addView(
            ScrollView(this).apply { addView(itemsLayout) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )
    }

    private fun openRecordingMenu(rec: Recording) {
        AlertDialog.Builder(this)
            .setTitle(rec.name)
            .setItems(arrayOf("Ouvrir", "Partager (Messages, Mail, Discord…)", "Supprimer")) { _, which ->
                when (which) {
                    0 -> Recordings.open(this, rec)
                    1 -> Recordings.share(this, rec)
                    2 -> {
                        val ok = Recordings.delete(this, rec)
                        Toast.makeText(
                            this,
                            if (ok) "Fichier supprimé" else "Suppression impossible",
                            Toast.LENGTH_SHORT
                        ).show()
                        renderScreen()
                    }
                }
            }
            .setNegativeButton("Fermer", null)
            .show()
    }

    // ---------------- SOUS-MENU PARAMÈTRES ----------------
    private fun buildSettingsScreen(textColor: Int, accentColor: Int) {
        contentContainer.addView(makeHeader("Paramètres", accentColor))

        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // 1. Mode Jour / Nuit / Système
        box.addView(TextView(this).apply {
            text = "Apparence (Jour / Nuit)"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            setPadding(0, dp(4), 0, dp(6))
        })

        val themeGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val rbSystem = RadioButton(this).apply { text = "Auto (tél.)"; setTextColor(textColor) }
        val rbLight = RadioButton(this).apply { text = "Jour"; setTextColor(textColor) }
        val rbDark = RadioButton(this).apply { text = "Nuit"; setTextColor(textColor) }
        themeGroup.addView(rbSystem)
        themeGroup.addView(rbLight)
        themeGroup.addView(rbDark)

        when (prefs.getString("theme_mode", "system")) {
            "light" -> rbLight.isChecked = true
            "dark" -> rbDark.isChecked = true
            else -> rbSystem.isChecked = true
        }

        themeGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                rbLight.id -> "light"
                rbDark.id -> "dark"
                else -> "system"
            }
            prefs.edit().putString("theme_mode", mode).apply()
            applySavedTheme()
            renderScreen()
        }
        box.addView(themeGroup)

        // 2. Fenêtre temporelle des graphiques
        box.addView(TextView(this).apply {
            text = "Durée affichée sur les courbes"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            setPadding(0, dp(14), 0, dp(6))
        })

        val winGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val windows = listOf(
            "10s" to 10_000L,
            "30s" to 30_000L,
            "1min" to 60_000L,
            "10min" to 600_000L
        )
        val currentWin = getWindowMs()
        windows.forEach { (label, ms) ->
            val rb = RadioButton(this).apply {
                text = label
                isChecked = currentWin == ms
                setTextColor(textColor)
                setOnClickListener {
                    prefs.edit().putLong("graph_window_ms", ms).apply()
                    renderScreen()
                }
            }
            winGroup.addView(rb)
        }
        box.addView(winGroup)

        // 3. PIDs détectés & sélection enregistrables
        val s = session
        val detectSummary = if (s != null) {
            "Scannables détectés : ${s.scannableNames.size} · Enregistrables : ${s.recordableNames.size}"
        } else {
            "Connecte l'adaptateur (ou lance le mode démo) pour scanner les PIDs de la voiture."
        }
        box.addView(TextView(this).apply {
            text = detectSummary
            textSize = 14f
            setTextColor(textColor)
            setPadding(0, dp(16), 0, dp(8))
        })

        box.addView(Button(this).apply {
            text = "Choisir les valeurs à enregistrer dans le CSV"
            setOnClickListener { openRecordPidsDialog() }
        })

        box.addView(Button(this).apply {
            text = "Enregistrer TOUTES les valeurs détectées"
            setOnClickListener {
                setSelectedRecordPids(null)
                Toast.makeText(
                    this@MainActivity,
                    "Tous les paramètres détectés seront enregistrés (reconnecte pour appliquer).",
                    Toast.LENGTH_SHORT
                ).show()
            }
        })

        scroll.addView(box)
        contentContainer.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun openRecordPidsDialog() {
        val s = session
        val pool = if (s != null && s.scannableNames.isNotEmpty()) {
            Pids.all.filter { it.name in s.scannableNames }
        } else {
            Pids.all
        }
        val labels = pool.map { "${it.labelFr} (${it.name})" }.toTypedArray()
        val keys = pool.map { it.name }
        val current = (getSelectedRecordPids() ?: keys.toSet()).toMutableSet()
        val checked = BooleanArray(keys.size) { i -> keys[i] in current }

        AlertDialog.Builder(this)
            .setTitle("Valeurs à enregistrer (CSV)")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                if (isChecked) current.add(keys[which]) else current.remove(keys[which])
            }
            .setPositiveButton("Enregistrer le choix") { _, _ ->
                setSelectedRecordPids(current)
                Toast.makeText(
                    this,
                    "Sélection sauvegardée (reconnecte l'adaptateur pour mettre à jour les colonnes CSV).",
                    Toast.LENGTH_LONG
                ).show()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    // ---------------- MISE À JOUR EN DIRECT ----------------
    private fun updateLiveUi() {
        val s = session
        val statusLabel = when {
            s == null -> "Déconnecté"
            s.reconnecting -> "Reconnexion..."
            s.connected -> "Connecté · ${s.protocolName}"
            else -> "Déconnecté"
        }
        footerStatusView.text = "Statut : $statusLabel"

        if (s?.isAlive == true) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        if (currentScreen == Screen.BLUETOOTH) {
            btSubStatusView?.text = if (s == null) {
                "Statut : Déconnecté"
            } else {
                "Statut : ${s.status}"
            }
            btSubDetailView?.text = if (s != null && !s.connected && s.lastErrorHint.isNotEmpty()) {
                s.lastErrorHint
            } else {
                ""
            }
        }

        if (currentScreen == Screen.GRAPHS) {
            val target = pendingRec
            if (target != null && (s?.recording == target || System.currentTimeMillis() - pendingSince > 5000)) {
                pendingRec = null
            }
            graphRecBtn?.isEnabled = (s?.connected == true) && pendingRec == null
            graphRecBtn?.text = when {
                pendingRec != null -> "..."
                s?.recording == true -> "■ Stop CSV"
                else -> "● Rec CSV"
            }
            graphRecInfoView?.text = when {
                s?.recording == true -> "REC ${s.recLines} lignes · ${s.recFileName}"
                s?.message?.isNotEmpty() == true -> s.message
                else -> ""
            }
            updateGraphValuesOnly()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        session?.shutdown()
        super.onDestroy()
    }
}