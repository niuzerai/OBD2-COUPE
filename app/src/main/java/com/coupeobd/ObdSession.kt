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
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

data class Row(val name: String, val value: String, val unit: String)

data class TimeSample(val timeMs: Long, val value: Double)

enum class PidCategory(val label: String) {
    CLASSIC("Classique"),
    MECHANICAL("Mécanique"),
    ELECTRONIC("Électronique")
}

class PidDef(
    val pid: Int,
    val name: String,
    val labelFr: String,
    val unit: String,
    val category: PidCategory,
    val minBytes: Int,
    val slow: Boolean,
    val numeric: ((IntArray) -> Double)?,
    val text: ((IntArray) -> String)?
)

object Pids {
    private fun num(
        pid: Int,
        name: String,
        labelFr: String,
        unit: String,
        category: PidCategory,
        minBytes: Int = 1,
        slow: Boolean = false,
        f: (IntArray) -> Double
    ) = PidDef(pid, name, labelFr, unit, category, minBytes, slow, f, null)

    private fun word(d: IntArray): Int = d[0] * 256 + d[1]

    private fun fuelStatus(c: Int): String = when (c) {
        1 -> "Boucle ouverte : moteur froid"
        2 -> "Boucle fermee (sonde O2)"
        4 -> "Boucle ouverte : charge ou deceleration"
        8 -> "Boucle ouverte : defaut systeme"
        16 -> "Boucle fermee : defaut sonde"
        else -> "Inconnu ($c)"
    }

    private fun obdStandard(c: Int): String = when (c) {
        1 -> "OBD-II (CARB)"
        2 -> "OBD (EPA)"
        3 -> "OBD + OBD-II"
        4 -> "OBD-I"
        6 -> "EOBD (Europe)"
        7 -> "EOBD + OBD-II"
        8 -> "EOBD + OBD"
        9 -> "EOBD + OBD + OBD-II"
        else -> "Norme ($c)"
    }

    val all: List<PidDef> = listOf(
        PidDef(0x03, "FUEL_STATUS", "État carburant", "", PidCategory.ELECTRONIC, 1, true, null, { fuelStatus(it[0]) }),
        num(0x04, "ENGINE_LOAD", "Charge moteur", "%", PidCategory.CLASSIC, 1, false) { it[0] * 100.0 / 255.0 },
        num(0x05, "COOLANT_TEMP", "Température eau", "°C", PidCategory.CLASSIC, 1, true) { it[0] - 40.0 },
        num(0x06, "SHORT_FUEL_TRIM_1", "Correction court terme B1", "%", PidCategory.ELECTRONIC, 1, false) { it[0] * 100.0 / 128.0 - 100.0 },
        num(0x07, "LONG_FUEL_TRIM_1", "Correction long terme B1", "%", PidCategory.ELECTRONIC, 1, true) { it[0] * 100.0 / 128.0 - 100.0 },
        num(0x08, "SHORT_FUEL_TRIM_2", "Correction court terme B2", "%", PidCategory.ELECTRONIC, 1, false) { it[0] * 100.0 / 128.0 - 100.0 },
        num(0x09, "LONG_FUEL_TRIM_2", "Correction long terme B2", "%", PidCategory.ELECTRONIC, 1, true) { it[0] * 100.0 / 128.0 - 100.0 },
        num(0x0A, "FUEL_PRESSURE", "Pression carburant", "kPa", PidCategory.MECHANICAL, 1, false) { it[0] * 3.0 },
        num(0x0B, "INTAKE_PRESSURE", "Pression admission / MAP", "kPa", PidCategory.MECHANICAL, 1, false) { it[0].toDouble() },
        num(0x0C, "RPM", "Régime moteur", "tr/min", PidCategory.CLASSIC, 2, false) { word(it) / 4.0 },
        num(0x0D, "SPEED", "Vitesse véhicule", "km/h", PidCategory.CLASSIC, 1, false) { it[0].toDouble() },
        num(0x0E, "TIMING_ADVANCE", "Avance allumage", "°", PidCategory.MECHANICAL, 1, false) { it[0] / 2.0 - 64.0 },
        num(0x0F, "INTAKE_TEMP", "Température air admission", "°C", PidCategory.MECHANICAL, 1, true) { it[0] - 40.0 },
        num(0x10, "MAF", "Débit d'air MAF", "g/s", PidCategory.MECHANICAL, 2, false) { word(it) / 100.0 },
        num(0x11, "THROTTLE_POS", "Ouverture papillon", "%", PidCategory.CLASSIC, 1, false) { it[0] * 100.0 / 255.0 },
        num(0x14, "O2_B1S1", "Sonde lambda B1S1", "V", PidCategory.ELECTRONIC, 1, false) { it[0] / 200.0 },
        num(0x15, "O2_B1S2", "Sonde lambda B1S2", "V", PidCategory.ELECTRONIC, 1, false) { it[0] / 200.0 },
        num(0x16, "O2_B1S3", "Sonde lambda B1S3", "V", PidCategory.ELECTRONIC, 1, true) { it[0] / 200.0 },
        num(0x17, "O2_B1S4", "Sonde lambda B1S4", "V", PidCategory.ELECTRONIC, 1, true) { it[0] / 200.0 },
        num(0x18, "O2_B2S1", "Sonde lambda B2S1", "V", PidCategory.ELECTRONIC, 1, false) { it[0] / 200.0 },
        num(0x19, "O2_B2S2", "Sonde lambda B2S2", "V", PidCategory.ELECTRONIC, 1, false) { it[0] / 200.0 },
        PidDef(0x1C, "OBD_STANDARD", "Norme OBD", "", PidCategory.ELECTRONIC, 1, true, null, { obdStandard(it[0]) }),
        num(0x1F, "RUN_TIME", "Temps moteur tournant", "s", PidCategory.MECHANICAL, 2, true) { word(it).toDouble() },
        num(0x21, "DISTANCE_W_MIL", "Distance avec voyant MIL", "km", PidCategory.ELECTRONIC, 2, true) { word(it).toDouble() },
        num(0x23, "FUEL_RAIL_PRESSURE", "Pression rampe carburant", "kPa", PidCategory.MECHANICAL, 2, false) { word(it) * 10.0 },
        num(0x2F, "FUEL_LEVEL", "Niveau carburant", "%", PidCategory.CLASSIC, 1, true) { it[0] * 100.0 / 255.0 },
        num(0x30, "WARMUPS_SINCE_DTC_CLEAR", "Chauffes depuis effacement", "", PidCategory.ELECTRONIC, 1, true) { it[0].toDouble() },
        num(0x31, "DISTANCE_SINCE_DTC_CLEAR", "Distance depuis effacement", "km", PidCategory.ELECTRONIC, 2, true) { word(it).toDouble() },
        num(0x33, "BAROMETRIC_PRESSURE", "Pression atmosphérique", "kPa", PidCategory.MECHANICAL, 1, true) { it[0].toDouble() },
        num(0x3C, "CATALYST_TEMP_B1S1", "Température cata B1S1", "°C", PidCategory.MECHANICAL, 2, true) { word(it) / 10.0 - 40.0 },
        num(0x42, "CONTROL_MODULE_VOLTAGE", "Tension calculateur ECU", "V", PidCategory.ELECTRONIC, 2, true) { word(it) / 1000.0 },
        num(0x43, "ABSOLUTE_LOAD", "Charge absolue", "%", PidCategory.CLASSIC, 2, false) { word(it) * 100.0 / 255.0 },
        num(0x44, "COMMANDED_EQUIV_RATIO", "Richesse commandée", "", PidCategory.ELECTRONIC, 2, false) { word(it) / 32768.0 },
        num(0x45, "RELATIVE_THROTTLE_POS", "Papillon relatif", "%", PidCategory.CLASSIC, 1, false) { it[0] * 100.0 / 255.0 },
        num(0x46, "AMBIANT_AIR_TEMP", "Température air ambiant", "°C", PidCategory.MECHANICAL, 1, true) { it[0] - 40.0 },
        num(0x47, "THROTTLE_POS_B", "Position papillon B", "%", PidCategory.MECHANICAL, 1, false) { it[0] * 100.0 / 255.0 },
        num(0x49, "ACCEL_PEDAL_D", "Pédale accélérateur D", "%", PidCategory.CLASSIC, 1, false) { it[0] * 100.0 / 255.0 },
        num(0x4A, "ACCEL_PEDAL_E", "Pédale accélérateur E", "%", PidCategory.MECHANICAL, 1, false) { it[0] * 100.0 / 255.0 },
        num(0x52, "ETHANOL_FUEL_PERCENT", "Taux éthanol", "%", PidCategory.ELECTRONIC, 1, true) { it[0] * 100.0 / 255.0 },
        num(0x5C, "OIL_TEMP", "Température huile", "°C", PidCategory.MECHANICAL, 1, true) { it[0] - 40.0 },
        num(0x5E, "ENGINE_FUEL_RATE", "Débit carburant", "L/h", PidCategory.MECHANICAL, 2, false) { word(it) / 20.0 }
    )

    val byName: Map<String, PidDef> = all.associateBy { it.name }
}

class ObdSession(
    private val context: Context,
    private val device: BluetoothDevice?,
    private val demo: Boolean = false,
    private val selectedRecordPids: Set<String>? = null,
    private val activeCategoryProvider: (() -> PidCategory)? = null,
    private val customPidsProvider: (() -> Set<String>)? = null
) : Thread("obd-session") {

    companion object {
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val SLOW_EVERY = 8
        const val MAX_HISTORY_MS = 600_000L // 10 minutes max en mémoire

        val DEMO_NAMES = setOf(
            "FUEL_STATUS", "ENGINE_LOAD", "COOLANT_TEMP", "SHORT_FUEL_TRIM_1", "LONG_FUEL_TRIM_1",
            "FUEL_PRESSURE", "INTAKE_PRESSURE", "RPM", "SPEED", "TIMING_ADVANCE", "INTAKE_TEMP",
            "MAF", "THROTTLE_POS", "O2_B1S1", "O2_B1S2", "RUN_TIME", "DISTANCE_W_MIL",
            "FUEL_LEVEL", "BAROMETRIC_PRESSURE", "CONTROL_MODULE_VOLTAGE", "ABSOLUTE_LOAD",
            "AMBIANT_AIR_TEMP", "OIL_TEMP", "ENGINE_FUEL_RATE"
        )
    }

    @Volatile var status = "Connexion..."
    @Volatile var connected = false
    @Volatile var reconnecting = false
    @Volatile var lastErrorHint = ""
    @Volatile var protocolName = "-"
    @Volatile var snapshot: List<Row> = emptyList()
    @Volatile var scannableNames: List<String> = emptyList()
    @Volatile var recordableNames: List<String> = emptyList()
    @Volatile var recording = false
    @Volatile var recLines = 0
    @Volatile var recFileName = ""
    @Volatile var message = ""
    @Volatile private var stopFlag = false
    @Volatile private var recRequest = 0

    private val historyMap = ConcurrentHashMap<String, ArrayList<TimeSample>>()
    private val latestNumericMap = ConcurrentHashMap<String, Double>()
    private val latestTextMap = ConcurrentHashMap<String, String>()
    private val failedCounts = HashMap<String, Int>()
    private val verifiedRecordable = LinkedHashSet<String>()

    private var socket: BluetoothSocket? = null
    private val recorder = CsvRecorder(context)

    fun startRecording() { recRequest = 1 }
    fun stopRecording() { recRequest = 2 }

    fun getHistory(name: String, windowMs: Long): List<TimeSample> {
        val list = historyMap[name] ?: return emptyList()
        val now = System.currentTimeMillis()
        synchronized(list) {
            return list.filter { now - it.timeMs <= windowMs }
        }
    }

    fun getLatestNumeric(name: String): Double? = latestNumericMap[name]
    fun getLatestText(name: String): String? = latestTextMap[name]

    fun shutdown() {
        stopFlag = true
        try { socket?.close() } catch (_: IOException) { }
    }

    override fun run() {
        try {
            val supported: Set<Int>
            if (demo) {
                protocolName = "Mode Démo"
                lastErrorHint = ""
                supported = Pids.all.filter { it.name in DEMO_NAMES }.map { it.pid }.toSet()
                scannableNames = Pids.all.filter { it.pid in supported }.map { it.name }
                recordableNames = scannableNames
            } else {
                openSocket()
                initElm()
                supported = detectPids()
                scannableNames = Pids.all.filter { it.pid in supported }.map { it.name }
                recordableNames = scannableNames
                lastErrorHint = ""
            }
            connected = true
            status = if (demo) "Mode démo actif" else "Connecté à la voiture"
            pollLoop(supported)
        } catch (e: Exception) {
            if (!stopFlag) {
                lastErrorHint = "Erreur : vérifiez que le contact est mis ou que le moteur est démarré, puis réessayez."
                status = "Erreur : ${e.message ?: e.javaClass.simpleName}"
            }
        } finally {
            connected = false
            reconnecting = false
            closeRecording()
            try { socket?.close() } catch (_: IOException) { }
            if (stopFlag) status = "Déconnecté"
        }
    }

    @SuppressLint("MissingPermission")
    private fun openSocket() {
        val dev = device ?: throw IOException("Aucun adaptateur choisi")
        status = "Connexion à ${dev.name ?: dev.address}..."
        var s: BluetoothSocket? = null
        try {
            s = dev.createRfcommSocketToServiceRecord(SPP)
            s.connect()
        } catch (_: IOException) {
            try { s?.close() } catch (_: IOException) { }
            try {
                val m = dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                s = m.invoke(dev, 1) as BluetoothSocket
                s.connect()
            } catch (_: Exception) {
                throw IOException("Connexion Bluetooth impossible")
            }
        }
        socket = s
    }

    private fun send(cmd: String, timeoutMs: Long): String? {
        val s = socket ?: throw IOException("Pas de connexion")
        val input = s.inputStream
        val output = s.outputStream
        while (input.available() > 0) input.read()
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
                Thread.sleep(4)
            }
        }
        return null
    }

    private fun cleanLines(resp: String): List<String> =
        resp.split('\r', '\n')
            .map { it.trim().replace(" ", "") }
            .filter { line -> line.isNotEmpty() && line.all { c -> c.isDigit() || c in 'A'..'F' } }

    private fun initElm() {
        status = "Initialisation de l'adaptateur..."
        send("ATZ", 4500)
        Thread.sleep(150)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0", "ATST25")) {
            send(c, 2000)
        }
        status = "Recherche du calculateur..."
        val r = send("0100", 12000)
        val ok = r != null && cleanLines(r).any { it.startsWith("4100") }
        if (!ok) {
            throw IOException("Le calculateur ne répond pas")
        }
        val p = send("ATDP", 2000)
        protocolName = p?.split('\r', '\n')
            ?.map { it.trim() }
            ?.firstOrNull { it.isNotEmpty() }
            ?.removePrefix("AUTO, ") ?: "-"
    }

    private fun detectPids(): Set<Int> {
        status = "Détection des paramètres scannables..."
        val supported = HashSet<Int>()
        var base = 0x00
        while (base <= 0xC0) {
            val d = queryBytes(base, 4, timeoutMs = 3500) ?: break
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

    private fun queryBytes(pid: Int, minBytes: Int, timeoutMs: Long = 2200): IntArray? {
        val resp = send(String.format("01%02X", pid), timeoutMs) ?: return null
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

    private fun fmt(v: Double): String {
        var s = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
        if (s == "-0" || s.isEmpty()) s = "0"
        return s
    }

    private fun recordSample(name: String, numericVal: Double?, textVal: String?) {
        val now = System.currentTimeMillis()
        if (numericVal != null && numericVal.isFinite()) {
            latestNumericMap[name] = numericVal
            val q = historyMap.computeIfAbsent(name) { ArrayList(256) }
            synchronized(q) {
                q.add(TimeSample(now, numericVal))
                while (q.isNotEmpty() && now - q.first().timeMs > MAX_HISTORY_MS) {
                    q.removeAt(0)
                }
            }
        }
        if (textVal != null) {
            latestTextMap[name] = textVal
        }
    }

    private fun prioritizedDefs(supportedDefs: List<PidDef>, cycle: Int): List<PidDef> {
        val activeCat = activeCategoryProvider?.invoke()
        val customSet = customPidsProvider?.invoke().orEmpty()
        val recSet = selectedRecordPids

        val highPriorityNames = LinkedHashSet<String>()
        if (activeCat != null) {
            supportedDefs.filter { it.category == activeCat }.forEach { highPriorityNames.add(it.name) }
        }
        highPriorityNames.addAll(customSet)
        if (recSet != null) {
            highPriorityNames.addAll(recSet)
        } else {
            supportedDefs.forEach { highPriorityNames.add(it.name) }
        }

        val fastHigh = supportedDefs.filter { it.name in highPriorityNames && !it.slow }
        val others = supportedDefs.filter { it.name !in highPriorityNames && !it.slow }
        val slowDefs = if (cycle % SLOW_EVERY == 0) supportedDefs.filter { it.slow } else emptyList()

        return (fastHigh + slowDefs + others).filter { def ->
            val fails = failedCounts[def.name] ?: 0
            fails < 6 || cycle % 12 == 0
        }
    }

    private fun pollLoop(supported: Set<Int>) {
        val defs = Pids.all.filter { supported.contains(it.pid) }
        if (defs.isEmpty()) throw IOException("Aucun paramètre lisible détecté")

        val activeRecordColumns = if (selectedRecordPids.isNullOrEmpty()) {
            defs.map { it.name } + "ELM_VOLTAGE"
        } else {
            val filtered = defs.map { it.name }.filter { it in selectedRecordPids }
            (if (filtered.isEmpty()) defs.map { it.name } else filtered) +
                if ("ELM_VOLTAGE" in selectedRecordPids || selectedRecordPids.isEmpty()) listOf("ELM_VOLTAGE") else emptyList()
        }

        val csv = HashMap<String, String>()
        val shown = LinkedHashMap<String, Row>()
        var cycle = 0
        var consecutiveMisses = 0

        while (!stopFlag) {
            val ordered = prioritizedDefs(defs, cycle)
            for (d in ordered) {
                if (stopFlag) break
                handleRecRequest(activeRecordColumns)

                val value = readValue(d)
                if (value == null) {
                    failedCounts[d.name] = (failedCounts[d.name] ?: 0) + 1
                    consecutiveMisses++
                    if (!demo && consecutiveMisses >= 15) {
                        val recovered = tryReconnectWhileRecording()
                        if (!recovered) return
                        consecutiveMisses = 0
                        break
                    }
                    continue
                }

                consecutiveMisses = 0
                failedCounts[d.name] = 0
                if (d.name !in verifiedRecordable) {
                    verifiedRecordable.add(d.name)
                    recordableNames = verifiedRecordable.toList()
                }

                val numVal = d.numeric?.let { value.toDoubleOrNull() }
                recordSample(d.name, numVal, if (d.numeric == null) value else null)

                csv[d.name] = if (d.numeric != null) value.replace('.', ',') else value
                shown[d.name] = Row(d.name, value, d.unit)
                snapshot = shown.values.toList()

                if (recorder.isOpen) {
                    writeCurrentCsvRow(activeRecordColumns, csv)
                }
            }

            if (!stopFlag && cycle % SLOW_EVERY == 0) {
                val v: String? = if (demo) "13.8" else {
                    val r = send("ATRV", 1500)
                    r?.let {
                        Regex("([0-9]+(?:\\.[0-9]+)?)V").find(it.replace(" ", ""))?.groupValues?.get(1)
                    }
                }
                if (v != null) {
                    v.toDoubleOrNull()?.let { recordSample("ELM_VOLTAGE", it, null) }
                    csv["ELM_VOLTAGE"] = v.replace('.', ',')
                    shown["ELM_VOLTAGE"] = Row("ELM_VOLTAGE", v, "V")
                    snapshot = shown.values.toList()
                    if ("ELM_VOLTAGE" !in verifiedRecordable) {
                        verifiedRecordable.add("ELM_VOLTAGE")
                        recordableNames = verifiedRecordable.toList()
                    }
                }
            }
            cycle++
        }
    }

    private fun writeCurrentCsvRow(columns: List<String>, csv: Map<String, String>) {
        try {
            val heure = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
            recorder.writeRow(listOf(heure) + columns.map { csv[it] ?: "" })
            recLines = recorder.lines
        } catch (e: IOException) {
            message = "Erreur écriture CSV : ${e.message}"
            closeRecording()
        }
    }

    private fun tryReconnectWhileRecording(): Boolean {
        val wasRecording = recorder.isOpen
        reconnecting = true
        connected = false
        status = "Connexion coupée — reconnexion en cours..."
        try { socket?.close() } catch (_: IOException) { }

        for (attempt in 1..4) {
            if (stopFlag) break
            status = "Reconnexion ($attempt/4)..."
            try {
                Thread.sleep(1000L * attempt)
                openSocket()
                initElm()
                connected = true
                reconnecting = false
                status = "Reconnecté à la voiture"
                return true
            } catch (_: Exception) {
                try { socket?.close() } catch (_: IOException) { }
            }
        }

        reconnecting = false
        if (wasRecording) {
            closeRecording()
            message = "Connexion perdue : enregistrement sauvegardé (${recFileName})"
        }
        status = "Déconnecté"
        lastErrorHint = "Connexion coupée : vérifiez le contact / moteur ou réessayez."
        return false
    }

    private fun readValue(d: PidDef): String? {
        if (demo) {
            sleep(25)
            return demoValue(d)
        }
        val timeout = if ((failedCounts[d.name] ?: 0) > 2) 900L else 1800L
        val data = queryBytes(d.pid, d.minBytes, timeout) ?: return null
        return d.numeric?.let { fmt(it(data)) } ?: d.text?.invoke(data) ?: ""
    }

    private val demoStart = System.currentTimeMillis()

    private fun demoValue(d: PidDef): String {
        val t = (System.currentTimeMillis() - demoStart) / 1000.0
        val s = (sin(t / 3.0) + 1.0) / 2.0
        val v: Double = when (d.name) {
            "RPM" -> 900.0 + 5200.0 * s.pow(1.5)
            "SPEED" -> 10.0 + 170.0 * s
            "COOLANT_TEMP" -> min(95.0, 45.0 + t * 1.5)
            "THROTTLE_POS" -> 8.0 + 75.0 * s
            "ENGINE_LOAD" -> 20.0 + 68.0 * s
            "SHORT_FUEL_TRIM_1" -> 4.5 * sin(t * 1.7)
            "LONG_FUEL_TRIM_1" -> -1.5 + sin(t / 4.0)
            "FUEL_PRESSURE" -> 320.0 + 40.0 * s
            "INTAKE_PRESSURE" -> 35.0 + 68.0 * s
            "TIMING_ADVANCE" -> 12.0 + 22.0 * s
            "INTAKE_TEMP" -> 27.0 + 4.0 * sin(t / 6.0)
            "MAF" -> 4.0 + 42.0 * s
            "O2_B1S1" -> 0.48 + 0.42 * sin(t * 2.5)
            "O2_B1S2" -> 0.62 + 0.15 * sin(t / 2.0)
            "RUN_TIME" -> t
            "DISTANCE_W_MIL" -> 193.0
            "FUEL_LEVEL" -> 64.0
            "BAROMETRIC_PRESSURE" -> 101.0
            "CONTROL_MODULE_VOLTAGE" -> 14.1 + 0.2 * sin(t)
            "ABSOLUTE_LOAD" -> 25.0 + 60.0 * s
            "AMBIANT_AIR_TEMP" -> 21.0
            "OIL_TEMP" -> min(104.0, 50.0 + t * 1.2)
            "ENGINE_FUEL_RATE" -> 1.2 + 16.0 * s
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
            message = "Enregistrement sauvegardé : Téléchargements/CoupeOBD/$name ($n lignes)"
        }
        recording = false
    }
}