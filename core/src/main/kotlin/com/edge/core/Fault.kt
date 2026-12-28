package com.edge.core

/**
 * What a trouble code is about, and which readings say most about it. While such a code is there, these come sooner than usual. Readings
 * the car is normally not asked for (see [EngineSettings.light]) join when the next trip begins, because the columns of a trip are fixed.
 * Everything here is on the list of [FORD] or a standard reading, so nothing new is ever sent. The most requests a second stay the same.
 *
 * Which code belongs where follows the public numbering of SAE J2012. How often is our own choice.
 */
enum class Fault(/** For the screen. */ val words: String, internal val every: Map<String, Double>) {
    MISFIRE("misfires of each cylinder, knock, spark and fuel correction", CYLINDER_MISFIRES.keys.associateWith { 8.0 } + mapOf("220345" to 5.0, "2205AC" to 30.0, "2205AD" to 30.0, "2205AE" to 30.0, "2205AF" to 30.0, "2203EC" to 10.0, "2203BD" to 10.0, "2216DC" to 300.0)),
    FUEL("fuel trims, rail pressure and the pump in the tank", mapOf("2203DC" to 2.0, "220548" to 5.0, "22041F" to 5.0, "220307" to 10.0, "2203BD" to 5.0)),
    BOOST("boost, wastegate and charge air", mapOf("220462" to 4.0, "2205B3" to 6.0, "2203CA" to 8.0)),
    HEAT("coolant, cylinder head and transmission heat", mapOf("0105" to 4.0, "2205FC" to 5.0, "221E1C" to 8.0)),
    CHARGING("voltage and alternator", mapOf("0142" to 3.0, "220378" to 12.0, "220551" to 12.0)),
    TRANSMISSION("gear, slip, fluid heat and pressure", mapOf("221E12" to 2.0, "221E19" to 5.0, "221E1C" to 6.0, "221E1A" to 8.0, "221E0A" to 8.0)),
    KNOCK("knock of each cylinder, octane and charge air", mapOf("2205AC" to 15.0, "2205AD" to 15.0, "2205AE" to 15.0, "2205AF" to 15.0, "2203E8" to 60.0, "2203CA" to 8.0, "2203EC" to 8.0)),
    CAMS("camshaft timing against its target", mapOf("220318" to 8.0, "2203BC" to 8.0, "220319" to 8.0, "2203BB" to 8.0, "220316" to 20.0, "220317" to 20.0)),
    EXHAUST("oxygen sensors, catalyst heat and fuel correction", mapOf("0115" to 3.0, "013C" to 8.0, "2203BD" to 8.0)),
    ;

    companion object {
        /** Null: no reading of ours says more about this code. */
        fun of(code: String): Fault? {
            if (code.length != 5 || code[0] != 'P') return null
            val n = code.substring(1).toIntOrNull(16) ?: return null
            return when (n) {
                in 0x0300..0x0316, in 0x0350..0x0362, in 0x0200..0x0212, in 0x0261..0x0296 -> MISFIRE
                in 0x0325..0x0334 -> KNOCK
                in 0x0087..0x0094, in 0x0148..0x0149, in 0x0170..0x0175, in 0x0177..0x0194, in 0x0230..0x0233, in 0x0251..0x0259, in 0x0627..0x0629, in 0x2096..0x2099, in 0x2177..0x2196 -> FUEL
                in 0x0033..0x0035, in 0x0045..0x0049, in 0x0234..0x0250, 0x0299, in 0x2261..0x2263 -> BOOST
                in 0x0115..0x0119, in 0x0125..0x0128, in 0x0217..0x0218, in 0x0480..0x0483, 0x1285, 0x1299 -> HEAT
                in 0x0560..0x0563, in 0x0620..0x0626 -> CHARGING
                in 0x0700..0x0999, in 0x2700..0x2799 -> TRANSMISSION
                in 0x0010..0x0029, in 0x0340..0x0349, in 0x0365..0x0369, in 0x0390..0x0394 -> CAMS
                in 0x0030..0x0032, in 0x0036..0x0044, in 0x0050..0x0064, in 0x0130..0x0147, in 0x0150..0x0167, in 0x0420..0x0439 -> EXHAUST
                else -> null
            }
        }

        /** Of several codes the first two kinds count, or everything would be urgent and nothing first. */
        fun all(codes: List<String>): List<Fault> = codes.mapNotNull(::of).distinct().take(2)
    }
}

/** How often each reading is wanted for [faults], in seconds. */
internal fun watched(faults: List<Fault>): Map<String, Double> = LinkedHashMap<String, Double>().apply {
    for (fault in faults) for ((key, every) in fault.every) put(key, minOf(every, this[key] ?: every))
}
