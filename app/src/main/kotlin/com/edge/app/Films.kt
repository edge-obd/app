package com.edge.app

import android.content.Context
import android.util.Log
import java.io.File
import java.util.Locale

/** Whether a film may go when space runs out. */
enum class Kept(val mark: String) {
    NO(""),
    /** The app kept it, because of a hard stop or a jolt. */
    JOLT(".jolt"),
    /** The owner said so. Only the owner removes it. */
    OWNER(".kept"),
}

/** A piece of video. Its name says which trip it belongs to and from which second of that trip to which. */
data class Film(val file: File, val trip: String, val from: Double, val to: Double, val kept: Kept)

/** The films of the dashcam. Since 0.11.6 none are made, the old ones stay. They stay on this phone: only the owner shares one, piece by piece. No code sends them. */
class FilmStore(private val folder: File, private val free: () -> Long = { (folder.takeIf { it.exists() } ?: folder.absoluteFile.parentFile ?: folder).usableSpace }) {
    fun list(): List<Film> = folder.listFiles().orEmpty().mapNotNull(::read).sortedWith(compareBy({ it.trip }, { it.from }))

    fun of(trip: String): List<Film> = list().filter { it.trip == trip }

    fun used(): Long = list().sumOf { it.file.length() }

    /** Room for the next piece. It is listed only after [add]. */
    fun begin(): File {
        folder.mkdirs()
        return File.createTempFile("film", PART, folder)
    }

    /** What was cut off cannot be played: the phone writes the index of a video at its end. */
    fun clean() = folder.listFiles().orEmpty().filter { it.name.endsWith(PART) }.forEach { it.delete() }

    fun add(part: File, trip: String, from: Double, to: Double, kept: Kept): Film? = move(part, Film(part, trip, from, to, kept))

    fun keep(film: Film, kept: Kept): Film? = if (film.kept == kept) film else move(film.file, film.copy(kept = kept))

    fun delete(film: Film): Boolean = film.file.delete()

    /** Together with the trip, on the owner's word. */
    fun deleteOf(trip: String) = of(trip).forEach(::delete)

    /** The oldest go first. What the owner kept stays, and what the app kept goes only when that alone fills half the room. */
    fun makeRoom(limit: Long) {
        val old = list().sortedBy { it.file.lastModified() }
        fun drop(films: List<Film>, tooMuch: (Long) -> Boolean) {
            var sum = films.sumOf { it.file.length() }
            for (film in films) {
                if (!tooMuch(sum) && free() >= FREE_BYTES) return
                val size = film.file.length()
                if (delete(film)) sum -= size
            }
        }
        val jolts = old.filter { it.kept == Kept.JOLT }
        val others = old.filter { it.kept == Kept.NO }
        drop(others) { it + minOf(jolts.sumOf { film -> film.file.length() }, limit / 2) > limit }
        drop(jolts) { it > limit / 2 }
    }

    fun full() = free() < FREE_BYTES

    private fun move(file: File, film: Film): Film? {
        val name = String.format(Locale.US, "%s@%d-%d%s.mp4", film.trip, (film.from * 1000).toLong(), (film.to * 1000).toLong(), film.kept.mark)
        val target = File(folder, name)
        if (!file.renameTo(target)) {
            Log.w("EdgeFilms", "Could not name a film")
            return null
        }
        return film.copy(file = target)
    }

    private fun read(file: File): Film? {
        val (trip, from, to, mark) = NAME.matchEntire(file.name)?.destructured ?: return null
        return Film(file, trip, from.toLong() / 1000.0, to.toLong() / 1000.0, Kept.entries.first { it.mark == mark })
    }

    companion object {
        /** Trips need room too, and a full phone does odd things. */
        const val FREE_BYTES = 1_500_000_000L
        private const val PART = ".part"
        private val NAME = Regex("""(.+)@(\d+)-(\d+)(\.jolt|\.kept|)\.mp4""")

        fun of(context: Context) = FilmStore(File(context.filesDir, "films"))
    }
}

/**
 * Hard braking, from the car's own speed. The limit is PROVISIONAL: about half of what dry road allows.
 * [add] takes each speed once, with the time it was read, and tells how much was lost per second when it was a hard stop.
 */
class HardStops {
    private val points = ArrayDeque<Pair<Double, Double>>()
    private var quietUntil = Double.NEGATIVE_INFINITY

    fun add(time: Double, kmh: Double?): Double? {
        val last = points.lastOrNull()
        if (last != null && (time < last.first || time - last.first > LONGEST_S)) points.clear()
        if (kmh == null || time == points.lastOrNull()?.first) return null
        points.addLast(time to kmh)
        while (points.first().first < time - LONGEST_S) points.removeFirst()
        // Whole km/h read about once a second: over less than that, a late reading looks like a hard stop.
        val lost = points.filter { time - it.first >= SHORTEST_S && it.second >= FROM_KMH }.maxOfOrNull { (it.second - kmh) / (time - it.first) } ?: return null
        if (lost < HARD || time < quietUntil) return null
        quietUntil = time + AGAIN_S
        return lost
    }

    private companion object {
        const val SHORTEST_S = 0.9
        const val LONGEST_S = 2.1
        const val FROM_KMH = 25.0
        const val HARD = 14.0 // km/h each second, 0.4 g.
        const val AGAIN_S = 10.0
    }
}
