package com.edge.app

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream

/**
 * Keeps the newest drives on the phone and clears the readings of older ones, the owner's wish of 2026-12-28. A drive is cleared only when the cloud has it at this
 * very moment, row for row. Waiting, unsent and open ones stay, and so do those sent to a place of the owner's own, because the app cannot fetch them back.
 * Videos are never touched: they are nowhere else.
 */
internal object Archive {
    /** So many of the newest drives stay. */
    const val STAYS = 10

    /** The drive on the screen right now. It is not taken away while somebody looks at it. */
    @Volatile var open: String? = null

    /** Those that leave the list of the Trips page: past the newest [STAYS], and with a copy elsewhere. */
    fun older(trips: List<Trip>): List<Trip> = trips.sortedByDescending { it.order }.drop(STAYS).filter { it.uploaded || it.cloud?.state == InCloud.SENT }

    /** Returns how many were cleared. A fault ends it, and what is left waits for the next time. */
    fun clear(store: TripStore, health: Health, cloud: Cloud, stop: () -> Boolean): Int {
        val old = older(store.list()).filter { it.cloud?.state == InCloud.SENT && it.id != open }
        if (old.isEmpty() || stop()) return 0
        val there = cloud.list().associateBy { it.name } // Asked now. The phone's own note may be old.
        var cleared = 0
        for (trip in old) {
            if (stop()) break
            val name = trip.cloud!!.name
            if ((there[name]?.bytes ?: 0) <= 0) continue
            val whole = try {
                rowsIn(cleanedTrip(trip, "")).let { it > 0 && it == rowsIn(cloud.get(name)) }
            } catch (ignored: NotThisTrip) {
                false
            }
            if (whole && health.remember(trip) && trip.id != open && store.clear(trip)) cleared++
        }
        return cleared
    }

    /** The rows of readings in a packed trip, below its two lines at the top. */
    private fun rowsIn(packed: ByteArray): Int = GZIPInputStream(ByteArrayInputStream(packed)).bufferedReader().useLines { lines -> lines.drop(2).count { it.isNotBlank() } }

    /** An archived drive as it was, for the page of a trip: the readings from the cloud, and its name, time and codes from the phone. So its video is found too. */
    fun fetch(cloud: Cloud, trip: Trip, folder: File): Trip {
        val wanted = CloudTrip(trip.cloud?.name ?: throw IOException("The trip is not in the cloud"), 0)
        val got = fetchCloudTrip(cloud, wanted, folder)
        val csv = File(folder, trip.csv.name)
        if (got.csv != csv && !got.csv.renameTo(csv)) throw IOException("The trip cannot be read")
        return trip.copy(csv = csv, archived = false)
    }

    /** All of them on the phone again, before their folder in the cloud is emptied or changed for another. Throws when one cannot be fetched. Returns how many. */
    fun bringBack(store: TripStore, cloud: Cloud, folder: File): Int {
        val all = store.archived()
        for (trip in all) store.restore(trip, fetch(cloud, trip, folder).csv)
        folder.deleteRecursively()
        return all.size
    }
}
