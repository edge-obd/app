package com.edge.app

import com.edge.core.CarProfile
import com.edge.core.Cars
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

// The EDGE-OBD cloud, without anything of Android in it, so that it can move to other systems as it is.
// The other end is cloud/. What may leave the phone is promised in docs/TERMS.md: change both or none.

/** Where the cloud is. Empty, for a copy of this app without one: nothing is sent. */
const val CLOUD_ADDRESS = "https://edge-obd.status-dash.workers.dev"

/** The version of docs/TERMS.md this app shows. A new one asks the owner again. */
const val CLOUD_TERMS = "2"

private val CLOUD_NAME = Regex("([a-z0-9]{1,16})-(20\\d\\d-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\\d|3[01]))-([0-9a-f]{16})")
private val SECRET = Regex("[A-Za-z0-9_-]{43}")

/** The cloud will never take this one trip. The others may still go. */
class NotThisTrip(message: String) : Refused(message)

/** The cloud is switched off at the other end. Every trip stays here and goes later. */
class CloudClosed : IOException("EDGE-OBD is not taking trips right now. They stay on your phone.")

/** A drive whose day is not known, because the phone's clock was wrong. */
private val NO_DAY: LocalDate = LocalDate.of(2000, 1, 1)

/** The key to a folder of one's own. Whoever has it can read and delete what is in there. */
fun newCloudSecret(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })

fun cloudSecretLooksRight(text: String) = SECRET.matches(text)

data class CloudTrip(val name: String, val bytes: Long) {
    val car: CarProfile get() = Cars.byId(CLOUD_NAME.matchEntire(name)?.groupValues?.get(1))
    val day: LocalDate? get() = CLOUD_NAME.matchEntire(name)?.groupValues?.get(2)?.let { try { LocalDate.parse(it) } catch (ignored: java.time.DateTimeException) { null } }?.takeIf { it != NO_DAY }
}

/** The car, the day, and a random number instead of the time and the trip's own name. */
fun newCloudName(trip: Trip, zone: ZoneId = ZoneId.systemDefault()): String {
    val day = trip.startMillis?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }?.takeIf { it.year in 2001..2099 } ?: NO_DAY
    return "${trip.car.id}-$day-" + ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
}

/** Columns that never leave the phone: together with a date the odometer would point to one car. */
private val PRIVATE_COLUMNS = setOf("ODO (km)")

/** What of the trouble codes goes along. Anything new stays here until it is added on purpose. */
private val CODE_KEYS = listOf("lamp", "stored", "pending", "permanent", "warmUps", "checks", "freeze", "tests")
private val ROUNDED = listOf("clearedKm", "lampKm")

/**
 * The copy of a trip that may leave the phone, packed. First line: what is known about the trip. Then the readings.
 * Made from a list of what may go, not of what may not, so that nothing slips through later.
 */
fun cleanedTrip(trip: Trip, app: String): ByteArray {
    val known = try {
        trip.info?.let { JSONObject(it.readText()) }
    } catch (ignored: JSONException) {
        null
    } ?: JSONObject()
    val out = ByteArrayOutputStream()
    trip.csv.bufferedReader().use { reader ->
        val header = reader.readLine()?.split(",") ?: throw NotThisTrip("The trip is empty")
        if (header.first() != "Time (s)") throw NotThisTrip("This is not a trip file")
        val masked = header.last() == "FRESHMASK (bits)"
        val names = trip.car.columnsByHeader.keys
        val readings = header.indices.drop(1).filter { header[it] in names && header[it] !in PRIVATE_COLUMNS }
        val about = JSONObject().put("format", 1).put("app", app).put("car", trip.car.id)
        for (key in listOf("seconds", "rows")) known.optDouble(key).takeUnless { it.isNaN() }?.let { about.put(key, it) }
        known.optJSONObject("codes")?.let { codes ->
            val some = JSONObject()
            for (key in CODE_KEYS) if (!codes.isNull(key)) some.put(key, codes.get(key))
            for (key in ROUNDED) codes.optDouble(key).takeUnless { it.isNaN() }?.let { some.put(key, Math.round(it / 1000) * 1000) }
            about.put("codes", some)
        }
        GZIPOutputStream(out).bufferedWriter().use { writer ->
            writer.write(about.toString() + "\n")
            writer.write((listOf(header[0]) + readings.map { header[it] }).joinToString(",") + (if (masked) ",FRESHMASK (bits)" else "") + "\n")
            while (true) {
                val cells = (reader.readLine() ?: break).split(",")
                if (cells.size != header.size || (listOf(0) + readings).any { cells[it].isNotEmpty() && cells[it].toDoubleOrNull() == null }) continue
                writer.write(cells[0])
                for (i in readings) writer.write("," + cells[i])
                if (masked) { // One bit for each reading, in the order of the columns. Those left out take theirs along.
                    val old = cells.last().toBigIntegerOrNull() ?: BigInteger.ZERO
                    var fresh = BigInteger.ZERO
                    readings.forEachIndexed { to, from -> if (old.testBit(from - 1)) fresh = fresh.setBit(to) }
                    writer.write(",$fresh")
                }
                writer.write("\n")
            }
        }
    }
    return out.toByteArray()
}

private const val MOST_TEXT = 80_000_000L

/** Writes a trip from the cloud as an ordinary one into [folder], so that the same pages can open it. */
fun unpackCloudTrip(cloud: CloudTrip, packed: ByteArray, folder: File): File {
    if (cloud.car.id != cloud.name.substringBefore('-')) throw Refused("This version of the app does not know that car")
    val day = cloud.day
    val csv = File(folder.apply { mkdirs() }, "${cloud.car.filePrefix}_USB_${(day ?: NO_DAY).toString().replace("-", "")}T120000Z_${cloud.name.takeLast(8)}.csv")
    val part = File(folder, csv.name + ".part")
    try {
        GZIPInputStream(ByteArrayInputStream(packed)).bufferedReader().use { reader ->
            val about = JSONObject(reader.readLine() ?: throw IOException("The trip is empty"))
            if (about.optInt("format") != 1) throw Refused("This trip needs a newer version of the app")
            var room = MOST_TEXT
            part.bufferedWriter().use { writer ->
                var line = reader.readLine()
                if (line == null || !line.startsWith("Time (s),")) throw IOException("The trip cannot be read")
                while (line != null) {
                    room -= line.length
                    if (room < 0) throw Refused("The trip is too large")
                    writer.write(line + "\n")
                    line = reader.readLine()
                }
            }
            about.put("clock_ok", day != null).put("ended", "from the cloud")
            if (day != null) about.put("start_utc", day.atTime(12, 0).toEpochSecond(ZoneOffset.UTC))
            File(folder, csv.nameWithoutExtension + ".json").writeText(about.toString())
        }
        if (!part.renameTo(csv)) { csv.delete(); if (!part.renameTo(csv)) throw IOException("No room on the phone") }
        return csv
    } catch (e: JSONException) {
        throw IOException("The trip cannot be read")
    } finally {
        part.delete()
    }
}

class CloudAnswer(val code: Int, val body: ByteArray, val sum: String? = null) {
    val json: JSONObject get() = try { JSONObject(String(body)) } catch (ignored: JSONException) { throw IOException("The cloud gave an answer that cannot be read") }
}

/** The one thing each system has to bring: a request over https that never follows a pointer to another address. */
fun interface CloudLink {
    fun ask(method: String, path: String, headers: Map<String, String>, body: ByteArray?): CloudAnswer
}

class Cloud(private val link: CloudLink, secret: String) {
    private val key = mapOf("Authorization" to "Bearer $secret")

    /** Throws unless the cloud names the checksum of exactly these bytes. */
    fun send(name: String, packed: ByteArray) {
        val answer = link.ask("PUT", "/v1/trips/$name", key + ("X-Terms" to CLOUD_TERMS), Base64.getEncoder().encode(packed))
        if (isClosed(answer)) throw CloudClosed()
        if (answer.code != 200) throw problem(answer)
        if (answer.json.optString("sha") != gitSum(packed)) throw IOException("The cloud did not confirm the trip")
    }

    /** Newest day first. */
    fun list(): List<CloudTrip> {
        val answer = link.ask("GET", "/v1/trips", key, null)
        if (answer.code != 200) throw problem(answer)
        val trips = answer.json.optJSONArray("trips") ?: JSONArray()
        return (0 until trips.length()).mapNotNull { trips.optJSONObject(it) }.filter { CLOUD_NAME.matches(it.optString("trip")) }
            .map { CloudTrip(it.getString("trip"), it.optLong("bytes")) }.sortedByDescending { it.name.substringAfter('-') }
    }

    fun get(name: String): ByteArray {
        val answer = link.ask("GET", "/v1/trips/$name", key, null)
        if (answer.code != 200) throw problem(answer)
        if (answer.sum != gitSum(answer.body)) throw IOException("The trip arrived damaged")
        return answer.body
    }

    /** What the analysis says about the trips of this folder. Null while it has said nothing yet. */
    fun feedback(): ByteArray? {
        val answer = link.ask("GET", "/v1/feedback", key, null)
        if (answer.code == 404) return null
        if (answer.code != 200) throw problem(answer)
        return answer.body
    }

    /** One that is no longer there counts as deleted. */
    fun delete(name: String) {
        val answer = link.ask("DELETE", "/v1/trips/$name", key, null)
        if (answer.code != 200 && answer.code != 404) throw problem(answer)
    }

    companion object {
        /** An e-mail address on the list for news, or off it. Goes without the key, so nobody can link it to a folder. */
        fun news(link: CloudLink, email: String, join: Boolean) {
            val answer = link.ask(if (join) "POST" else "DELETE", "/v1/news", mapOf("Content-Type" to "application/json"), JSONObject().put("email", email).toString().toByteArray())
            if (answer.code == 400) throw Refused("Please check the address")
            if (isClosed(answer)) throw IOException("Signing up is closed right now")
            if (answer.code != 200) throw problem(answer)
        }

        /** Only when it says so itself. Any other 503 is a fault that passes. */
        private fun isClosed(answer: CloudAnswer) = answer.code == 503 && try {
            JSONObject(String(answer.body)).optString("error") == "closed"
        } catch (ignored: JSONException) {
            false
        }

        private fun problem(answer: CloudAnswer): IOException = when (answer.code) {
            400, 413 -> NotThisTrip("The cloud does not take this trip")
            401 -> Refused("The key to your folder is not right")
            403 -> Refused("The terms have changed. Update the app and read them again")
            404 -> Refused("It is no longer in the cloud")
            429 -> IOException("Enough for now, the rest follows later")
            507 -> IOException("The cloud is full")
            else -> IOException("The cloud answered ${answer.code}")
        }
    }
}

private val EMAIL = Regex("[A-Za-z0-9._%+-]{1,64}@(?=.{4,190}$)(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z]{2,24}")

fun emailLooksRight(text: String) = EMAIL.matches(text)
