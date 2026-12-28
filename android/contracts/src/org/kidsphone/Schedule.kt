package org.kidsphone

import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

private val CLOCK_12H: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
private val CLOCK_24H: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

fun formatPolicyClock(time: LocalTime, timeFormat: String?): String =
    if (timeFormat == "12h") time.format(CLOCK_12H) else time.format(CLOCK_24H)

/** Half-open local intervals. The same rule applies to both occurrences of a repeated hour. */
data class ScheduleBreak(val days:Set<Int>, val start:LocalTime, val end:LocalTime) {
    init {
        require(days.isNotEmpty() && days.all { it in 1..7 } && start < end)
    }
    fun includes(at:ZonedDateTime) = at.dayOfWeek.value in days &&
        at.toLocalTime() >= start && at.toLocalTime() < end
}

fun JSONObject.scheduleBreaks():List<ScheduleBreak> {
    if (!has("breaks")) return emptyList()
    val values=getJSONArray("breaks")
    require(values.length()<=14)
    val result=mutableListOf<ScheduleBreak>()
    val format=Regex("[0-9]{2}:[0-9]{2}")
    for (i in 0 until values.length()) {
        val item=values.getJSONObject(i)
        require(item.length()==3)
        val days=item.getJSONArray("days")
        require(days.length() in 1..7)
        val selected=List(days.length()) { days.get(it) as Int }
        require(selected.zipWithNext().all { (a,b) -> a<b })
        fun time(key:String):LocalTime {
            val raw=item.get(key) as String
            require(format.matches(raw))
            return LocalTime.parse(raw)
        }
        val entry=ScheduleBreak(selected.toSet(),time("start"),time("end"))
        require(result.none { it.start < entry.end && entry.start < it.end &&
            it.days.any(entry.days::contains) })
        result.add(entry)
    }
    return result
}

data class Pause(val scope:String,val label:String,val end:LocalTime?)

fun JSONObject.pauses(now:ZonedDateTime):List<Pause> = buildList {
    val time=now.toLocalTime()
    val fmt=optString("timeFormat","")
    val start=LocalTime.parse(getString(if(now.dayOfWeek.value>=6)"weekendStart" else "weekdayStart"))
    val end=LocalTime.parse(getString("end"))
    if(time<start) add(Pause("early","Available from ${formatPolicyClock(start, fmt)}",start))
    if(time>=end) add(Pause("late","Bedtime",null))
    scheduleBreaks().forEachIndexed { i,rule ->
        if(rule.includes(now)) add(Pause("break:$i","Scheduled break until ${formatPolicyClock(rule.end, fmt)}",rule.end))
    }
}

fun JSONObject.schedulePause(now:ZonedDateTime):String? =
    pauses(now).firstOrNull { it.scope!=optString("localException") }?.label

/** Also wake at midnight or a clock transition, even when the local boundary is skipped. */
fun nextLocalCheckMillis(now:ZonedDateTime, times:List<LocalTime>):Long {
    val instant=now.toInstant()
    val date=now.toLocalDate()
    val zone=now.zone
    val rules=zone.rules
    var next=date.plusDays(1).atStartOfDay(zone).toInstant()
    rules.nextTransition(instant)?.instant?.let { if(it<next) next=it }
    for(time in times) {
        val local=date.atTime(time)
        for(offset in rules.getValidOffsets(local)) {
            val at=local.toInstant(offset)
            if(at>instant && at<next) next=at
        }
    }
    return Duration.between(instant,next).toMillis().coerceAtLeast(1)
}

/** A sleeping phone only needs a wake-up for possible withdrawals of access. */
fun nextScheduleCheckMillis(policy:JSONObject, now:ZonedDateTime, closingOnly:Boolean=false):Long {
    val day=now.dayOfWeek.value
    val start=if(day>=6)"weekendStart" else "weekdayStart"
    val times=mutableListOf(LocalTime.parse(policy.getString("end")))
    if(!closingOnly)times.add(LocalTime.parse(policy.getString(start)))
    policy.scheduleBreaks().filter { day in it.days }.forEach {
        times.add(it.start)
        if(!closingOnly)times.add(it.end)
    }
    policy.optJSONObject("school")?.takeIf { day<=5 && it.optString("zone").isNotEmpty() }?.let {
        times.add(LocalTime.parse(it.getString("start")))
        if(!closingOnly)times.add(LocalTime.parse(it.getString("end")))
    }
    policy.optJSONArray("weeklyPolicyBoundaries")?.let { arr ->
        for (i in 0 until arr.length()) {
            runCatching { LocalTime.parse(arr.optString(i)) }.getOrNull()?.let { times.add(it) }
        }
    }
    return nextLocalCheckMillis(now,times)
}
