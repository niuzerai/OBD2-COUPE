package com.coupeobd

/** cat : 0 = classique, 1 = mécanique, 2 = électronique, 3 = autre. len = nombre d'octets de données (0 = inconnu). */
class PidDef(
    val pid: Int,
    val name: String,
    val label: String,
    val unit: String,
    val len: Int,
    val cat: Int,
    val slow: Boolean,
    val num: ((IntArray) -> Double)? = null,
    val txt: ((IntArray) -> String)? = null
)

/** Tous les paramètres OBD-II standard (mode 01) décodés. Les autres sont enregistrés en valeur brute. */
object Pids {
    private fun w(d: IntArray): Int = d[0] * 256 + d[1]

    private fun n(
        pid: Int, name: String, label: String, unit: String, len: Int, cat: Int,
        slow: Boolean = false, f: (IntArray) -> Double
    ) = PidDef(pid, name, label, unit, len, cat, slow, num = f)

    private fun t(pid: Int, name: String, label: String, len: Int, cat: Int, f: (IntArray) -> String) =
        PidDef(pid, name, label, "", len, cat, true, txt = f)

    private fun fuelStatus(c: Int): String = when (c) {
        1 -> "Boucle ouverte : moteur froid"
        2 -> "Boucle fermee (sonde O2)"
        4 -> "Boucle ouverte : charge ou deceleration"
        8 -> "Boucle ouverte : defaut systeme"
        16 -> "Boucle fermee : defaut sonde"
        else -> "Inconnu ($c)"
    }

    val elm = PidDef(-1, "ELM_VOLTAGE", "Tension batterie", "V", 0, 2, true, num = { 0.0 })

    val all: List<PidDef> = listOf(
        t(0x03, "FUEL_STATUS", "État boucle carburant", 2, 1) { fuelStatus(it[0]) },
        n(0x04, "ENGINE_LOAD", "Charge moteur", "%", 1, 0) { it[0] * 100.0 / 255 },
        n(0x05, "COOLANT_TEMP", "Eau moteur", "°C", 1, 0, true) { it[0] - 40.0 },
        n(0x06, "SHORT_FUEL_TRIM_1", "Correction carb. court B1", "%", 1, 1) { it[0] * 100.0 / 128 - 100 },
        n(0x07, "LONG_FUEL_TRIM_1", "Correction carb. long B1", "%", 1, 1) { it[0] * 100.0 / 128 - 100 },
        n(0x08, "SHORT_FUEL_TRIM_2", "Correction carb. court B2", "%", 1, 1) { it[0] * 100.0 / 128 - 100 },
        n(0x09, "LONG_FUEL_TRIM_2", "Correction carb. long B2", "%", 1, 1) { it[0] * 100.0 / 128 - 100 },
        n(0x0A, "FUEL_PRESSURE", "Pression carburant", "kPa", 1, 1) { it[0] * 3.0 },
        n(0x0B, "INTAKE_PRESSURE", "Pression admission", "kPa", 1, 1) { it[0].toDouble() },
        n(0x0C, "RPM", "Régime moteur", "tr/min", 2, 0) { w(it) / 4.0 },
        n(0x0D, "SPEED", "Vitesse", "km/h", 1, 0) { it[0].toDouble() },
        n(0x0E, "TIMING_ADVANCE", "Avance allumage", "°", 1, 1) { it[0] / 2.0 - 64 },
        n(0x0F, "INTAKE_TEMP", "Air admission", "°C", 1, 0, true) { it[0] - 40.0 },
        n(0x10, "MAF", "Débit d'air (MAF)", "g/s", 2, 1) { w(it) / 100.0 },
        n(0x11, "THROTTLE_POS", "Ouverture papillon", "%", 1, 0) { it[0] * 100.0 / 255 },
        n(0x1F, "RUN_TIME", "Temps depuis démarrage", "s", 2, 3, true) { w(it).toDouble() },
        n(0x21, "DISTANCE_W_MIL", "Km avec voyant allumé", "km", 2, 3, true) { w(it).toDouble() },
        n(0x22, "FUEL_RAIL_PRESSURE_VAC", "Rampe carburant (dépression)", "kPa", 2, 1) { w(it) * 0.079 },
        n(0x23, "FUEL_RAIL_PRESSURE_DIRECT", "Rampe carburant (directe)", "kPa", 2, 1) { w(it) * 10.0 },
        n(0x2C, "COMMANDED_EGR", "EGR commandée", "%", 1, 1) { it[0] * 100.0 / 255 },
        n(0x2D, "EGR_ERROR", "Erreur EGR", "%", 1, 1) { it[0] * 100.0 / 128 - 100 },
        n(0x2E, "EVAPORATIVE_PURGE", "Purge évaporation", "%", 1, 1) { it[0] * 100.0 / 255 },
        n(0x2F, "FUEL_LEVEL", "Niveau carburant", "%", 1, 3, true) { it[0] * 100.0 / 255 },
        n(0x30, "WARMUPS_SINCE_DTC_CLEAR", "Cycles de chauffe depuis effacement", "", 1, 3, true) { it[0].toDouble() },
        n(0x31, "DISTANCE_SINCE_DTC_CLEAR", "Km depuis effacement codes", "km", 2, 3, true) { w(it).toDouble() },
        n(0x32, "EVAP_VAPOR_PRESSURE", "Pression vapeurs réservoir", "Pa", 2, 1) {
            val s = w(it); (if (s > 32767) s - 65536 else s) / 4.0
        },
        n(0x33, "BAROMETRIC_PRESSURE", "Pression atmosphérique", "kPa", 1, 1, true) { it[0].toDouble() },
        n(0x42, "CONTROL_MODULE_VOLTAGE", "Tension calculateur", "V", 2, 2, true) { w(it) / 1000.0 },
        n(0x43, "ABSOLUTE_LOAD", "Charge absolue", "%", 2, 1) { w(it) * 100.0 / 255 },
        n(0x44, "COMMANDED_EQUIV_RATIO", "Richesse commandée (λ)", "", 2, 1) { w(it) / 32768.0 },
        n(0x45, "RELATIVE_THROTTLE_POS", "Papillon relatif", "%", 1, 2) { it[0] * 100.0 / 255 },
        n(0x46, "AMBIANT_AIR_TEMP", "Température extérieure", "°C", 1, 3, true) { it[0] - 40.0 },
        n(0x4C, "COMMANDED_THROTTLE_ACTUATOR", "Papillon commandé", "%", 1, 2) { it[0] * 100.0 / 255 },
        n(0x4D, "RUN_TIME_MIL", "Minutes voyant allumé", "min", 2, 3, true) { w(it).toDouble() },
        n(0x4E, "TIME_SINCE_DTC_CLEARED", "Minutes depuis effacement codes", "min", 2, 3, true) { w(it).toDouble() },
        n(0x52, "ETHANOL_PERCENT", "Éthanol", "%", 1, 1, true) { it[0] * 100.0 / 255 },
        n(0x53, "EVAP_VAPOR_PRESSURE_ABS", "Pression vapeurs réservoir (abs.)", "kPa", 2, 1) { w(it) / 200.0 },
        n(0x59, "FUEL_RAIL_PRESSURE_ABS", "Rampe carburant absolue", "kPa", 2, 1) { w(it) * 10.0 },
        n(0x5A, "RELATIVE_ACCEL_POS", "Pédale relative", "%", 1, 2) { it[0] * 100.0 / 255 },
        n(0x5B, "HYBRID_BATTERY_REMAINING", "Batterie hybride", "%", 1, 2) { it[0] * 100.0 / 255 },
        n(0x5C, "OIL_TEMP", "Huile moteur", "°C", 1, 1, true) { it[0] - 40.0 },
        n(0x5D, "FUEL_INJECT_TIMING", "Calage injection", "°", 2, 1) { w(it) / 128.0 - 210 },
        n(0x5E, "FUEL_RATE", "Débit carburant", "L/h", 2, 1) { w(it) / 20.0 },
        n(0x61, "DRIVER_DEMAND_TORQUE", "Couple demandé", "%", 1, 1) { it[0] - 125.0 },
        n(0x62, "ACTUAL_TORQUE", "Couple réel", "%", 1, 1) { it[0] - 125.0 },
        n(0x63, "REFERENCE_TORQUE", "Couple de référence", "Nm", 2, 1) { w(it).toDouble() },
        t(0x12, "SEC_AIR_STATUS", "Air secondaire", 1, 1) {
            when (it[0]) { 1 -> "Amont"; 2 -> "Aval catalyseur"; 4 -> "Atmosphere"; 8 -> "Pompe arretee"; else -> "Code ${it[0]}" }
        },
        t(0x1C, "OBD_STANDARD", "Norme OBD", 1, 3) { "Code ${it[0]}" },
        t(0x51, "FUEL_TYPE", "Type de carburant", 1, 3) {
            when (it[0]) { 1 -> "Essence"; 2 -> "Methanol"; 3 -> "Ethanol"; 4 -> "Diesel"; 5 -> "GPL"; 6 -> "Gaz naturel"; 8 -> "Electrique"; else -> "Code ${it[0]}" }
        },
        n(0x54, "EVAP_VAPOR_PRESSURE_ALT", "Pression réservoir (alternative)", "Pa", 2, 1) { w(it) - 32767.0 },
        n(0x55, "SHORT_O2_TRIM_B1", "Correction sonde aval court B1", "%", 1, 1) { it[0] * 100.0 / 128 - 100 },
        n(0x56, "LONG_O2_TRIM_B1", "Correction sonde aval long B1", "%", 1, 1) { it[0] * 100.0 / 128 - 100 },
        n(0x57, "SHORT_O2_TRIM_B2", "Correction sonde aval court B2", "%", 1, 1) { it[0] * 100.0 / 128 - 100 },
        n(0x58, "LONG_O2_TRIM_B2", "Correction sonde aval long B2", "%", 1, 1) { it[0] * 100.0 / 128 - 100 }
    ) +
        // sondes large bande : courant
        (0x34..0x3B).map { p ->
            n(p, "O2_S${p - 0x33}_WR_CURRENT", "Sonde large bande S${p - 0x33} (courant)", "mA", 4, 2) {
                (it[2] * 256 + it[3]) / 256.0 - 128
            }
        } +
        // sondes O2 classiques : tension en volts
        (0x14..0x1B).map { p ->
            val i = p - 0x14
            n(p, "O2_B${i / 4 + 1}S${i % 4 + 1}", "Sonde O2 B${i / 4 + 1}S${i % 4 + 1}", "V", 2, 2) { it[0] / 200.0 }
        } +
        // sondes large bande : richesse λ
        (0x24..0x2B).map { p ->
            n(p, "O2_S${p - 0x23}_WR_LAMBDA", "Sonde large bande S${p - 0x23} (λ)", "", 4, 2) { w(it) * 2.0 / 65536 }
        } +
        // températures catalyseur
        listOf(0x3C to "B1S1", 0x3D to "B2S1", 0x3E to "B1S2", 0x3F to "B2S2").map { (p, s) ->
            n(p, "CATALYST_TEMP_$s", "Catalyseur $s", "°C", 2, 1) { w(it) / 10.0 - 40 }
        } +
        // papillons et pédales
        listOf(
            0x47 to "ABSOLUTE_THROTTLE_POS_B", 0x48 to "ABSOLUTE_THROTTLE_POS_C",
            0x49 to "ACCELERATOR_POS_D", 0x4A to "ACCELERATOR_POS_E", 0x4B to "ACCELERATOR_POS_F"
        ).map { (p, name) ->
            n(p, name, name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }, "%", 1, 2) {
                it[0] * 100.0 / 255
            }
        }

    /** Valeurs calculées à partir des mesures (pas demandées à la voiture). */
    val calc: List<PidDef> = listOf(
        PidDef(-2, "CALC_TRIM_TOTAL_B1", "Correction carburant totale B1 (calculée)", "%", 0, 1, false, num = { 0.0 }),
        PidDef(-3, "CALC_FUEL_RATE", "Débit carburant estimé (calculé)", "L/h", 0, 1, false, num = { 0.0 }),
        PidDef(-4, "CALC_CONSUMPTION", "Consommation instantanée (calculée)", "L/100", 0, 1, false, num = { 0.0 }),
        PidDef(-5, "CALC_ACCEL", "Accélération (calculée)", "m/s²", 0, 0, false, num = { 0.0 })
    )

    val known: Map<Int, PidDef> = all.associateBy { it.pid }

    /** Paramètre pris en charge par la voiture mais non décodé : on enregistre les octets bruts. */
    fun raw(pid: Int) = PidDef(
        pid, String.format("PID_%02X", pid), String.format("PID %02X (valeur brute)", pid), "",
        0, 3, true, txt = { d -> d.joinToString("") { String.format("%02X", it) } }
    )
}
