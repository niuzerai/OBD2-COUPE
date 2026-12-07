package com.coupeobd

/** Origine d'un code : mode 03 (mémorisés), 07 (en attente), 0A (permanents). `sid` = identifiant de la réponse positive. */
enum class DtcKind(val label: String, val mode: String, val sid: String) {
    STORED("Mémorisé", "03", "43"),
    PENDING("En attente", "07", "47"),
    PERMANENT("Permanent", "0A", "4A")
}

enum class Severity(val label: String, val icon: String) {
    HIGH("Important", "⛔"),
    MEDIUM("Moyen", "⚠️"),
    LOW("Mineur", "ℹ️")
}

enum class ModeState { OK, UNSUPPORTED, NO_RESPONSE, ERROR }

class ModeResult(val kind: DtcKind, val state: ModeState, val codes: List<String>, val note: String = "")

class FreezeItem(val label: String, val value: String, val unit: String)

/** Données figées (mode 02) enregistrées par le calculateur au moment du défaut. */
class FreezeFrame(val trigger: String?, val items: List<FreezeItem>)

class DtcEntry(
    val code: String,
    val kind: DtcKind,
    val description: String,
    val known: Boolean,        // false = description inconnue
    val severity: Severity,
    val system: String,
    val generic: Boolean       // true = code normalisé (SAE), false = spécifique constructeur
)

class DtcSnapshot(
    val mil: Boolean?,         // voyant moteur allumé (null = inconnu)
    val count: Int?,           // nombre de défauts annoncé par le calculateur
    val modes: List<ModeResult>,
    val entries: List<DtcEntry>,
    val freeze: FreezeFrame?,
    val readAtMs: Long
)

enum class ClearState { SUCCESS, CODES_RETURNED, CONDITIONS, UNSUPPORTED, NO_RESPONSE, FAILED }

class ClearOutcome(val state: ClearState, val message: String)
