package com.coupeobd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.Locale

/** Interface volontairement minimale : adaptateur ou mode démo, valeurs en direct, enregistrement CSV, historique. */
class MainActivity : AppCompatActivity() {

    private var session: ObdSession? = null
    private lateinit var statusView: TextView
    private lateinit var valuesView: TextView
    private lateinit var fileView: TextView
    private lateinit var recBtn: Button
    private val handler = Handler(Looper.getMainLooper())
    private var pendingRec: Boolean? = null
    private var pendingSince = 0L
    private val prefs by lazy { getSharedPreferences("coupeobd", MODE_PRIVATE) }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) askDevice()
            else statusView.text = "Permission Bluetooth refusée : autorise-la dans les réglages de l'appli."
        }

    private val refresh = object : Runnable {
        override fun run() {
            update()
            handler.postDelayed(this, 300)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rowParams() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0b0220"))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(dp(16) + b.left, dp(16) + b.top, dp(16) + b.right, dp(16) + b.bottom)
            insets
        }

        root.addView(TextView(this).apply {
            text = "HYUNDAI COUPE · OBD"
            textSize = 22f
            setTextColor(Color.parseColor("#01cdfe"))
            typeface = Typeface.DEFAULT_BOLD
        })
        statusView = TextView(this).apply {
            text = "Pas de connexion"
            textSize = 16f
            setTextColor(Color.parseColor("#05ffa1"))
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(statusView)

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(Button(this).apply {
            text = "Choisir l'adaptateur"
            setOnClickListener { ensurePermissionThenAsk() }
        }, rowParams())
        row1.addView(Button(this).apply {
            text = "Mode démo"
            setOnClickListener { startDemo() }
        }, rowParams())
        root.addView(row1)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        recBtn = Button(this).apply {
            text = "●  DÉMARRER L'ENREGISTREMENT"
            isEnabled = false
            setOnClickListener { toggleRecording() }
        }
        row2.addView(recBtn, rowParams())
        row2.addView(Button(this).apply {
            text = "Mes enregistrements"
            setOnClickListener { showRecordings() }
        }, rowParams())
        root.addView(row2)

        valuesView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 17f
            setTextColor(Color.parseColor("#efe6ff"))
            setPadding(0, dp(12), 0, dp(12))
        }
        root.addView(ScrollView(this).apply { addView(valuesView) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        fileView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#ff71ce"))
        }
        root.addView(fileView)

        setContentView(root)
        handler.post(refresh)
        ensurePermissionThenAsk()
    }

    // ---------- choix de l'adaptateur ----------
    private fun hasBluetoothPermission() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    private fun ensurePermissionThenAsk() {
        if (hasBluetoothPermission()) askDevice()
        else permLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }

    @SuppressLint("MissingPermission")
    private fun askDevice() {
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) {
            statusView.text = "Active le Bluetooth puis appuie sur « Choisir l'adaptateur »."
            return
        }
        val last = prefs.getString("last_mac", null)
        val devices = adapter.bondedDevices
            .sortedWith(compareByDescending<BluetoothDevice> { it.address == last }.thenBy { it.name ?: "" })
        if (devices.isEmpty()) {
            statusView.text = "Aucun appareil associé. Associe d'abord l'adaptateur dans " +
                "Paramètres > Bluetooth (code 1234 ou 0000), puis reviens ici."
            return
        }
        val labels = devices.map {
            (if (it.address == last) "★ " else "") + (it.name ?: "Sans nom") + "\n" + it.address
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Quel adaptateur utiliser ?")
            .setItems(labels) { _, i -> connectTo(devices[i]) }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun resetScreen() {
        session?.shutdown()
        pendingRec = null
        valuesView.text = ""
        fileView.text = ""
    }

    private fun connectTo(device: BluetoothDevice) {
        resetScreen()
        prefs.edit().putString("last_mac", device.address).apply()
        session = ObdSession(applicationContext, device).also { it.start() }
    }

    private fun startDemo() {
        resetScreen()
        session = ObdSession(applicationContext, null, demo = true).also { it.start() }
    }

    // ---------- enregistrement ----------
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

    // ---------- anciens enregistrements ----------
    private fun showRecordings() {
        val list = Recordings.list(this)
        if (list.isEmpty()) {
            Toast.makeText(this, "Aucun enregistrement pour l'instant.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Mes enregistrements (${list.size})")
            .setItems(list.map { it.label }.toTypedArray()) { _, i -> recordingActions(list[i]) }
            .setNegativeButton("Fermer", null)
            .show()
    }

    private fun recordingActions(r: Recording) {
        AlertDialog.Builder(this)
            .setTitle(r.name)
            .setItems(arrayOf("Ouvrir avec…", "Partager…", "Supprimer")) { _, which ->
                when (which) {
                    0 -> Recordings.open(this, r)
                    1 -> Recordings.share(this, r)
                    2 -> confirmDelete(r)
                }
            }
            .setNegativeButton("Retour") { _, _ -> showRecordings() }
            .show()
    }

    private fun confirmDelete(r: Recording) {
        AlertDialog.Builder(this)
            .setTitle("Supprimer ce fichier ?")
            .setMessage(r.name)
            .setPositiveButton("Supprimer") { _, _ ->
                val ok = Recordings.delete(this, r)
                Toast.makeText(this, if (ok) "Fichier supprimé" else "Suppression impossible", Toast.LENGTH_SHORT).show()
                showRecordings()
            }
            .setNegativeButton("Annuler") { _, _ -> recordingActions(r) }
            .show()
    }

    // ---------- rafraîchissement de l'écran ----------
    private fun update() {
        val s = session
        if (s == null) {
            recBtn.isEnabled = false
            return
        }
        statusView.text = if (s.connected) "● ${s.status}  ·  ${s.protocolName}" else s.status

        // l'écran reste allumé tant que la session tourne (évite la mise en veille pendant un trajet)
        if (s.isAlive) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val target = pendingRec
        if (target != null && (s.recording == target || System.currentTimeMillis() - pendingSince > 6000)) {
            pendingRec = null
        }
        recBtn.isEnabled = s.connected && pendingRec == null
        recBtn.text = when {
            pendingRec != null -> "..."
            s.recording -> "■  ARRÊTER L'ENREGISTREMENT"
            else -> "●  DÉMARRER L'ENREGISTREMENT"
        }
        valuesView.text = s.snapshot.joinToString("\n") {
            String.format(Locale.US, "%-26s %9s %s", it.name, it.value, it.unit)
        }
        fileView.text =
            if (s.recording) "● REC  ${s.recLines} lignes  ·  ${s.recFileName}" else s.message
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        session?.shutdown()
        super.onDestroy()
    }
}
