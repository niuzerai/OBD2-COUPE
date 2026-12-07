package com.coupeobd

/** Données simulées pour le mode démo (aucune voiture nécessaire). */
object DtcDemo {
    @Volatile private var cleared = false

    fun read(): DtcSnapshot {
        Thread.sleep(700)
        val stored = if (cleared) emptyList() else listOf("P0420", "P0171")
        val pending = if (cleared) emptyList() else listOf("P0300")
        val modes = listOf(
            ModeResult(DtcKind.STORED, ModeState.OK, stored),
            ModeResult(DtcKind.PENDING, ModeState.OK, pending),
            ModeResult(DtcKind.PERMANENT, ModeState.UNSUPPORTED, emptyList(), "Non supporté (simulé)")
        )
        val entries = modes.flatMap { m -> m.codes.map { DtcDatabase.entry(it, m.kind) } }
        val freeze = if (cleared) null else FreezeFrame("P0171", listOf(
            FreezeItem("Charge moteur", "34.0", "%"), FreezeItem("Eau moteur", "88.0", "°C"),
            FreezeItem("Correction carb. court B1", "12.5", "%"), FreezeItem("Correction carb. long B1", "18.0", "%"),
            FreezeItem("Régime moteur", "2150.0", "tr/min"), FreezeItem("Vitesse", "62.0", "km/h")
        ))
        return DtcSnapshot(!cleared, if (cleared) 0 else 2, modes, entries, freeze, System.currentTimeMillis())
    }

    fun clear(): ClearOutcome {
        Thread.sleep(700)
        cleared = true
        return ClearOutcome(ClearState.SUCCESS, "Commande d'effacement acceptée (simulée).")
    }
}
