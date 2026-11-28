package com.mipassat.app.data.obd

/**
 * Interpreta las respuestas de un adaptador ELM327 (OBD2 estándar, SAE J1979). Sin Android: se
 * prueba en ObdParserTest.
 */
object ObdParser {

    /** Bytes de datos de la respuesta a un PID del modo 01 ("41 0C 1A F8" -> [0x1A, 0xF8]). */
    fun mode01(response: String, pid: Int): IntArray? {
        val bytes = hexBytes(response)
        // Varias ECU pueden contestar: se busca la primera aparición de 41 <pid>.
        for (i in 0 until bytes.size - 1) {
            if (bytes[i] == 0x41 && bytes[i + 1] == pid) return bytes.copyOfRange(i + 2, bytes.size)
        }
        return null
    }

    fun hexBytes(response: String): IntArray {
        val clean = response.uppercase().lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("SEARCHING") && !it.contains("NO DATA") && !it.contains("ERROR") && !it.startsWith("BUS") }
            // Con cabeceras CAN largas: "7E8 04 41 0C 1A F8" -> se quita "7E8" (3 cifras)
            .map { line -> line.replace(Regex("^[0-9A-F]{3}\\s+(?=[0-9A-F]{2}\\s)"), "") }
            .joinToString(" ")
            .replace(Regex("[^0-9A-F]"), "")
        return IntArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16) }
    }

    fun rpm(r: String) = mode01(r, 0x0C)?.takeIf { it.size >= 2 }?.let { (it[0] * 256 + it[1]) / 4 }
    fun speedKmh(r: String) = mode01(r, 0x0D)?.firstOrNull()
    fun coolantC(r: String) = mode01(r, 0x05)?.firstOrNull()?.let { it - 40 }
    fun intakeC(r: String) = mode01(r, 0x0F)?.firstOrNull()?.let { it - 40 }
    fun loadPct(r: String) = mode01(r, 0x04)?.firstOrNull()?.let { it * 100 / 255 }
    fun fuelPct(r: String) = mode01(r, 0x2F)?.firstOrNull()?.let { it * 100.0 / 255 }
    fun moduleVoltage(r: String) = mode01(r, 0x42)?.takeIf { it.size >= 2 }?.let { (it[0] * 256 + it[1]) / 1000.0 }
    /** Cuentakilómetros (PID A6): solo lo dan coches recientes. */
    fun odometerKm(r: String) = mode01(r, 0xA6)?.takeIf { it.size >= 4 }
        ?.let { ((it[0].toLong() shl 24) + (it[1] shl 16) + (it[2] shl 8) + it[3]) / 10.0 }
    /** Respuesta de ATRV: "12.6V". */
    fun atVoltage(r: String) = Regex("(\\d{1,2}[.,]\\d)\\s*V", RegexOption.IGNORE_CASE).find(r)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()

    /**
     * Códigos de avería de los modos 03 (guardados) y 07 (pendientes): respuesta "43 ..." o "47 ...".
     * Cada código son 2 bytes; los dos primeros bits dicen el sistema (P motor, C chasis, B carrocería, U red).
     * En CAN el primer byte tras 43 es el número de códigos.
     */
    fun dtcs(response: String, mode: Int = 3): List<String> {
        val head = 0x40 + mode
        val lines = response.uppercase().lines().map { it.trim() }.filter { it.isNotEmpty() }
        val out = mutableListOf<String>()
        for (line in lines) {
            val b = hexBytes(line)
            val start = b.indexOfFirst { it == head }
            if (start < 0) continue
            var data = b.copyOfRange(start + 1, b.size)
            // CAN: "43 02 01 33 00 44" -> el 02 es el recuento si cuadra con lo que queda.
            if (data.size % 2 == 1) data = data.copyOfRange(1, data.size)
            for (i in 0 until data.size - 1 step 2) {
                val a = data[i]; val c = data[i + 1]
                if (a == 0 && c == 0) continue
                val sys = "PCBU"[(a shr 6) and 0x3]
                out += "$sys${(a shr 4) and 0x3}${(a and 0xF).toString(16).uppercase()}${c.toString(16).uppercase().padStart(2, '0')}"
            }
        }
        return out.distinct()
    }

    /** Explicación de averías habituales en un 2.0 TDI (genéricas OBD2). */
    private val KNOWN = mapOf(
        "P0087" to "Presión de combustible en el rail demasiado baja",
        "P0101" to "Caudalímetro (MAF): señal fuera de rango",
        "P0117" to "Sensor de temperatura del refrigerante: señal baja",
        "P0118" to "Sensor de temperatura del refrigerante: señal alta",
        "P0128" to "El motor tarda en calentarse (termostato)",
        "P0234" to "Sobrepresión del turbo",
        "P0299" to "Falta de presión del turbo",
        "P0300" to "Fallos de encendido / combustión irregular",
        "P0335" to "Sensor de posición del cigüeñal",
        "P0340" to "Sensor de posición del árbol de levas",
        "P0380" to "Circuito de calentadores (bujías de precalentamiento)",
        "P0401" to "Recirculación de gases (EGR): caudal insuficiente",
        "P0403" to "Válvula EGR: circuito",
        "P0420" to "Eficiencia del catalizador baja",
        "P0471" to "Sensor de presión de escape (filtro de partículas)",
        "P0562" to "Tensión del sistema baja (batería o alternador)",
        "P0571" to "Interruptor de la luz de freno",
        "P0606" to "Fallo interno de la centralita del motor",
        "P0670" to "Módulo de los calentadores",
        "P0700" to "Avería en el cambio (consulta la centralita del cambio)",
        "P2002" to "Filtro de partículas (FAP/DPF): eficiencia baja",
        "P2015" to "Colector de admisión: sensor de posición de las trampillas",
        "P2463" to "Filtro de partículas: exceso de hollín (hace falta regenerar)",
        "P20EE" to "Catalizador SCR (AdBlue): eficiencia baja",
        "P2BA9" to "AdBlue: calidad o dosificación incorrecta",
    )

    fun describe(code: String): String? = KNOWN[code]
}
