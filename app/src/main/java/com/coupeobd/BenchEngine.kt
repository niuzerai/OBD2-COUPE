package com.coupeobd

import java.io.File
import java.util.Locale

enum class Level { OK, WARN, BAD, INFO }

/** Statistiques d'aller-retour en millisecondes. */
class Stats(val n: Int, val fails: Int, val min: Double, val avg: Double, val p95: Double, val max: Double) {
    val perSec: Double get() = if (avg > 0) 1000.0 / avg else 0.0
    val valid: Boolean get() = avg > 0
}

class BenchStep(val title: String, val value: String, val detail: String, val level: Level)

class BenchReport(
    val steps: List<BenchStep>,
    val verdict: String,
    val verdictLevel: Level,
    val tips: List<String>,
    val bestRate: Double,        // valeurs / seconde atteignables
    val earlyOk: Boolean,        // la réponse anticipée fonctionne
    val earlyGainPct: Double,    // gain mesuré (%)
    val protocol: String,
    val at: Long
) {
    fun asText(): String {
        val sb = StringBuilder("VroumVroumScan - Test de débit\nProtocole : $protocol\n\n$verdict\nCadence maximale mesurée : ${fmt(bestRate)} valeurs/s\n\n")
        for (s in steps) sb.append("• ").append(s.title).append(" : ").append(s.value).append('\n').append("  ").append(s.detail).append('\n')
        if (tips.isNotEmpty()) { sb.append("\nConseils :\n"); for (t in tips) sb.append("- ").append(t).append('\n') }
        return sb.toString()
    }
}

class BenchCancelled : RuntimeException()

private fun fmt(v: Double) = String.format(Locale.FRANCE, "%.1f", v)

/**
 * Test de débit : sépare ce qui limite la cadence de lecture.
 *  1. liaison Bluetooth + adaptateur (commande locale, la voiture n'est pas sollicitée) ;
 *  2. voiture / bus (même commande envoyée au calculateur) ;
 *  3. réponse anticipée, cycle réel, requêtes groupées ;
 *  4. traitement du téléphone (décodage + écriture du CSV).
 * Aucun réglage de l'adaptateur n'est modifié. Sans Android : testable seul.
 */
object BenchEngine {

    private fun measure(port: ElmPort, cmd: String, n: Int, cancelled: () -> Boolean, accept: (String) -> Boolean): Stats {
        val ok = ArrayList<Double>()
        var fails = 0
        for (i in 0 until n) {
            if (cancelled()) throw BenchCancelled()
            val t0 = System.nanoTime()
            val raw = port.send(cmd, 3000)
            val ms = (System.nanoTime() - t0) / 1e6
            if (raw != null && accept(raw)) { if (i > 0 || n == 1) ok.add(ms) } else fails++
        }
        if (ok.isEmpty()) return Stats(n, fails, 0.0, 0.0, 0.0, 0.0)
        ok.sort()
        return Stats(n, fails, ok.first(), ok.average(), ok[Math.min(ok.size - 1, (ok.size * 0.95).toInt())], ok.last())
    }

    private fun answers(pid: Int) = { raw: String -> DtcDecoder.messages(raw).any { it.startsWith(String.format("41%02X", pid)) } }

    class BatchRes(val size: Int, val answered: Double, val stats: Stats)

    /** Coût du traitement côté téléphone : décodage d'une réponse et écriture (avec flush) d'une ligne CSV. */
    private fun phone(tmp: File?): Pair<Double, Double?> {
        val sample = "41 0C 1A F8\r\r"
        val def = Pids.known[0x0C]!!
        val t0 = System.nanoTime()
        var acc = 0.0
        repeat(500) {
            val m = DtcDecoder.messages(sample).first()
            acc += def.num!!.invoke(DtcDecoder.bytes(m.substring(4)))
            String.format(Locale.US, "%.3f", acc)
        }
        val cpu = (System.nanoTime() - t0) / 1e6 / 500
        var disk: Double? = null
        if (tmp != null) {
            try {
                val f = File(tmp, "bench.tmp")
                f.bufferedWriter().use { w ->
                    val t1 = System.nanoTime()
                    repeat(100) { w.write("12:00:00.000;1234;5;6;7;8;9;10;11;12;13;14;15;16\r\n"); w.flush() }
                    disk = (System.nanoTime() - t1) / 1e6 / 100
                }
                f.delete()
            } catch (e: Exception) { /* stockage inaccessible : on ignore cette mesure */ }
        }
        return Pair(cpu, disk)
    }

    fun run(
        port: ElmPort, protocol: String, pids: List<Int>, tmp: File?,
        progress: (String, Int) -> Unit, cancelled: () -> Boolean, quick: Boolean = false
    ): BenchReport {
        if (port.demo) return demo(progress, cancelled)
        val k = if (quick) 4 else 1
        progress("Liaison Bluetooth et adaptateur…", 5)
        val link = measure(port, "ATI", 40 / k, cancelled) { it.isNotBlank() }
        if (!link.valid) throw java.io.IOException("L'adaptateur ne répond pas. Vérifie la connexion Bluetooth, puis réessaie.")
        if (pids.isEmpty()) throw java.io.IOException("Aucune valeur lisible pour tester la voiture.")

        val p0 = if (0x0C in pids) 0x0C else pids.first()
        progress("Voiture : une valeur par requête…", 20)
        val ecu = measure(port, String.format("01%02X", p0), 30 / k, cancelled, answers(p0))
        if (!ecu.valid) throw java.io.IOException("Le calculateur ne répond pas. Mets le contact ou démarre le moteur, puis réessaie.")

        progress("Réponse anticipée de l'adaptateur…", 38)
        val early = measure(port, String.format("01%02X1", p0), 30 / k, cancelled, answers(p0))

        progress("Cycle réel de plusieurs valeurs…", 52)
        val seqPids = pids.take(8)
        val seqTimes = ArrayList<Double>()
        var seqOk = 0
        repeat(3 / (if (quick) 3 else 1)) {
            for (p in seqPids) {
                if (cancelled()) throw BenchCancelled()
                val t0 = System.nanoTime()
                val raw = port.send(String.format("01%02X", p), 3000)
                val ms = (System.nanoTime() - t0) / 1e6
                if (raw != null && answers(p)(raw)) { seqOk++; seqTimes.add(ms) }
            }
        }

        val batches = ArrayList<BatchRes>()
        var step = 0
        for (size in listOf(2, 3, 4, 6)) {
            if (size > pids.size) continue
            step++
            progress("Requêtes groupées ($size valeurs)…", 62 + step * 8)
            val sub = pids.take(size)
            val cmd = "01" + sub.joinToString("") { String.format("%02X", it) }
            var answered = 0.0
            var cnt = 0
            val st = measure(port, cmd, 8 / (if (quick) 2 else 1), cancelled) { raw ->
                val msgs = DtcDecoder.messages(raw)
                val got = sub.count { p -> msgs.any { it.startsWith(String.format("41%02X", p)) } }
                answered += got; cnt++
                got > 0
            }
            batches.add(BatchRes(size, if (cnt > 0) answered / cnt else 0.0, st))
        }

        progress("Traitement du téléphone…", 96)
        val (cpu, disk) = phone(tmp)
        return assemble(protocol, link, ecu, early, seqTimes, seqOk, seqPids.size, batches, cpu, disk)
    }

    // ------------------------------------------------------------------ interprétation
    private fun protocolNote(p: String): String = when {
        p.contains("9141") || p.contains("14230") ->
            "Protocole K-line ($p) : 10,4 kbit/s. Environ 8 à 15 requêtes par seconde au maximum, quel que soit l'adaptateur."
        p.contains("J1850") -> "Protocole J1850 ($p) : débit limité, quelques dizaines de requêtes par seconde au mieux."
        p.contains("CAN") -> "Protocole CAN ($p) : le bus est rapide, ce sont surtout l'adaptateur et le Bluetooth qui limitent."
        else -> "Protocole : $p"
    }

    fun assemble(
        protocol: String, link: Stats, ecu: Stats, early: Stats?, seqTimes: List<Double>, seqOk: Int, seqN: Int,
        batches: List<BatchRes>, phoneCpu: Double, phoneDisk: Double?
    ): BenchReport {
        val steps = ArrayList<BenchStep>()
        val tips = ArrayList<String>()
        val busMs = Math.max(0.0, ecu.avg - link.avg)
        val busShare = if (ecu.avg > 0) busMs / ecu.avg else 0.0
        var best = ecu.perSec

        steps.add(BenchStep("Liaison Bluetooth ↔ adaptateur", "${fmt(link.avg)} ms par échange",
            "min ${fmt(link.min)} · moy ${fmt(link.avg)} · p95 ${fmt(link.p95)} · max ${fmt(link.max)} ms · ${link.fails} échec(s). L'adaptateur répond seul, sans solliciter la voiture.",
            when { link.fails > link.n / 5 || link.avg > 100 -> Level.BAD; link.avg > 40 -> Level.WARN; else -> Level.OK }))

        steps.add(BenchStep("Voiture : une valeur par requête", "${fmt(ecu.avg)} ms → ${fmt(ecu.perSec)} valeurs/s",
            "dont environ ${fmt(busMs)} ms côté voiture et bus (${(busShare * 100).toInt()} %) · p95 ${fmt(ecu.p95)} ms · ${ecu.fails} échec(s).",
            when { ecu.perSec >= 15 -> Level.OK; ecu.perSec >= 6 -> Level.WARN; else -> Level.BAD }))

        var earlyOk = false
        var gain = 0.0
        if (early != null) {
            if (early.valid && early.fails == 0) {
                gain = (ecu.avg - early.avg) / ecu.avg * 100
                earlyOk = gain >= 10
                best = Math.max(best, early.perSec)
                steps.add(BenchStep("Réponse anticipée", "${fmt(early.avg)} ms (${if (gain >= 0) "-" else "+"}${fmt(Math.abs(gain))} %)",
                    if (earlyOk) "L'adaptateur n'attend plus le délai complet : plus rapide sur ce véhicule." else "Pas de gain significatif sur ce véhicule.",
                    if (earlyOk) Level.OK else Level.INFO))
            } else {
                steps.add(BenchStep("Réponse anticipée", "non supportée", "Cet adaptateur ou ce protocole ne l'accepte pas (${early.fails} échec(s)).", Level.INFO))
            }
        }

        if (seqTimes.isNotEmpty()) {
            val avg = seqTimes.average()
            best = Math.max(best, 1000.0 / avg)
            steps.add(BenchStep("Cycle réel de $seqN valeurs", "${fmt(avg * seqN)} ms par cycle → ${fmt(1000.0 / avg)} valeurs/s",
                "Chaque valeur est donc rafraîchie environ toutes les ${fmt(avg * seqN / 1000.0)} s si tu en lis $seqN.",
                if (1000.0 / avg >= 6) Level.OK else Level.WARN))
        }

        var bestBatch: BatchRes? = null
        var bestBatchRate = 0.0
        for (b in batches) {
            if (!b.stats.valid) {
                steps.add(BenchStep("Requêtes groupées (${b.size} valeurs)", "sans réponse", "Le calculateur n'accepte pas ce regroupement.", Level.INFO))
                continue
            }
            val rate = b.answered * 1000.0 / b.stats.avg
            val full = b.answered >= b.size - 0.01
            steps.add(BenchStep("Requêtes groupées (${b.size} valeurs)", "${fmt(b.answered)}/${b.size} valeurs, ${fmt(b.stats.avg)} ms → ${fmt(rate)} valeurs/s",
                if (full) "Le calculateur répond à toutes les valeurs d'un coup." else "Le calculateur ne répond qu'à une partie : regroupement peu utile.",
                if (full && rate > ecu.perSec * 1.3) Level.OK else Level.INFO))
            if (full && rate > bestBatchRate) { bestBatchRate = rate; bestBatch = b }
        }
        if (bestBatchRate > best) best = bestBatchRate

        steps.add(BenchStep("Téléphone", "${fmt(phoneCpu)} ms de traitement" + (if (phoneDisk != null) " · ${fmt(phoneDisk)} ms d'écriture" else ""),
            "Décodage d'une valeur et écriture d'une ligne CSV avec sauvegarde immédiate.",
            when { phoneCpu + (phoneDisk ?: 0.0) > 15 -> Level.BAD; phoneCpu + (phoneDisk ?: 0.0) > 5 -> Level.WARN; else -> Level.OK }))

        // ---- verdict : qui limite ?
        val phoneMs = phoneCpu + (phoneDisk ?: 0.0)
        val (verdict, level) = when {
            link.avg > 90 || link.fails > link.n / 5 ->
                Pair("Le facteur limitant est la liaison Bluetooth / l'adaptateur : chaque échange avec l'adaptateur seul prend ${fmt(link.avg)} ms.", Level.BAD)
            busShare >= 0.6 ->
                Pair("Le facteur limitant est le calculateur et son bus : ${fmt(busMs)} ms sur ${fmt(ecu.avg)} ms par requête sont passés côté voiture. L'adaptateur et le téléphone répondent vite.", Level.WARN)
            phoneMs > 15 ->
                Pair("Le téléphone ralentit la lecture : ${fmt(phoneMs)} ms de traitement par valeur.", Level.WARN)
            else ->
                Pair("Aucun goulot net : liaison, voiture et téléphone sont du même ordre de grandeur.", Level.OK)
        }

        tips.add(protocolNote(protocol))
        if (earlyOk) tips.add("Active « Réponse anticipée » dans Paramètres : gain mesuré de ${fmt(gain)} % par requête.")
        if (bestBatch != null && bestBatchRate > ecu.perSec * 1.3)
            tips.add("Garde « Lecture rapide (requêtes groupées) » activée : jusqu'à ${fmt(bestBatchRate)} valeurs/s avec ${bestBatch.size} valeurs par requête.")
        else if (batches.isNotEmpty())
            tips.add("Les requêtes groupées n'apportent rien sur ce véhicule : la cadence reste proche de ${fmt(ecu.perSec)} valeurs/s.")
        if (link.avg > 40) tips.add("La liaison est lente : rapproche le téléphone de l'adaptateur, ou essaie un adaptateur de meilleure qualité (OBDLink, vLinker) en Bluetooth, BLE ou Wi-Fi.")
        if (phoneMs > 5) tips.add("Le stockage du téléphone est lent pour les écritures répétées : l'enregistrement prend du temps à chaque valeur.")
        tips.add("Une ligne du CSV correspond à une valeur nouvelle, les autres colonnes sont répétées. Avec N valeurs lues à ${fmt(best)} valeurs/s, chaque valeur est rafraîchie environ ${fmt(best)}/N fois par seconde : lis moins de valeurs (vitesse de lecture « Rapide ») pour rafraîchir plus souvent celles qui comptent.")
        return BenchReport(steps, verdict, level, tips, best, earlyOk, gain, protocol, System.currentTimeMillis())
    }

    /** Résultat simulé (mode démo), passé par la même interprétation que les vrais résultats. */
    private fun demo(progress: (String, Int) -> Unit, cancelled: () -> Boolean): BenchReport {
        for ((i, t) in listOf("Liaison Bluetooth et adaptateur…", "Voiture : une valeur par requête…", "Réponse anticipée…",
            "Cycle réel…", "Requêtes groupées…", "Traitement du téléphone…").withIndex()) {
            if (cancelled()) throw BenchCancelled()
            progress(t, 10 + i * 16)
            Thread.sleep(450)
        }
        fun st(avg: Double) = Stats(30, 0, avg * 0.8, avg, avg * 1.3, avg * 1.6)
        return assemble("ISO 9141-2 (simulé)", st(46.0), st(188.0), st(97.0), List(24) { 185.0 }, 24, 8,
            listOf(BatchRes(2, 1.0, st(230.0)), BatchRes(4, 1.0, st(330.0)), BatchRes(6, 2.0, st(420.0))), 0.4, 1.8)
    }
}
