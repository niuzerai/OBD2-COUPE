package com.coupeobd

/**
 * Accès contrôlé à l'adaptateur ELM327 pour les modules qui ont besoin de parler à la voiture
 * (ex. défauts moteur). Il est fourni par ObdSession et n'est utilisable que depuis son thread :
 * une seule commande à la fois, jamais en même temps que la lecture en direct.
 */
interface ElmPort {
    /** Mode démo : pas de vraie voiture, les modules renvoient des données simulées. */
    val demo: Boolean

    /** Protocole CAN (la réponse contient alors un octet "nombre de codes"). */
    val isCan: Boolean

    /** Envoie une commande ; renvoie la réponse brute, ou null si le délai est dépassé. Lève IOException si la liaison est coupée. */
    fun send(cmd: String, timeoutMs: Long): String?
}
