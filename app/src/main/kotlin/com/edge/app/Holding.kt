package com.edge.app

/** What belongs together on the Drive page and gets old together. */
enum class Part(internal val told: (DriveView) -> Boolean, internal val from: DriveView.(DriveView) -> DriveView) {
    COOLANT({ it.coolant.value != null }, { copy(coolant = it.coolant, coolantLevel = maxOf(coolantLevel, it.coolantLevel), coolantUsual = it.coolantUsual) }),
    TRANS({ it.trans.value != null }, { copy(trans = it.trans, transLevel = maxOf(transLevel, it.transLevel), transUsual = it.transUsual) }),
    OIL({ it.oil.value != null }, { copy(oil = it.oil, oilEstimated = it.oilEstimated, oilTold = it.oilTold) }),
    WARMTH({ it.warmth != null }, { copy(warmth = it.warmth) }),
    BOOST({ it.boost != null }, { copy(boost = it.boost, boostAtTurbo = it.boostAtTurbo) }),
    BOOST_ASKED({ it.boostTarget != null }, { copy(boostTarget = it.boostTarget, boostSeconds = it.boostSeconds) }),
    BOOST_MARKS({ it.boostMost != null }, { copy(boostMost = it.boostMost) }),
    TRIM({ it.trimTotal != null }, { copy(trimShort = it.trimShort, trimLong = it.trimLong, trimLongRange = trimLongRange ?: it.trimLongRange, trimLevel = maxOf(trimLevel, it.trimLevel), trimWarmsUp = trimWarmsUp || it.trimWarmsUp) }),
    TRIM_2({ it.trimBank2 != null }, { copy(trimBank2 = it.trimBank2) }),
    VOLTS({ it.volts != null }, { copy(volts = it.volts, voltsFine = it.voltsFine, voltsLevel = maxOf(voltsLevel, it.voltsLevel)) }),
    RAIL({ it.rail.value != null }, { copy(rail = it.rail) }),
    RAIL_ASKED({ it.railTarget.value != null }, { copy(railTarget = it.railTarget) }),
    SLIP({ it.slip.value != null }, { copy(slip = it.slip, slipTarget = it.slipTarget, converterOpen = it.converterOpen, slipLevel = maxOf(slipLevel, it.slipLevel)) }),
    MISFIRES({ it.misfires.value != null }, { copy(misfires = it.misfires) }),
    CYLINDERS({ view -> view.misfiresBy.any { it != null } }, { copy(misfiresBy = it.misfiresBy, misfireLevels = it.misfireLevels) }),
    INTAKE({ it.intake != null }, { copy(intake = it.intake) }),
    OUTSIDE({ it.outside != null }, { copy(outside = it.outside) }),
    RPM({ it.rpm != null }, { copy(rpm = it.rpm, engineRunning = it.engineRunning) }),
    LOAD({ it.load != null }, { copy(load = it.load) }),
    SPARK({ it.spark != null }, { copy(spark = it.spark) }),
    SPEED({ it.speed != null }, { copy(speed = it.speed) }),
    CHARGE({ it.charge != null }, { copy(charge = it.charge) }),
    RING({ view -> view.past.any { it != null } }, { copy(past = it.past) }),
}

/**
 * Keeps the last number of everything on the Drive page until a newer one comes, so that no dial goes blank on a drive: the owner's wish of
 * 2026-12-27. What was not heard of for [OLD_S] is in [DriveView.old] and drawn in gray. Outside a recording, such as while the adapter
 * connects again, everything stays for [STAYS_S] and is gray. Only for the screen: the recording, the graphs and the health page get
 * what was really read.
 */
internal class Holding {
    private val last = HashMap<Part, Pair<Double, DriveView>>()
    private var shownAt = 0.0

    fun show(read: DriveView, recording: Boolean, now: Double): DriveView {
        // Nobody looked for long: that was another drive.
        if (now - shownAt > STAYS_S || now < shownAt) last.clear()
        shownAt = now
        var view = read
        val old = HashSet<Part>(read.old)
        for (part in Part.entries) {
            if (part.told(read)) { if (recording) last[part] = now to read; continue } // The battery of a waiting adapter is not kept.
            val (at, before) = last[part] ?: continue
            // The clock of a demo that starts again.
            if (now < at || !recording && now - at > STAYS_S) { last.remove(part); continue }
            view = part.from(view, before)
            if (!recording || now - at > OLD_S) old.add(part)
        }
        return if (old.isEmpty()) view else view.copy(old = old)
    }

    companion object {
        const val OLD_S = 10.0
        const val STAYS_S = 120.0
    }
}
