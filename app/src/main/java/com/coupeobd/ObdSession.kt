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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class Link { IDLE, CONNECTING, CONNECTED, RECONNECTING, ERROR }

/** Résultat d'une détection de capacité (lecture seule). */
class CapResult(val title: String, val ok: Boolean, val detail: String)

/** Historique d'une valeur (sert aux courbes). */
class Series {
    private val pts = ArrayDeque<Pair<Long, Double>>()

    @Synchronized
    fun add(t: Long, v: Double) {
        pts.addLast(t to v)
        while (pts.isNotEmpty() && pts.first().first < t - KEEP_MS) pts.removeFirst()
    }

    @Synchronized
    fun since(t0: Long): List<Pair<Long, Double>> = pts.filter { it.first >= t0 }

    companion object { const val KEEP_MS = 11 * 60_000L }
}

/**
 * Une session = une connexion à l'adaptateur ELM327 (Bluetooth classique SPP) ou le mode démo.
 * Tout se passe dans ce thread : connexion, détection des paramètres, lecture en boucle,
 * reconnexion automatique et enregistrement CSV. L'interface lit seulement les champs publics.
 */
class ObdSession(
    private val context: Context,
    private val device: BluetoothDevice?,
    val demo: Boolean,
    private val batching: Boolean
) : Thread("obd-session") {

    companion object {
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val SLOW_EVERY = 10
        const val RECONNECT_TRIES = 5
        val CORE = setOf(
            "RPM", "SPEED", "THROTTLE_POS", "ENGINE_LOAD", "MAF", "SHORT_FUEL_TRIM_1", "LONG_FUEL_TRIM_1",
            "SHORT_FUEL_TRIM_2", "LONG_FUEL_TRIM_2", "O2_B1S1", "O2_B1S2", "O2_B2S1", "O2_B2S2",
            "TIMING_ADVANCE", "INTAKE_PRESSURE"
        )
        val DEMO_NAMES = setOf(
            "FUEL_STATUS", "ENGINE_LOAD", "COOLANT_TEMP", "SHORT_FUEL_TRIM_1", "LONG_FUEL_TRIM_1",
            "RPM", "SPEED", "TIMING_ADVANCE", "INTAKE_TEMP", "MAF", "THROTTLE_POS",
            "O2_B1S1", "O2_B1S2", "DISTANCE_W_MIL"
        )
    }

    @Volatile var link = Link.CONNECTING
    @Volatile var status = "Connexion..."
    @Volatile var detail = ""
    @Volatile var protocolName = "-"
    @Volatile var defs: List<PidDef> = emptyList()
    @Volatile var rate = 0.0
    @Volatile var recording = false
    @Volatile var recLines = 0
    @Volatile var recFileName = ""
    @Volatile var message = ""
    @Volatile var caps: List<CapResult> = emptyList()
    @Volatile var capsBusy = false
    @Volatile private var capsRequest = false
    @Volatile var earlyReturn = false                // réponse anticipée de l'ELM327 (réglage)
    @Volatile var focus: Set<String> = emptySet()   // valeurs affichées à l'écran : lues en priorité
    @Volatile var speedMode = 1                      // 0 = tout à chaque tour, 1 = équilibré, 2 = rapide
    @Volatile private var stopFlag = false
    @Volatile private var recRequest = 0 // 1 = démarrer, 2 = arrêter

    val values = ConcurrentHashMap<String, String>()
    val series = ConcurrentHashMap<String, Series>()

    private var socket: BluetoothSocket? = null
    private val recorder = CsvRecorder(context)
    private val csv = HashMap<String, String>()
    private var byPid: Map<Int, PidDef> = emptyMap()
    private var columns: List<String> = emptyList()
    private var cycle = 0
    private var misses = 0
    private var batchSize = 1
    private var batchFail = 0
    private val startMs = System.currentTimeMillis()
    private var recStartMs = 0L
    private var liveStartMs = 0L
    private var lastProto = "0"
    private var reads = 0L
    private var prevSpeed: Double? = null
    private var prevSpeedT = 0L

    /** Paramètres disponibles, y compris la tension batterie mesurée par l'adaptateur. */
    fun allDefs(): List<PidDef> = defs + Pids.elm + Pids.calc

    fun requestCaps() { caps = emptyList(); capsBusy = true; capsRequest = true }
    fun startRecording() { recRequest = 1 }
    fun stopRecording() { recRequest = 2 }

    // --- tâches exclusives demandées par d'autres modules (ex. défauts moteur) : exécutées ici, une à la fois ---
    private val jobs = java.util.concurrent.ConcurrentLinkedQueue<(ElmPort) -> Unit>()
    private val port = object : ElmPort {
        override val demo: Boolean get() = this@ObdSession.demo
        override val isCan: Boolean get() = protocolName.contains("CAN")
        override fun send(cmd: String, timeoutMs: Long): String? = this@ObdSession.send(cmd, timeoutMs)
    }

    fun submit(job: (ElmPort) -> Unit): Boolean {
        if (link != Link.CONNECTED || !isAlive) return false
        jobs.add(job)
        return true
    }

    private fun runJobs() {
        while (true) {
            val job = jobs.poll() ?: return
            try { job(port) } catch (e: Exception) { /* le module gère ses erreurs : la lecture ne plante jamais */ }
        }
    }

    fun shutdown() {
        stopFlag = true
        try { socket?.close() } catch (e: IOException) { }
    }

    private fun fail(title: String, advice: String) {
        link = Link.ERROR
        status = title
        detail = advice
    }

    override fun run() {
        try {
            if (demo) setupDemo() else connectFull()
            link = Link.CONNECTED
            status = if (demo) "Connecté (mode démo)" else "Connecté à la voiture"
            detail = ""
            while (!stopFlag) {
                try {
                    pollLoop()
                } catch (e: IOException) {
                    if (stopFlag) break
                    if (demo || !reconnect()) {
                        fail("Connexion perdue",
                            "Enregistrement arrêté et sauvegardé. Mets le contact, démarre le moteur ou réessaie.")
                        break
                    }
                }
            }
        } catch (e: Exception) {
            if (!stopFlag) fail("Erreur de connexion", e.message ?: e.javaClass.simpleName)
        } finally {
            closeRecording()
            try { socket?.close() } catch (e: IOException) { }
            if (stopFlag) {
                link = Link.IDLE
                status = "Déconnecté"
                detail = ""
            }
        }
    }

    // ---------- connexion ----------
    private fun setupDemo() {
        protocolName = "démo"
        defs = Pids.all.filter { it.name in DEMO_NAMES }
        finishSetup()
    }

    private fun connectFull() {
        link = Link.CONNECTING
        openSocket()
        initElm()
        status = "Détection des paramètres supportés..."
        val supported = detectPids()
        defs = supported.filter { (it and 0x1F) != 0 }.sorted().map { Pids.known[it] ?: Pids.raw(it) }
        if (defs.isEmpty()) throw IOException("Aucun paramètre lisible. Mets le contact, démarre le moteur ou réessaie.")
        finishSetup()
        probeBatching()
    }

    private fun finishSetup() {
        byPid = defs.associateBy { it.pid }
        // base complète : toutes les valeurs connues ; celles que la voiture ne mesure pas restent vides
        val extra = defs.filter { it.pid >= 0 && it.pid !in Pids.known }.map { it.name }
        columns = listOf("temps_s") + Pids.all.map { it.name } + extra + "ELM_VOLTAGE" + Pids.calc.map { it.name }
    }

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
                val m = dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                s = m.invoke(dev, 1) as BluetoothSocket
                s.connect()
            } catch (second: Exception) {
                throw IOException("Impossible de joindre l'adaptateur. Vérifie qu'il est branché sur la prise OBD, puis réessaie.")
            }
        }
        socket = s
    }

    // ---------- ELM327 ----------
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
                sleep(5)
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
        send("ATZ", 5000)
        sleep(200)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0")) send(c, 3000)
        // protocole automatique d'abord, puis chaque protocole OBD-II (CAN, K-line, J1850) si l'automatique échoue
        val order = (listOf(lastProto) + listOf("0", "6", "7", "8", "9", "5", "4", "3", "2", "1")).distinct()
        var ok = false
        for (p in order) {
            status = if (p == "0") "Recherche du protocole (automatique)..." else "Essai du protocole $p..."
            send("ATSP$p", 3000)
            val r = send("0100", if (p == "0") 25000 else 12000)
            if (r != null && cleanLines(r).any { it.startsWith("4100") }) {
                ok = true
                lastProto = p
                break
            }
        }
        if (!ok) throw IOException("Le calculateur ne répond pas. Mets le contact, démarre le moteur ou réessaie.")
        if (lastProto == "0") {
            // mémorise le protocole trouvé pour reconnecter plus vite
            val n = send("ATDPN", 2000)?.let { cleanLines(it).firstOrNull() }?.removePrefix("A")
            if (n != null && n.length == 1 && n[0] in '1'..'9') lastProto = n
        }
        val p = send("ATDP", 3000)
        protocolName = p?.split('\r', '\n')?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
            ?.removePrefix("AUTO, ") ?: "-"
        send("ATAT2", 2000) // temporisation adaptative : réponses plus rapides
    }

    private fun detectPids(): Set<Int> {
        val supported = HashSet<Int>()
        var base = 0x00
        while (base <= 0xE0) {
            val resp = send(String.format("01%02X", base), 8000) ?: break
            val d = parse(resp, setOf(base))[base] ?: break
            if (d.size < 4) break
            val mask = (d[0].toLong() shl 24) or (d[1].toLong() shl 16) or (d[2].toLong() shl 8) or d[3].toLong()
            for (i in 1..32) if (((mask shr (32 - i)) and 1L) == 1L) supported.add(base + i)
            if (!supported.contains(base + 0x20)) break
            base += 0x20
        }
        return supported
    }

    /** Teste si le calculateur répond à plusieurs paramètres dans une seule requête (beaucoup plus rapide). */
    private fun probeBatching() {
        batchSize = 1
        if (!batching) return
        val two = defs.filter { it.len > 0 && !it.slow }.take(2)
        if (two.size < 2) return
        val resp = send(request(two), 6000) ?: return
        if (parse(resp, two.map { it.pid }.toSet()).size == 2) batchSize = 6
    }

    private fun request(chunk: List<PidDef>) =
        "01" + chunk.joinToString("") { String.format("%02X", it.pid) }

    /** Décode les lignes "41 <pid> <données> [<pid> <données>...]" ; seuls les paramètres demandés sont gardés. */
    private fun parse(resp: String, want: Set<Int>): Map<Int, IntArray> {
        val out = HashMap<Int, IntArray>()
        for (line in cleanLines(resp)) {
            if (!line.startsWith("41")) continue
            var p = 2
            while (p + 2 <= line.length) {
                val pid = line.substring(p, p + 2).toIntOrNull(16) ?: break
                if (pid !in want) break
                val def = byPid[pid]
                val len = if (def != null && def.len > 0) def.len else (line.length - p - 2) / 2
                if (len <= 0 || p + 2 + len * 2 > line.length) break
                out[pid] = IntArray(len) { line.substring(p + 2 + it * 2, p + 4 + it * 2).toInt(16) }
                p += 2 + len * 2
            }
        }
        return out
    }

    // ---------- lecture en boucle ----------
    private fun fmt(v: Double): String {
        var s = String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')
        if (s == "-0" || s.isEmpty()) s = "0"
        return s
    }

    private fun record(name: String, shown: String, num: Double?) {
        values[name] = shown
        csv[name] = if (num != null) shown.replace('.', ',') else shown
        if (num != null) series.getOrPut(name) { Series() }.add(System.currentTimeMillis(), num)
        if (!name.startsWith("CALC_")) reads++
        when (name) {
            "SHORT_FUEL_TRIM_1", "LONG_FUEL_TRIM_1", "MAF", "FUEL_RATE", "SPEED" -> derive()
        }
        if (name == "SPEED" && num != null) {
            val now = System.currentTimeMillis()
            val p = prevSpeed
            if (p != null) {
                val dt = (now - prevSpeedT) / 1000.0
                if (dt in 0.2..3.0) setCalc("CALC_ACCEL", (num - p) / 3.6 / dt)
            }
            prevSpeed = num
            prevSpeedT = now
        }
    }

    private fun num(name: String): Double? = values[name]?.toDoubleOrNull()

    private fun setCalc(name: String, v: Double?) {
        if (v == null) { values[name] = ""; csv[name] = "" } else record(name, fmt(v), v)
    }

    /** Valeurs calculées : correction totale, débit et consommation estimés (essence, mélange stœchiométrique). */
    private fun derive() {
        val st = num("SHORT_FUEL_TRIM_1")
        val lt = num("LONG_FUEL_TRIM_1")
        if (st != null && lt != null) setCalc("CALC_TRIM_TOTAL_B1", st + lt)
        val maf = num("MAF")
        val flow = if (maf != null) maf * 0.3287 else num("FUEL_RATE")
        if (flow != null) setCalc("CALC_FUEL_RATE", flow)
        val speed = num("SPEED")
        if (flow != null && speed != null) setCalc("CALC_CONSUMPTION", if (speed >= 3) flow / speed * 100 else null)
    }

    private fun store(d: PidDef, data: IntArray) {
        misses = 0
        val num = d.num?.invoke(data)
        record(d.name, if (num != null) fmt(num) else d.txt?.invoke(data) ?: "", num)
    }

    private fun miss() {
        misses++
        if (misses >= 25) throw IOException("Plus de réponse de la voiture")
    }

    private fun readSingle(d: PidDef) {
        if (demo) { readDemo(d); return }
        var resp = send(String.format("01%02X", d.pid) + (if (earlyReturn) "1" else ""), 6000)
        if (earlyReturn && resp != null && resp.contains('?')) {      // adaptateur incompatible : retour au mode normal
            earlyReturn = false
            resp = send(String.format("01%02X", d.pid), 6000)
        }
        val data = resp?.let { parse(it, setOf(d.pid))[d.pid] }
        if (data != null && data.size >= max(d.len, 1)) store(d, data) else miss()
    }

    private fun readBatch(chunk: List<PidDef>) {
        if (chunk.size == 1) { readSingle(chunk[0]); return }
        if (demo) { chunk.forEach { readDemo(it) }; return }
        val resp = send(request(chunk), 8000)
        val got = if (resp == null) emptyMap() else parse(resp, chunk.map { it.pid }.toSet())
        var missing = 0
        for (d in chunk) {
            val data = got[d.pid]
            if (data != null && data.size >= d.len) store(d, data) else { missing++; readSingle(d) }
        }
        if (missing > 0) {
            batchFail++
            if (batchFail >= 3) { batchSize = max(1, batchSize / 2); batchFail = 0 } // le calculateur n'aime pas les gros lots
        } else {
            batchFail = 0
        }
    }

    private fun readVoltage() {
        if (demo) {
            val v = 13.8 + 0.2 * sin((System.currentTimeMillis() - startMs) / 2000.0)
            record("ELM_VOLTAGE", fmt(v), v)
            return
        }
        val r = send("ATRV", 3000) ?: return
        val m = Regex("([0-9]+(?:\\.[0-9]+)?)V").find(r.replace(" ", ""))?.groupValues?.get(1) ?: return
        record("ELM_VOLTAGE", m, m.toDoubleOrNull())
    }

    /** Toutes les combien de tours une valeur est relue (1 = à chaque tour). */
    private fun period(d: PidDef): Int = when {
        speedMode == 0 -> if (d.slow) 10 else 1
        d.name in focus -> if (d.slow) 3 else 1
        speedMode == 1 -> if (d.name in CORE) 1 else if (d.slow) 10 else 3
        else -> if (d.name == "RPM" || d.name == "SPEED") 1 else 10
    }

    private fun pollLoop() {
        if (liveStartMs == 0L) liveStartMs = System.currentTimeMillis()
        while (!stopFlag) {
            val todo = defs.filter { (cycle + it.pid) % period(it) == 0 }
            if (todo.isEmpty()) { runJobs(); sleep(50) }
            for (chunk in todo.filter { it.len > 0 }.chunked(max(1, batchSize))) {
                if (stopFlag) return
                handleRecRequest()
                readBatch(chunk)
                writeRow()
            }
            for (d in todo.filter { it.len == 0 }) {
                if (stopFlag) return
                handleRecRequest()
                readSingle(d)
                writeRow()
            }
            if (cycle % SLOW_EVERY == 0) {
                readVoltage()
                writeRow()
            }
            cycle++
            rate = reads * 1000.0 / max(1L, System.currentTimeMillis() - liveStartMs)
        }
    }

    private fun reconnect(): Boolean {
        link = Link.RECONNECTING
        for (i in 1..RECONNECT_TRIES) {
            status = "Connexion perdue : tentative $i/$RECONNECT_TRIES..."
            detail = "L'enregistrement en cours est conservé pendant les tentatives."
            try { socket?.close() } catch (e: IOException) { }
            var w = 0
            while (w < 25 && !stopFlag) { sleep(100); w++ }
            if (stopFlag) return false
            try {
                openSocket()
                initElm()
                misses = 0
                link = Link.CONNECTED
                status = "Reconnecté"
                detail = ""
                return true
            } catch (e: IOException) { }
        }
        return false
    }

    // ---------- démo ----------
    private fun readDemo(d: PidDef) {
        sleep(25)
        val t = (System.currentTimeMillis() - startMs) / 1000.0
        val s = (sin(t / 3) + 1) / 2
        val v: Double = when (d.name) {
            "FUEL_STATUS" -> {
                record(d.name, if (t < 6) "Boucle ouverte : moteur froid" else "Boucle fermee (sonde O2)", null)
                return
            }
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
            else -> 0.0
        }
        record(d.name, fmt(v), v)
    }

    // ---------- enregistrement CSV ----------
    private fun writeRow() {
        if (!recorder.isOpen) return
        try {
            val now = System.currentTimeMillis()
            val heure = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(now))
            val temps = fmt((now - recStartMs) / 1000.0).replace('.', ',')
            recorder.writeRow(listOf(heure, temps) + columns.drop(1).map { csv[it] ?: "" })
            recLines = recorder.lines
        } catch (e: IOException) {
            message = "Erreur d'écriture : ${e.message}"
            closeRecording()
        }
    }

    /** Détection en lecture seule : on demande uniquement la liste des identifiants supportés ("<mode>00"). Aucune commande n'est envoyée aux composants. */
    private fun probeMode(mode: String, title: String): CapResult {
        if (demo) {
            sleep(300)
            return when (mode) {
                "05" -> CapResult(title, true, "Supporté (simulé). Identifiants : 01 02 03 04 05")
                "09" -> CapResult(title, true, "Supporté (simulé). Identifiants : 02 04 06")
                else -> CapResult(title, false, "Non supporté (simulé).")
            }
        }
        val resp = send(mode + "00", 6000) ?: return CapResult(title, false, "Pas de réponse du calculateur.")
        val lines = cleanLines(resp)
        val pos = String.format("%02X", mode.toInt(16) + 0x40) + "00"
        val hit = lines.firstOrNull { it.startsWith(pos) }
        if (hit != null) {
            val hex = hit.substring(pos.length)
            val ids = ArrayList<String>()
            if (hex.length >= 8) {
                val mask = hex.substring(0, 8).toLong(16)
                for (i in 1..32) if (((mask shr (32 - i)) and 1L) == 1L) ids.add(String.format("%02X", i))
            }
            return CapResult(title, true,
                if (ids.isEmpty()) "Supporté, mais aucun test disponible." else "Supporté. Identifiants : " + ids.joinToString(" "))
        }
        if (lines.any { it.startsWith("7F$mode") }) return CapResult(title, false, "Non supporté (le calculateur refuse la requête).")
        return CapResult(title, false, "Non supporté (pas de données).")
    }

    private fun handleCapsRequest() {
        if (!capsRequest) return
        capsRequest = false
        try {
            val out = ArrayList<CapResult>()
            val tank = defs.filter { it.name.startsWith("EVAP_VAPOR_PRESSURE") }
            out.add(
                if (tank.isNotEmpty()) CapResult("Capteur de pression de réservoir", true, "Supporté : " + tank.joinToString { it.label })
                else CapResult("Capteur de pression de réservoir", false, "Non mesuré par cette voiture : la colonne reste vide dans le CSV.")
            )
            out.add(probeMode("05", "Mode 05 · résultats des tests des sondes O2"))
            out.add(probeMode("06", "Mode 06 · résultats des autotests du calculateur"))
            out.add(probeMode("08", "Mode 08 · commande de composants (tests d'actionneurs)"))
            out.add(probeMode("09", "Mode 09 · informations du véhicule"))
            caps = out
        } finally {
            capsBusy = false
        }
    }

    private fun handleRecRequest() {
        handleCapsRequest()
        runJobs()
        when (recRequest) {
            1 -> {
                recRequest = 0
                try {
                    recorder.open(columns)
                    recStartMs = System.currentTimeMillis()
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
            message = "Enregistrement terminé : ${CsvRecorder.folderLabel()}/$name ($n lignes)"
        }
        recording = false
    }
}
