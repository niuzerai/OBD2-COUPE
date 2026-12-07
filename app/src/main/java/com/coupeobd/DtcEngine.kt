package com.coupeobd

import java.io.IOException
import java.util.Locale

/**
 * Communication : lecture (modes 01/02/03/07/0A) et effacement (mode 04) via ElmPort.
 * Aucune dépendance Android : testable seul. Doit être appelé depuis le thread d'ObdSession.
 */
object DtcEngine {

    /** Paramètres lus dans le freeze frame (décodés avec la table Pids existante). */
    private val FREEZE_PIDS = listOf(0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11)

    private fun readMil(port: ElmPort): Pair<Boolean, Int>? =
        DtcDecoder.milInfo(port.send("0101", 6000))

    private fun readMode(port: ElmPort, kind: DtcKind): ModeResult {
        val raw = port.send(kind.mode, 8000)
            ?: return ModeResult(kind, ModeState.NO_RESPONSE, emptyList(), "Pas de réponse du calculateur")
        val msgs = DtcDecoder.messages(raw)
        val good = msgs.filter { it.startsWith(kind.sid) }
        if (good.isNotEmpty()) {
            return ModeResult(kind, ModeState.OK, good.flatMap { DtcDecoder.decodeCodes(it, kind.sid, port.isCan) }.distinct())
        }
        val nrc = DtcDecoder.negative(msgs, kind.mode)
        if (nrc != null) {
            return if (nrc == 0x11 || nrc == 0x12) ModeResult(kind, ModeState.UNSUPPORTED, emptyList(), "Non supporté par ce véhicule")
            else ModeResult(kind, ModeState.ERROR, emptyList(), "Refus du calculateur (code ${String.format("%02X", nrc)})")
        }
        val f = DtcDecoder.flat(raw)
        return when {
            f.contains("NODATA") ->
                if (kind == DtcKind.STORED) ModeResult(kind, ModeState.NO_RESPONSE, emptyList(), "Pas de réponse (aucun code ou mode non supporté)")
                else ModeResult(kind, ModeState.UNSUPPORTED, emptyList(), "Non supporté ou aucun code")
            f.contains("ERROR") || f.contains("UNABLETOCONNECT") || f.contains("BUSBUSY") ->
                ModeResult(kind, ModeState.ERROR, emptyList(), "Erreur de communication sur le bus")
            else -> ModeResult(kind, ModeState.ERROR, emptyList(), "Réponse illisible")
        }
    }

    /** Mode 02 : données figées. Renvoie null si le véhicule ne les fournit pas. */
    private fun readFreeze(port: ElmPort): FreezeFrame? {
        val sup = DtcDecoder.messages(port.send("020000", 6000)).firstOrNull { it.startsWith("420000") && it.length >= 14 } ?: return null
        val mask = sup.substring(6, 14).toLong(16)
        var trigger: String? = null
        DtcDecoder.messages(port.send("020200", 6000)).firstOrNull { it.startsWith("420200") && it.length >= 10 }?.let {
            val b = DtcDecoder.bytes(it.substring(6, 10))
            if (b[0] != 0 || b[1] != 0) trigger = DtcDecoder.codeOf(b[0], b[1])
        }
        val items = ArrayList<FreezeItem>()
        val t0 = System.currentTimeMillis()
        for (pid in FREEZE_PIDS) {
            if (System.currentTimeMillis() - t0 > 15000) break
            if (((mask shr (32 - pid)) and 1L) != 1L) continue
            val def = Pids.known[pid] ?: continue
            val prefix = String.format("42%02X00", pid)
            val msg = DtcDecoder.messages(port.send(String.format("02%02X00", pid), 6000))
                .firstOrNull { it.startsWith(prefix) && it.length >= prefix.length + def.len * 2 } ?: continue
            val data = DtcDecoder.bytes(msg.substring(prefix.length, prefix.length + def.len * 2))
            val v = def.num?.invoke(data) ?: continue
            items.add(FreezeItem(def.label, String.format(Locale.US, "%.1f", v), def.unit))
        }
        return if (items.isEmpty() && trigger == null) null else FreezeFrame(trigger, items)
    }

    /** Lecture complète : voyant, codes mémorisés / en attente / permanents, freeze frame. */
    fun readAll(port: ElmPort): DtcSnapshot {
        if (port.demo) return DtcDemo.read()
        val mil = readMil(port)
        val modes = DtcKind.values().map { readMode(port, it) }
        if (modes[0].state == ModeState.NO_RESPONSE && mil == null) {
            throw IOException("Le calculateur ne répond pas. Mets le contact ou démarre le moteur, puis réessaie.")
        }
        val entries = modes.flatMap { m -> m.codes.map { DtcDatabase.entry(it, m.kind) } }
        val freeze = if (entries.isNotEmpty() || mil?.first == true) {
            try { readFreeze(port) } catch (e: IOException) { throw e } catch (e: Exception) { null }
        } else null
        return DtcSnapshot(mil?.first, mil?.second, modes, entries, freeze, System.currentTimeMillis())
    }

    /** Mode 04 : efface les codes. Le résultat est interprété ; la relecture est faite par l'appelant. */
    fun clear(port: ElmPort): ClearOutcome {
        if (port.demo) return DtcDemo.clear()
        val raw = port.send("04", 10000)
            ?: return ClearOutcome(ClearState.NO_RESPONSE, "Pas de réponse du calculateur. Vérifie le contact et la connexion, puis réessaie.")
        val msgs = DtcDecoder.messages(raw)
        if (msgs.any { it.startsWith("44") }) return ClearOutcome(ClearState.SUCCESS, "Commande d'effacement acceptée.")
        val nrc = DtcDecoder.negative(msgs, "04")
        if (nrc != null) {
            return when (nrc) {
                0x22 -> ClearOutcome(ClearState.CONDITIONS, "Conditions non remplies : coupe le moteur (contact mis) puis réessaie.")
                0x11, 0x12 -> ClearOutcome(ClearState.UNSUPPORTED, "L'effacement n'est pas supporté par ce véhicule.")
                else -> ClearOutcome(ClearState.FAILED, "Le calculateur a refusé l'effacement (code ${String.format("%02X", nrc)}).")
            }
        }
        return if (DtcDecoder.flat(raw).contains("NODATA"))
            ClearOutcome(ClearState.NO_RESPONSE, "Pas de réponse du calculateur. Vérifie le contact et la connexion, puis réessaie.")
        else ClearOutcome(ClearState.FAILED, "Réponse inattendue du calculateur.")
    }
}
