package com.edge.app

/** The highest boost of a drive, for the line on the dial. In kPa above outside air. The readings are about 0.7 s apart, so the very top of a short pull can be missed. */
internal class BoostMarks {
    var most: Double? = null
        private set

    fun add(boost: Double?) {
        if (boost != null && boost >= SOME) most = maxOf(most ?: boost, boost)
    }

    private companion object {
        /** 1 PSI. */
        const val SOME = 6.895
    }
}
