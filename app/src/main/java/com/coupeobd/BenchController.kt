package com.coupeobd

import java.io.File
import java.io.IOException

/** État partagé de l'écran "Test de débit" (survit à la rotation de l'écran). */
object BenchState {
    @Volatile var busy = false
    @Volatile var text = ""
    @Volatile var percent = 0
    @Volatile var report: BenchReport? = null
    @Volatile var error: String? = null
    @Volatile var cancelRequested = false
    @Volatile private var since = 0L

    fun begin() {
        busy = true; text = "Préparation…"; percent = 0; error = null; cancelRequested = false
        since = System.currentTimeMillis()
    }

    fun watchdog() {
        if (busy && System.currentTimeMillis() - since > 150_000) {
            busy = false
            error = "Délai dépassé : la liaison ne répond plus. Vérifie le contact et la connexion, puis réessaie."
        }
    }
}

/** Lance le test sur le thread de la session : la lecture en direct est mise en pause pendant la mesure. */
object BenchController {

    /** Valeurs les plus utiles d'abord, puis le reste (lecture rapide uniquement). */
    private fun pickPids(s: ObdSession): List<Int> {
        val fast = s.defs.filter { it.len > 0 && !it.slow }.map { it.pid }
        val first = listOf(0x0C, 0x0D, 0x11, 0x04, 0x10, 0x0B, 0x06, 0x07, 0x0E).filter { it in fast }
        return first + fast.filter { it !in first }
    }

    fun start(s: ObdSession?, tmp: File?): Boolean {
        if (BenchState.busy) return false
        if (s == null || s.link != Link.CONNECTED) {
            BenchState.error = "Pas de connexion à la voiture. Connecte l'adaptateur (ou lance le mode démo) puis réessaie."
            return false
        }
        BenchState.begin()
        val proto = s.protocolName
        val pids = pickPids(s)
        val queued = s.submit { port ->
            try {
                BenchState.report = BenchEngine.run(port, proto, pids, tmp,
                    { t, p -> BenchState.text = t; BenchState.percent = p }, { BenchState.cancelRequested })
            } catch (e: BenchCancelled) {
                BenchState.error = "Test annulé."
            } catch (e: IOException) {
                BenchState.error = e.message ?: "Liaison interrompue. Vérifie la connexion, puis réessaie."
            } catch (e: Exception) {
                BenchState.error = "Erreur inattendue : ${e.message ?: e.javaClass.simpleName}"
            } finally {
                BenchState.busy = false
            }
        }
        if (!queued) { BenchState.busy = false; BenchState.error = "Pas de connexion à la voiture." }
        return queued
    }

    fun cancel() { BenchState.cancelRequested = true }
}
