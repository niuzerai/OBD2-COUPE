package com.coupeobd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.min
import kotlin.math.sin

data class Row(val name: String, val value: String, val unit: String)

class PidDef(
    val pid: Int,
    val name: String,
    val unit: String,
    val minBytes: Int,
    val slow: Boolean,
    val numeric: ((IntArray) -> Double)?,
    val text: ((IntArray) -> String)?
)

/** Paramètres OBD-II standard (mode 01), mêmes noms de colonnes que python-OBD. */
object Pids {
    private fun num(
        pid: Int, name: String, unit: String, minBytes: Int = 1, slow: Boolean = false,
        f: (IntArray) -> Double
    ) = PidDef(pid, name, unit, minBytes, slow, f, null)

    private fun word(d: IntArray): Int = d[0] * 256 + d[1]

    private fun fuelStatus(c: Int): String = when (c) {
        1 -> "Boucle ouverte : moteur froid"
        2 -> "Boucle fermee (sonde O2)"
        4 -> "Boucle ouverte : charge ou deceleration"
        8 -> "Boucle ouverte : defaut systeme"
        16 -> "Boucle fermee : defaut sonde"
        else -> "Inconnu ($c)"
    }

    val all: List<PidDef> = listOf(
        PidDef(0x03, "FUEL_STATUS", "", 1, true, null, { fuelStatus(it[0]) }),
        num(0x04, "ENGINE_LOAD", "%") { it[0] * 100.0 / 255 },
        num(0x05, "COOLANT_TEMP", "°C", slow = true) { it[0] - 40.0 },
        num(0x06, "SHORT_FUEL_TRIM_1", "%") { it[0] * 100.0 / 128 - 100 },
        num(0x07, "LONG_FUEL_TRIM_1", "%") { it[0] * 100.0 / 128 - 100 },
        num(0x08, "SHORT_FUEL_TRIM_2", "%") { it[0] * 100.0 / 128 - 100 },
        num(0x09, "LONG_FUEL_TRIM_2", "%") { it[0] * 100.0 / 128 - 100 },
        num(0x0A, "FUEL_PRESSURE", "kPa") { it[0] * 3.0 },
        num(0x0B, "INTAKE_PRESSURE", "kPa") { it[0].toDouble() },
        num(0x0C, "RPM", "tr/min", 2) { word(it) / 4.0 },
        num(0x0D, "SPEED", "km/h") { it[0].toDouble() },
        num(0x0E, "TIMING_ADVANCE", "°") { it[0] / 2.0 - 64 },
        num(0x0F, "INTAKE_TEMP", "°C", slow = true) { it[0] - 40.0 },
        num(0x10, "MAF", "g/s", 2) { word(it) / 100.0 },
        num(0x11, "THROTTLE_POS", "%") { it[0] * 100.0 / 255 },
        num(0x14, "O2_B1S1", "V") { it[0] / 200.0 },
        num(0x15, "O2_B1S2", "V") { it[0] / 200.0 },
        num(0x16, "O2_B1S3", "V") { it[0] / 200.0 },
        num(0x17, "O2_B1S4", "V") { it[0] / 200.0 },
        num(0x18, "O2_B2S1", "V") { it[0] / 200.0 },
        num(0x19, "O2_B2S2", "V") { it[0] / 200.0 },
        num(0x1F, "RUN_TIME", "s", 2, true) { word(it).toDouble() },
        num(0x21, "DISTANCE_W_MIL", "km", 2, true) { word(it).toDouble() },
        num(0x2F, "FUEL_LEVEL", "%", slow = true) { it[0] * 100.0 / 255 },
        num(0x30, "WARMUPS_SINCE_DTC_CLEAR", "", slow = true) { it[0].toDouble() },
        num(0x31, "DISTANCE_SINCE_DTC_CLEAR", "km", 2, true) { word(it).toDouble() },
        num(0x33, "BAROMETRIC_PRESSURE", "kPa", slow = true) { it[0].toDouble() },
        num(0x42, "CONTROL_MODULE_VOLTAGE", "V", 2, true) { word(it) / 1000.0 },
        num(0x43, "ABSOLUTE_LOAD", "%", 2) { word(it) * 100.0 / 255 },
        num(0x44, "COMMANDED_EQUIV_RATIO", "", 2) { word(it) / 32768.0 },
        num(0x45, "RELATIVE_THROTTLE_POS", "%") { it[0] * 100.0 / 255 },
        num(0x46, "AMBIANT_AIR_TEMP", "°C", slow = true) { it[0] - 40.0 },
        num(0x5C, "OIL_TEMP", "°C", slow = true) { it[0] - 40.0 }
    )
}

/**
 * Une session = une connexion à l'adaptateur ELM327 (Bluetooth classique SPP).
 * Tout se passe dans ce thread : connexion, initialisation, détection des paramètres,
 * lecture en boucle et enregistrement CSV. L'interface ne fait que lire les champs @Volatile.
 */
class ObdSession(
    private val context: Context,
    private val device: BluetoothDevice?,
    private val demo: Boolean = false
) : Thread("obd-session") {

    companion object {
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val SLOW_EVERY = 10 // les valeurs "lentes" (températures...) ne sont relues que tous les N tours
        // valeurs simulées en mode démo : les mêmes que ta vraie voiture expose
        val DEMO_NAMES = setOf(
            "FUEL_STATUS", "ENGINE_LOAD", "COOLANT_TEMP", "SHORT_FUEL_TRIM_1", "LONG_FUEL_TRIM_1",
            "RPM", "SPEED", "TIMING_ADVANCE", "INTAKE_TEMP", "MAF", "THROTTLE_POS",
            "O2_B1S1", "O2_B1S2", "DISTANCE_W_MIL"
        )
    }

    @Volatile var status = "Connexion..."
    @Volatile var connected = false
    @Volatile var protocolName = "-"
    @Volatile var snapshot: List<Row> = emptyList()
    @Volatile var recording = false
    @Volatile var recLines = 0
    @Volatile var recFileName = ""
    @Volatile var message = ""
    @Volatile private var stopFlag = false
    @Volatile private var recRequest = 0 // 1 = démarrer, 2 = arrêter

    private var socket: BluetoothSocket? = null
    private val recorder = CsvRecorder(context)

    fun startRecording() { recRequest = 1 }
    fun stopRecording() { recRequest = 2 }

    fun shutdown() {
        stopFlag = true
        try { socket?.close() } catch (e: IOException) { }
    }

    override fun run() {
        try {
            val supported: Set<Int>
            if (demo) {
                protocolName = "démo"
                supported = Pids.all.filter { it.name in DEMO_NAMES }.map { it.pid }.toSet()
            } else {
                openSocket()
                initElm()
                supported = detectPids()
            }
            connected = true
            status = if (demo) "Mode démo (valeurs simulées)" else "Connecté à la voiture"
            pollLoop(supported)
        } catch (e: Exception) {
            if (!stopFlag) status = "Erreur : ${e.message ?: e.javaClass.simpleName}"
        } finally {
            connected = false
            closeRecording()
            try { socket?.close() } catch (e: IOException) { }
            if (stopFlag) status = "Déconnecté"
        }
    }

    // ---------- Bluetooth ----------
    @SuppressLint("MissingPermission")
    private fun openSocket() {
        val dev = device ?: throw IOException("Aucun adaptateur choisi")
        status = "Connexion à ${dev.name ?: dev.address}..."
        var s: BluetoothSocket? = null
        try {
            s = dev.createRfcommSocketToServiceRecord(SPP)
            s.connect()
        } catch (first: IOException) {
            try { s?.close() } catch (e: IOException) { }
            try {
                // méthode de secours qui aide avec certains adaptateurs ELM327
                val m = dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                s = m.invoke(dev, 1) as BluetoothSocket
                s.connect()
            } catch (second: Exception) {
                throw IOException("Connexion Bluetooth impossible (adaptateur branché et à portée ?)")
            }
        }
        socket = s
    }

    // ---------- ELM327 ----------
    /** Envoie une commande et attend l'invite '>' de l'ELM327. Renvoie null si rien n'arrive à temps. */
    private fun send(cmd: String, timeoutMs: Long): String? {
        val s = socket ?: throw IOException("Pas de connexion")
        val input = s.inputStream
        val output = s.outputStream
        while (input.available() > 0) input.read() // vide les restes d'une réponse précédente
        output.write((cmd + "\r").toByteArray())
        output.flush()
        val sb = StringBuilder()
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (stopFlag) throw IOException("Arrêt demandé")
            if (input.available() > 0) {
                val b = input.read()
                if (b < 0) throw IOException("Connexion fermée par l'adaptateur")
                val c = b.toChar()
                if (c == '>') return sb.toString()
                sb.append(c)
            } else {
                Thread.sleep(8)
            }
        }
        return null
    }

    /** Garde uniquement les lignes hexadécimales (enlève SEARCHING..., NO DATA, etc.). */
    private fun cleanLines(resp: String): List<String> =
        resp.split('\r', '\n')
            .map { it.trim().replace(" ", "") }
            .filter { line -> line.isNotEmpty() && line.all { c -> c.isDigit() || c in 'A'..'F' } }

    private fun initElm() {
        status = "Initialisation de l'adaptateur..."
        send("ATZ", 5000)
        Thread.sleep(200)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")) send(c, 3000)
        status = "Recherche du calculateur (contact mis ?)..."
        val r = send("0100", 25000)
        val ok = r != null && cleanLines(r).any { it.startsWith("4100") }
        if (!ok) throw IOException("Le calculateur ne répond pas (contact mis ? bon adaptateur ?)")
        val p = send("ATDP", 3000)
        protocolName = p?.split('\r', '\n')
            ?.map { it.trim() }
            ?.firstOrNull { it.isNotEmpty() }
            ?.removePrefix("AUTO, ") ?: "-"
    }

    /** Lit les masques 0100, 0120, 0140... pour savoir ce que la voiture supporte vraiment. */
    private fun detectPids(): Set<Int> {
        status = "Détection des paramètres supportés..."
        val supported = HashSet<Int>()
        var base = 0x00
        while (base <= 0xC0) {
            val d = queryBytes(base, 4) ?: break
            val mask = (d[0].toLong() shl 24) or (d[1].toLong() shl 16) or
                (d[2].toLong() shl 8) or d[3].toLong()
            for (i in 1..32) {
                if (((mask shr (32 - i)) and 1L) == 1L) supported.add(base + i)
            }
            if (!supported.contains(base + 0x20)) break
            base += 0x20
        }
        return supported
    }

    /** Mode 01 : renvoie les octets de données du paramètre, ou null s'il n'y a pas de réponse. */
    private fun queryBytes(pid: Int, minBytes: Int): IntArray? {
        val resp = send(String.format("01%02X", pid), 8000) ?: return null
        val prefix = String.format("41%02X", pid)
        for (line in cleanLines(resp)) {
            if (!line.startsWith(prefix)) continue
            val hex = line.substring(prefix.length)
            if (hex.length < minBytes * 2) continue
            val bytes = IntArray(hex.length / 2)
            var ok = true
            for (i in bytes.indices) {
                val b = hex.substring(i * 2, i * 2 + 2).toIntOrNull(16)
                if (b == null) { ok = false; break }
                bytes[i] = b
            }
            if (ok) return bytes
        }
        return null
    }

    // ---------- Lecture en boucle + enregistrement ----------
    private fun fmt(v: Double): String {
        var s = String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')
        if (s == "-0" || s.isEmpty()) s = "0"
        return s
    }

    private fun pollLoop(supported: Set<Int>) {
        val defs = Pids.all.filter { supported.contains(it.pid) }
        if (defs.isEmpty()) throw IOException("Aucun paramètre lisible détecté")
        val columns = defs.map { it.name } + "ELM_VOLTAGE"
        val csv = HashMap<String, String>()
        val shown = LinkedHashMap<String, Row>()
        var cycle = 0
        var misses = 0
        while (!stopFlag) {
            for (d in defs) {
                if (stopFlag) break
                handleRecRequest(columns)
                if (d.slow && cycle % SLOW_EVERY != 0) continue
                val value = readValue(d)
                if (value == null) {
                    misses++
                    if (misses >= 20) throw IOException("Connexion perdue : plus de réponse de la voiture")
                    continue
                }
                misses = 0
                csv[d.name] = if (d.numeric != null) value.replace('.', ',') else value
                shown[d.name] = Row(d.name, value, d.unit)
                snapshot = shown.values.toList()
            }
            if (!stopFlag && cycle % SLOW_EVERY == 0) {
                val v: String? = if (demo) "13.8" else {
                    val r = send("ATRV", 3000)
                    r?.let {
                        Regex("([0-9]+(?:\\.[0-9]+)?)V").find(it.replace(" ", ""))?.groupValues?.get(1)
                    }
                }
                if (v != null) {
                    csv["ELM_VOLTAGE"] = v.replace('.', ',')
                    shown["ELM_VOLTAGE"] = Row("ELM_VOLTAGE", v, "V")
                    snapshot = shown.values.toList()
                }
            }
            if (recorder.isOpen) {
                try {
                    val heure = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
                    recorder.writeRow(listOf(heure) + columns.map { csv[it] ?: "" })
                    recLines = recorder.lines
                } catch (e: IOException) {
                    message = "Erreur d'écriture : ${e.message}"
                    closeRecording()
                }
            }
            cycle++
        }
    }

    /** Valeur formatée d'un paramètre, ou null s'il n'y a pas de réponse. */
    private fun readValue(d: PidDef): String? {
        if (demo) {
            sleep(60) // imite la lenteur de la vraie voiture
            return demoValue(d)
        }
        val data = queryBytes(d.pid, d.minBytes) ?: return null
        return d.numeric?.let { fmt(it(data)) } ?: d.text?.invoke(data) ?: ""
    }

    private val demoStart = System.currentTimeMillis()

    private fun demoValue(d: PidDef): String {
        val t = (System.currentTimeMillis() - demoStart) / 1000.0
        val s = (sin(t / 3) + 1) / 2
        val v: Double = when (d.name) {
            "RPM" -> 900 + 5200 * Math.pow(s, 1.5)
            "SPEED" -> 10 + 170 * s
            "COOLANT_TEMP" -> min(92.0, 40 + t * 2)
            "THROTTLE_POS" -> 8 + 70 * s
            "ENGINE_LOAD" -> 20 + 65 * s
            "SHORT_FUEL_TRIM_1" -> 4 * sin(t)
            "LONG_FUEL_TRIM_1" -> -2 + sin(t / 5)
            "TIMING_ADVANCE" -> 10 + 25 * s
            "MAF" -> 3 + 40 * s
            "INTAKE_TEMP" -> 28.0
            "O2_B1S1" -> 0.45 + 0.4 * sin(t * 2)
            "O2_B1S2" -> 0.6 + 0.2 * sin(t / 2)
            "DISTANCE_W_MIL" -> 193.0
            "FUEL_STATUS" -> return if (t < 6) "Boucle ouverte : moteur froid" else "Boucle fermee (sonde O2)"
            else -> 0.0
        }
        return fmt(v)
    }

    private fun handleRecRequest(columns: List<String>) {
        when (recRequest) {
            1 -> {
                recRequest = 0
                try {
                    recorder.open(columns)
                    recording = true
                    recLines = 0
                    recFileName = recorder.fileName
                    message = ""
                } catch (e: Exception) {
                    message = "Erreur fichier : ${e.message}"
                }
            }
            2 -> {
                recRequest = 0
                closeRecording()
            }
        }
    }

    private fun closeRecording() {
        if (recorder.isOpen) {
            val n = recorder.lines
            val name = recorder.fileName
            recorder.close()
            message = "Enregistrement terminé : Téléchargements/CoupeOBD/$name ($n lignes)"
        }
        recording = false
    }
}
