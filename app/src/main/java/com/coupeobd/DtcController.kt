package com.coupeobd

import java.io.IOException

/** État partagé de l'écran "Défauts moteur" : survit à la rotation de l'écran. */
object DtcState {
    @Volatile var busy = false
    @Volatile var busyText = ""
    @Volatile var snapshot: DtcSnapshot? = null
    @Volatile var error: String? = null
    @Volatile var outcome: ClearOutcome? = null
    @Volatile var exported = false          // liste exportée depuis la dernière lecture
    @Volatile private var busySince = 0L

    fun begin(text: String) {
        busy = true
        busyText = text
        error = null
        busySince = System.currentTimeMillis()
    }

    fun end() { busy = false }

    /** Évite un indicateur de chargement bloqué si la liaison ne répond plus (reconnexion, coupure...). */
    fun watchdog() {
        if (busy && System.currentTimeMillis() - busySince > 90_000) {
            busy = false
            error = "Délai dépassé : le calculateur ne répond pas. Vérifie le contact et la connexion, puis réessaie."
        }
    }
}

/** Lance les opérations sur le thread de la session (une seule à la fois) et range le résultat dans DtcState. */
object DtcController {

    private fun friendly(e: Exception): String = when (e) {
        is IOException -> e.message?.takeIf { it.contains("calculateur") }
            ?: "Liaison interrompue ou délai dépassé. Vérifie le contact et la connexion, puis réessaie."
        else -> "Erreur inattendue : ${e.message ?: e.javaClass.simpleName}"
    }

    private fun precheck(s: ObdSession?): Boolean {
        if (DtcState.busy) return false
        if (s == null || s.link != Link.CONNECTED) {
            DtcState.error = "Pas de connexion à la voiture. Connecte l'adaptateur (ou lance le mode démo) puis réessaie."
            return false
        }
        return true
    }

    fun read(s: ObdSession?): Boolean {
        if (!precheck(s)) return false
        DtcState.begin("Lecture des défauts en cours…")
        DtcState.outcome = null
        val queued = s!!.submit { port ->
            try {
                DtcState.snapshot = DtcEngine.readAll(port)
                DtcState.exported = false
            } catch (e: Exception) {
                DtcState.error = friendly(e)
            } finally {
                DtcState.end()
            }
        }
        if (!queued) { DtcState.end(); DtcState.error = "Pas de connexion à la voiture." }
        return queued
    }

    /** Effacement (mode 04) puis relecture automatique. `backupNote` = emplacement de la sauvegarde faite avant. */
    fun clear(s: ObdSession?, backupNote: String?): Boolean {
        if (!precheck(s)) return false
        DtcState.begin("Effacement en cours…")
        val queued = s!!.submit { port ->
            try {
                val res = DtcEngine.clear(port)
                if (res.state == ClearState.SUCCESS) {
                    DtcState.busyText = "Relecture des défauts…"
                    if (!port.demo) Thread.sleep(1500)
                    val snap = DtcEngine.readAll(port)
                    DtcState.snapshot = snap
                    DtcState.exported = false
                    val back = snap.entries.count { it.kind != DtcKind.PERMANENT }
                    val perm = snap.entries.count { it.kind == DtcKind.PERMANENT }
                    val save = if (backupNote != null) " Sauvegarde : $backupNote." else ""
                    DtcState.outcome = if (back > 0) {
                        ClearOutcome(ClearState.CODES_RETURNED,
                            "Effacement accepté, mais $back défaut(s) sont déjà revenus : la panne est toujours présente.$save")
                    } else {
                        ClearOutcome(ClearState.SUCCESS,
                            "Défauts effacés. Les moniteurs de préparation sont remis à zéro : quelques cycles de conduite sont nécessaires avant un contrôle technique." +
                                (if (perm > 0) " $perm code(s) permanent(s) restent : ils disparaissent seuls après réparation." else "") + save)
                    }
                } else {
                    DtcState.outcome = res
                }
            } catch (e: Exception) {
                DtcState.error = friendly(e)
            } finally {
                DtcState.end()
            }
        }
        if (!queued) { DtcState.end(); DtcState.error = "Pas de connexion à la voiture." }
        return queued
    }
}
