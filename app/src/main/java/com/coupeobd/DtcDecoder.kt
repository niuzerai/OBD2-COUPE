package com.coupeobd

/** Décodage pur (sans Android) des réponses ELM327 pour les modes 01 (voyant), 02, 03, 04, 07 et 0A. */
object DtcDecoder {

    private fun isHex(s: String) = s.all { it.isDigit() || it in 'A'..'F' }

    /**
     * Transforme la réponse brute en messages hexadécimaux complets.
     * - ignore SEARCHING..., NO DATA, BUS INIT... (lignes non hexadécimales) ;
     * - recolle les réponses multi-trames CAN ("0:..." "1:...") et ignore la ligne de longueur ("00A") ;
     * - plusieurs calculateurs = plusieurs messages.
     */
    fun messages(raw: String?): List<String> {
        if (raw == null) return emptyList()
        val out = ArrayList<StringBuilder>()
        for (l0 in raw.split('\r', '\n')) {
            val l = l0.trim().replace(" ", "").uppercase()
            if (l.isEmpty()) continue
            if (l.length >= 2 && l[1] == ':' && isHex(l.substring(0, 1)) && isHex(l.substring(2))) {
                if (l[0] == '0' || out.isEmpty()) out.add(StringBuilder())
                out.last().append(l.substring(2))
                continue
            }
            if (!isHex(l)) continue
            if (l.length == 3) continue            // en-tête de longueur d'une réponse multi-trame
            out.add(StringBuilder(l))
        }
        return out.map { it.toString() }
    }

    fun bytes(hex: String): IntArray = IntArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16) }

    /** Deux octets -> code standard : P0133, C0035, B0001, U0100... */
    fun codeOf(b1: Int, b2: Int): String {
        val letter = "PCBU"[(b1 shr 6) and 3]
        val digit = (b1 shr 4) and 3
        return String.format("%c%d%X%02X", letter, digit, b1 and 0x0F, b2)
    }

    /**
     * Décode un message de réponse (43 / 47 / 4A).
     * CAN : 1 octet "nombre de codes" puis les codes. Autres protocoles : codes par paires, 0000 = remplissage.
     */
    fun decodeCodes(msg: String, sid: String, isCan: Boolean): List<String> {
        if (!msg.startsWith(sid) || msg.length < 2 || !isHex(msg)) return emptyList()
        val data = msg.substring(2)
        val hasCount = isCan || data.length % 4 == 2
        var body = data
        var limit = Int.MAX_VALUE
        if (hasCount && data.length >= 2) {
            limit = data.substring(0, 2).toInt(16)
            body = data.substring(2)
        }
        val out = ArrayList<String>()
        var i = 0
        while (i + 4 <= body.length && out.size < limit) {
            val b1 = body.substring(i, i + 2).toInt(16)
            val b2 = body.substring(i + 2, i + 4).toInt(16)
            i += 4
            if (b1 == 0 && b2 == 0) continue
            out.add(codeOf(b1, b2))
        }
        return out
    }

    /** Mode 01 PID 01 : (voyant moteur allumé, nombre de défauts). */
    fun milInfo(raw: String?): Pair<Boolean, Int>? {
        val m = messages(raw).firstOrNull { it.startsWith("4101") && it.length >= 8 } ?: return null
        val a = m.substring(4, 6).toInt(16)
        return Pair((a and 0x80) != 0, a and 0x7F)
    }

    /** Réponse négative "7F <mode> <code>" : renvoie le code d'erreur (NRC), ou -1 si absent, ou null s'il n'y en a pas. */
    fun negative(msgs: List<String>, mode: String): Int? {
        val m = msgs.firstOrNull { it.startsWith("7F$mode") } ?: return null
        return if (m.length >= 6) m.substring(4, 6).toInt(16) else -1
    }

    fun flat(raw: String?): String = (raw ?: "").replace(" ", "").replace("\r", "").replace("\n", "").uppercase()
}
