package org.kidsphone

import java.time.LocalTime

/** Omitted on legacy profiles. Explicit null and unknown values close child messaging. */
enum class TextingMode(val read:Boolean, val send:Boolean) {
    APPROVED(true,true), RECEIVE(true,false), OFF(false,false);

    companion object {
        fun fromWire(value:Any?):TextingMode = when {
            value === null || value == "approved" -> APPROVED
            value == "receive" -> RECEIVE
            else -> OFF
        }
    }
}

/** An approval period survives changes to unrelated fields and overlapping lists. */
fun approvalPeriods(old: Map<String,Long>, allowed: Set<String>, revision: Long) =
    allowed.associateWith { old[it] ?: revision }

fun visible(parent: Boolean, approvedAtReceipt: Long, current: Long) =
    parent || (current > 0 && approvedAtReceipt == current)

fun parentActive(start: Long, now: Long, minutes: Int, boot: Int, currentBoot: Int): Boolean =
    boot >= 0 && boot == currentBoot && minutes in 1..1440 && now >= start &&
        now - start < minutes * 60000L

data class Budget(val daily:Int, val individual:Int, val start:LocalTime, val end:LocalTime) {
    fun forPackage(pkg:String, minutes:Map<String,Int>):Budget =
        minutes[pkg]?.let { copy(individual=it) } ?: this

    fun remaining(now:LocalTime, sharedSeconds:Long, appSeconds:Long, bonus:Int=0, school:Boolean=false, exception:String=""):Long {
        if (school || (now < start && exception!="early") || (now >= end && exception!="late")) return 0
        val app = if (individual==0) Long.MAX_VALUE else individual*60L-appSeconds
        return minOf((daily+bonus)*60L-sharedSeconds,app).coerceAtLeast(0)
    }
}
