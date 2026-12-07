package com.coupeobd

/**
 * Base locale hors-ligne : descriptions des codes normalisés (SAE J2012, partie P0xxx/P2xxx surtout)
 * + règles de gravité et de système. Un code absent renvoie "description inconnue".
 */
object DtcDatabase {

    private val FIVE = listOf("circuit défaillant", "valeur hors plage", "signal trop bas", "signal trop haut", "signal intermittent")
    private val O2 = listOf("circuit défaillant", "tension trop basse", "tension trop haute", "réponse lente", "aucune activité détectée", "chauffage défaillant")

    // code|description  (les familles régulières sont générées plus bas)
    private const val RAW = """
P0010|Actionneur de calage d'arbre à cames A (banc 1) : circuit défaillant
P0011|Calage d'arbre à cames A (banc 1) : trop avancé ou performance
P0012|Calage d'arbre à cames A (banc 1) : trop retardé
P0013|Actionneur de calage d'arbre à cames B (banc 1) : circuit défaillant
P0014|Calage d'arbre à cames B (banc 1) : trop avancé ou performance
P0016|Corrélation vilebrequin / arbre à cames (banc 1, capteur A)
P0017|Corrélation vilebrequin / arbre à cames (banc 1, capteur B)
P0020|Actionneur de calage d'arbre à cames A (banc 2) : circuit défaillant
P0021|Calage d'arbre à cames A (banc 2) : trop avancé ou performance
P0022|Calage d'arbre à cames A (banc 2) : trop retardé
P0030|Chauffage de la sonde O2 (banc 1 capteur 1) : circuit de commande
P0031|Chauffage de la sonde O2 (banc 1 capteur 1) : circuit trop bas
P0032|Chauffage de la sonde O2 (banc 1 capteur 1) : circuit trop haut
P0036|Chauffage de la sonde O2 (banc 1 capteur 2) : circuit de commande
P0037|Chauffage de la sonde O2 (banc 1 capteur 2) : circuit trop bas
P0038|Chauffage de la sonde O2 (banc 1 capteur 2) : circuit trop haut
P0045|Turbocompresseur : électrovanne de pression de suralimentation, circuit défaillant
P0087|Pression de la rampe de carburant trop basse
P0088|Pression de la rampe de carburant trop haute
P0089|Régulateur de pression de carburant : performance
P0125|Température du liquide de refroidissement insuffisante pour la boucle fermée
P0126|Température de fonctionnement du moteur insuffisante
P0127|Température d'air d'admission trop élevée
P0128|Thermostat : température du liquide inférieure à la température de régulation
P0170|Correction de carburant défaillante (banc 1)
P0171|Mélange trop pauvre (banc 1)
P0172|Mélange trop riche (banc 1)
P0173|Correction de carburant défaillante (banc 2)
P0174|Mélange trop pauvre (banc 2)
P0175|Mélange trop riche (banc 2)
P0180|Capteur de température de carburant A : circuit défaillant
P0190|Capteur de pression de la rampe de carburant : circuit défaillant
P0191|Capteur de pression de la rampe de carburant : valeur hors plage
P0192|Capteur de pression de la rampe de carburant : signal trop bas
P0193|Capteur de pression de la rampe de carburant : signal trop haut
P0200|Injecteur : circuit défaillant
P0217|Surchauffe du moteur
P0218|Surchauffe de la transmission
P0219|Régime moteur excessif (surrégime)
P0230|Pompe à carburant : circuit de commande primaire défaillant
P0231|Pompe à carburant : circuit secondaire trop bas
P0232|Pompe à carburant : circuit secondaire trop haut
P0234|Turbocompresseur : suralimentation excessive
P0235|Capteur de pression de suralimentation A : circuit défaillant
P0236|Capteur de pression de suralimentation A : valeur hors plage
P0243|Électrovanne de wastegate A : circuit défaillant
P0299|Turbocompresseur : suralimentation insuffisante
P0300|Ratés d'allumage multiples détectés
P0315|Système de position du vilebrequin : variation non apprise
P0320|Capteur de régime moteur (allumage) : circuit défaillant
P0321|Capteur de régime moteur (allumage) : valeur hors plage
P0322|Capteur de régime moteur (allumage) : aucun signal
P0323|Capteur de régime moteur (allumage) : signal intermittent
P0325|Capteur de cliquetis 1 (banc 1) : circuit défaillant
P0326|Capteur de cliquetis 1 (banc 1) : valeur hors plage
P0327|Capteur de cliquetis 1 (banc 1) : signal trop bas
P0328|Capteur de cliquetis 1 (banc 1) : signal trop haut
P0330|Capteur de cliquetis 2 (banc 2) : circuit défaillant
P0385|Capteur de vilebrequin B : circuit défaillant
P0400|Recirculation des gaz d'échappement (EGR) : débit défaillant
P0401|EGR : débit insuffisant
P0402|EGR : débit excessif
P0403|EGR : circuit de commande défaillant
P0404|EGR : plage / performance
P0405|Capteur EGR A : signal trop bas
P0406|Capteur EGR A : signal trop haut
P0410|Système d'air secondaire défaillant
P0411|Air secondaire : débit incorrect
P0412|Air secondaire : électrovanne de commutation A, circuit défaillant
P0420|Catalyseur : efficacité inférieure au seuil (banc 1)
P0421|Catalyseur : efficacité au démarrage inférieure au seuil (banc 1)
P0430|Catalyseur : efficacité inférieure au seuil (banc 2)
P0431|Catalyseur : efficacité au démarrage inférieure au seuil (banc 2)
P0440|Système EVAP (vapeurs de carburant) défaillant
P0441|EVAP : débit de purge incorrect
P0442|EVAP : petite fuite détectée
P0443|EVAP : électrovanne de purge, circuit défaillant
P0444|EVAP : électrovanne de purge, circuit ouvert
P0445|EVAP : électrovanne de purge, court-circuit
P0446|EVAP : circuit de ventilation défaillant
P0447|EVAP : circuit de ventilation ouvert
P0448|EVAP : circuit de ventilation en court-circuit
P0449|EVAP : électrovanne de ventilation défaillante
P0455|EVAP : grosse fuite détectée
P0456|EVAP : très petite fuite détectée
P0457|EVAP : fuite détectée (bouchon de réservoir desserré ou absent)
P0460|Capteur de niveau de carburant : circuit défaillant
P0461|Capteur de niveau de carburant : valeur hors plage
P0462|Capteur de niveau de carburant : signal trop bas
P0463|Capteur de niveau de carburant : signal trop haut
P0480|Ventilateur de refroidissement 1 : circuit de commande défaillant
P0481|Ventilateur de refroidissement 2 : circuit de commande défaillant
P0500|Capteur de vitesse du véhicule : défaillant
P0501|Capteur de vitesse du véhicule : valeur hors plage
P0502|Capteur de vitesse du véhicule : signal trop bas
P0503|Capteur de vitesse du véhicule : signal intermittent
P0505|Régulation du ralenti défaillante
P0506|Régime de ralenti trop bas
P0507|Régime de ralenti trop haut
P0510|Contacteur de papillon fermé : défaillant
P0524|Pression d'huile moteur trop basse
P0560|Tension du système défaillante
P0561|Tension du système instable
P0562|Tension du système trop basse
P0563|Tension du système trop haute
P0571|Contacteur de frein (régulateur de vitesse) : circuit défaillant
P0600|Liaison de communication série défaillante
P0601|Calculateur : erreur de mémoire (somme de contrôle)
P0602|Calculateur : erreur de programmation
P0603|Calculateur : erreur de mémoire KAM
P0604|Calculateur : erreur de mémoire RAM
P0605|Calculateur : erreur de mémoire ROM
P0606|Calculateur : défaut du processeur
P0607|Calculateur : problème de performance
P0615|Relais de démarreur : circuit défaillant
P0616|Relais de démarreur : circuit trop bas
P0617|Relais de démarreur : circuit trop haut
P0620|Alternateur : circuit de commande défaillant
P0621|Témoin d'alternateur (L) : circuit défaillant
P0622|Alternateur : circuit de champ (F) défaillant
P0627|Pompe à carburant A : circuit de commande ouvert
P0630|Numéro VIN non programmé ou incompatible
P0634|Température interne du calculateur trop élevée
P0638|Actionneur de papillon (banc 1) : plage / performance
P0645|Relais d'embrayage de climatisation : circuit défaillant
P0650|Voyant moteur (MIL) : circuit de commande défaillant
P0685|Relais principal du calculateur : circuit défaillant
P0700|Système de commande de la transmission défaillant
P0701|Transmission : plage / performance
P0705|Capteur de position du levier de vitesses : circuit défaillant
P0710|Capteur de température d'huile de transmission : circuit défaillant
P0715|Capteur de vitesse d'entrée de transmission : circuit défaillant
P0720|Capteur de vitesse de sortie de transmission : circuit défaillant
P0725|Signal de régime moteur (transmission) : circuit défaillant
P0730|Rapport de transmission incorrect
P0740|Embrayage de convertisseur (TCC) : circuit défaillant
P0741|Embrayage de convertisseur (TCC) : performance ou bloqué ouvert
P0742|Embrayage de convertisseur (TCC) : bloqué fermé
P0743|Embrayage de convertisseur (TCC) : défaut électrique
P0750|Électrovanne de changement de vitesse A : défaillante
P0755|Électrovanne de changement de vitesse B : défaillante
P0760|Électrovanne de changement de vitesse C : défaillante
P0765|Électrovanne de changement de vitesse D : défaillante
P0770|Électrovanne de changement de vitesse E : défaillante
P0780|Changement de vitesse défaillant
P0781|Passage de rapport 1-2 défaillant
P0782|Passage de rapport 2-3 défaillant
P0783|Passage de rapport 3-4 défaillant
P0784|Passage de rapport 4-5 défaillant
P0850|Contacteur point mort / parking : circuit défaillant
P1123|Correction de carburant long terme (additive) : mélange trop riche (code Hyundai/Kia)
P2096|Post-catalyseur : mélange trop pauvre (banc 1)
P2097|Post-catalyseur : mélange trop riche (banc 1)
P2101|Moteur du papillon A : circuit de commande défaillant
P2106|Papillon motorisé : limitation de puissance forcée
P2111|Papillon motorisé : bloqué ouvert
P2112|Papillon motorisé : bloqué fermé
P2135|Capteurs de papillon / pédale A et B : corrélation incorrecte
P2138|Capteurs de pédale D et E : corrélation incorrecte
P2195|Sonde O2 (banc 1 capteur 1) : signal bloqué sur pauvre
P2196|Sonde O2 (banc 1 capteur 1) : signal bloqué sur riche
P2270|Sonde O2 (banc 1 capteur 2) : signal bloqué sur pauvre
P2271|Sonde O2 (banc 1 capteur 2) : signal bloqué sur riche
P2300|Bobine d'allumage A : circuit primaire trop bas
P2301|Bobine d'allumage A : circuit primaire trop haut
P2A00|Sonde O2 (banc 1 capteur 1) : plage / performance du circuit
C0035|Capteur de vitesse de roue avant gauche (désignation courante)
C0040|Capteur de vitesse de roue avant droite (désignation courante)
C0045|Capteur de vitesse de roue arrière gauche (désignation courante)
C0050|Capteur de vitesse de roue arrière droite (désignation courante)
U0001|Bus de communication CAN haute vitesse défaillant
U0100|Perte de communication avec le calculateur moteur (ECM/PCM)
U0101|Perte de communication avec le calculateur de boîte de vitesses (TCM)
U0121|Perte de communication avec le calculateur ABS
U0140|Perte de communication avec le calculateur de carrosserie (BCM)
U0151|Perte de communication avec le calculateur d'airbag
U0155|Perte de communication avec le combiné d'instruments
U0401|Données invalides reçues du calculateur moteur
U0402|Données invalides reçues du calculateur de boîte de vitesses
U0415|Données invalides reçues du calculateur ABS
"""

    private val map: Map<String, String> by lazy {
        val m = HashMap<String, String>()
        // familles régulières
        listOf(100 to "Débitmètre d'air (MAF)", 105 to "Capteur de pression d'admission (MAP)",
            110 to "Capteur de température d'air d'admission", 115 to "Capteur de température du liquide de refroidissement",
            120 to "Capteur de position du papillon / pédale (A)", 335 to "Capteur de position du vilebrequin (A)",
            340 to "Capteur d'arbre à cames (A, banc 1)", 450 to "Capteur de pression du système EVAP",
            520 to "Capteur de pression d'huile").forEach { (base, name) ->
            for (k in 0 until 5) m[String.format("P%04d", base + k)] = "$name : ${FIVE[k]}"
        }
        listOf(130 to "banc 1 capteur 1 (amont)", 136 to "banc 1 capteur 2 (aval)", 142 to "banc 1 capteur 3",
            150 to "banc 2 capteur 1 (amont)", 156 to "banc 2 capteur 2 (aval)", 162 to "banc 2 capteur 3").forEach { (base, name) ->
            for (k in 0 until 6) m[String.format("P%04d", base + k)] = "Sonde O2 ($name) : ${O2[k]}"
        }
        for (c in 1..8) m[String.format("P%04d", 200 + c)] = "Injecteur cylindre $c : circuit défaillant"
        for (c in 1..12) m[String.format("P%04d", 300 + c)] = "Ratés d'allumage détectés — cylindre $c"
        for (i in 0..11) m[String.format("P%04d", 351 + i)] = "Bobine d'allumage ${'A' + i} : circuit primaire / secondaire défaillant"
        for (c in 1..6) m[String.format("P%04d", 670 + c)] = "Bougie de préchauffage cylindre $c : circuit défaillant"
        for (g in 1..6) m[String.format("P%04d", 730 + g)] = if (g == 6) "Rapport de marche arrière incorrect" else "Rapport $g incorrect"
        for (line in RAW.lines()) {
            val i = line.indexOf('|')
            if (i > 0) m[line.substring(0, i).trim()] = line.substring(i + 1).trim()
        }
        m
    }

    /** (description, connue ?) */
    fun describe(code: String): Pair<String, Boolean> {
        val d = map[code.uppercase()]
        if (d != null) return Pair(d, true)
        val manuf = !isGeneric(code)
        return Pair(
            if (manuf) "Description inconnue : code spécifique au constructeur. Consulte la documentation de ta marque."
            else "Description inconnue : code non répertorié dans la base hors-ligne.",
            false
        )
    }

    /** Code normalisé (SAE) ou spécifique constructeur ? */
    fun isGeneric(code: String): Boolean {
        if (code.length < 2) return false
        return if (code[0] == 'P') code[1] == '0' || code[1] == '2' else code[1] == '0'
    }

    fun system(code: String): String = when (code.firstOrNull()) {
        'P' -> "Groupe motopropulseur"
        'C' -> "Châssis"
        'B' -> "Carrosserie"
        'U' -> "Réseau / communication"
        else -> "Inconnu"
    }

    /** Gravité estimée d'après le type de défaut (indicatif, pas une valeur normalisée). */
    fun severity(code: String): Severity {
        val n = code.drop(1).toIntOrNull(16) ?: return Severity.MEDIUM
        return when (code.firstOrNull()) {
            'U' -> if (n < 0x0200) Severity.HIGH else Severity.MEDIUM
            'B' -> Severity.HIGH                                   // carrosserie : airbags, sécurité
            'C' -> Severity.MEDIUM
            'P' -> when {
                n in 0x0300..0x0312 || n in 0x0335..0x0339 -> Severity.HIGH        // ratés, vilebrequin
                n in 0x0217..0x0219 || n in 0x0520..0x0524 || n in 0x0230..0x0232 -> Severity.HIGH // surchauffe, huile, pompe
                n in 0x0087..0x0089 || n in 0x0601..0x0607 -> Severity.HIGH        // rampe, calculateur
                n in 0x0440..0x0457 || n in 0x0030..0x0038 || n == 0x0650 -> Severity.LOW          // EVAP, chauffage sonde, MIL
                else -> Severity.MEDIUM
            }
            else -> Severity.MEDIUM
        }
    }

    fun entry(code: String, kind: DtcKind): DtcEntry {
        val (desc, known) = describe(code)
        return DtcEntry(code, kind, desc, known, severity(code), system(code), isGeneric(code))
    }
}
