package com.edge.app

import java.io.File
import java.io.IOException
import java.util.Calendar
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

const val KM_PER_MILE = 1.609344
private const val SOON_MILES = 500.0
private const val SOON_MS = 30L * 24 * 3600 * 1000

/**
 * One job on the car, as the owner typed it. Miles, because the dash counts miles. The interval comes from the owner's
 * manual: the app suggests none.
 */
data class Service(val name: String, val doneMiles: Double?, val doneMillis: Long?, val everyMiles: Double?, val everyMonths: Int?)

/** Where the odometer stood, typed by the owner. */
data class Odometer(val miles: Double, val atMillis: Long)

class Due(val service: Service, val text: String, val level: Level)

/** The service log of one car, in one file. Only the owner changes it. */
class ServiceLog(private val file: File) {
    var services: List<Service> = emptyList()
        private set
    var odometer: Odometer? = null
        private set

    /** The file is there but cannot be read. Nothing is written over it then. */
    var damaged = false
        private set

    init {
        if (file.exists()) try {
            val all = JSONObject(file.readText())
            services = all.getJSONArray("services").let { list ->
                List(list.length()) { i ->
                    val one = list.getJSONObject(i)
                    fun number(name: String) = if (one.isNull(name)) null else one.getDouble(name)
                    Service(one.getString("name"), number("doneMiles"), number("doneMillis")?.toLong(), number("everyMiles"), number("everyMonths")?.toInt())
                }
            }
            odometer = all.optJSONObject("odometer")?.let { Odometer(it.getDouble("miles"), it.getLong("atMillis")) }
        } catch (e: JSONException) {
            damaged = true
        } catch (e: IOException) {
            damaged = true
        }
    }

    /** False when it could not be saved. Then nothing has changed. */
    fun save(services: List<Service> = this.services, odometer: Odometer? = this.odometer): Boolean {
        if (damaged) return false
        val list = JSONArray()
        for (one in services) {
            list.put(
                JSONObject().put("name", one.name).put("doneMiles", one.doneMiles ?: JSONObject.NULL).put("doneMillis", one.doneMillis ?: JSONObject.NULL)
                    .put("everyMiles", one.everyMiles ?: JSONObject.NULL).put("everyMonths", one.everyMonths ?: JSONObject.NULL),
            )
        }
        val all = JSONObject().put("services", list)
        odometer?.let { all.put("odometer", JSONObject().put("miles", it.miles).put("atMillis", it.atMillis)) }
        val next = File(file.path + ".tmp")
        try {
            next.writeText(all.toString(1))
            if (!next.renameTo(file) && !(file.delete() && next.renameTo(file))) return false
        } catch (e: IOException) {
            return false
        }
        this.services = services
        this.odometer = odometer
        return true
    }
}

class Mileage(val miles: Double, val source: String)

/** The newest of what the owner typed and what the car told, plus the recorded trips since. Null when neither is known. */
fun mileageOf(typed: Odometer?, trips: List<TripSummary>): Mileage? {
    val told = trips.filter { it.odometerKm != null && it.startMillis != null }.maxByOrNull { it.startMillis!! }
    if (told != null && (typed == null || told.startMillis!! > typed.atMillis)) return Mileage(told.odometerKm!! / KM_PER_MILE, "read from the car*")
    if (typed == null) return null
    val since = trips.filter { (it.startMillis ?: 0) > typed.atMillis }.sumOf { it.km } / KM_PER_MILE
    return Mileage(typed.miles + since, if (since < 1) "as you entered it" else "as you entered it, plus the recorded trips since")
}

/** When [service] is due next, by distance or by date, whichever comes first. */
fun dueOf(service: Service, miles: Double?, now: Long): Due {
    val left = if (service.everyMiles != null && service.doneMiles != null && miles != null) service.doneMiles + service.everyMiles - miles else null
    val date = if (service.everyMonths != null && service.doneMillis != null) Calendar.getInstance().run {
        timeInMillis = service.doneMillis
        add(Calendar.MONTH, service.everyMonths)
        timeInMillis
    } else null
    val days = date?.let { Math.floorDiv(it - now, 24L * 3600 * 1000) }
    val ahead = listOfNotNull(left?.let { "in about ${Units.ofMiles(it)}" }, days?.let { "in $it days" })
    val over = listOfNotNull(left?.takeIf { it < 0 }?.let { Units.ofMiles(-it) }, days?.takeIf { it < 0 }?.let { "${-it} days" })
    val past = (left != null && left < 0) || (days != null && days < 0)
    val soon = (left != null && left < SOON_MILES) || (date != null && date - now < SOON_MS)
    val text = when {
        past -> "Past due by ${over.joinToString(" and ")}"
        ahead.isNotEmpty() -> "Due ${ahead.joinToString(" or ")}"
        service.everyMiles == null && service.everyMonths == null -> "No interval entered."
        service.doneMiles == null && service.doneMillis == null -> "Not known when it was last done."
        else -> "Enter the odometer to see when it is due."
    }
    return Due(service, text, if (past) Level.OVER else if (soon) Level.WATCH else Level.NONE)
}

/** How much of the interval is gone, by distance or by time, whichever is further. Null when neither is known. */
fun usedOf(service: Service, miles: Double?, now: Long): Float? = listOfNotNull(
    if (service.everyMiles != null && service.doneMiles != null && miles != null) (miles - service.doneMiles) / service.everyMiles else null,
    if (service.everyMonths != null && service.doneMillis != null) (now - service.doneMillis) / (service.everyMonths * 30.44 * 24 * 3600 * 1000) else null,
).maxOrNull()?.toFloat()?.coerceAtLeast(0f)

fun whole(value: Double): String = String.format(java.util.Locale.US, "%,.0f", value)
