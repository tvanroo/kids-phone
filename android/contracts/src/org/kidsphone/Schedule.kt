package org.kidsphone

import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import org.json.JSONObject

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

fun JSONObject.schedulePause(now:ZonedDateTime):String? {
    val time=now.toLocalTime()
    val start=LocalTime.parse(getString(if(now.dayOfWeek.value>=6)"weekendStart" else "weekdayStart"))
    val end=LocalTime.parse(getString("end"))
    if(time<start) return "Available from $start"
    if(time>=end) return "Bedtime"
    return scheduleBreaks().firstOrNull { it.includes(now) }?.let { "Scheduled break until ${it.end}" }
}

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

fun nextScheduleCheckMillis(policy:JSONObject, now:ZonedDateTime):Long {
    val day=now.dayOfWeek.value
    val start=if(day>=6)"weekendStart" else "weekdayStart"
    val times=mutableListOf(LocalTime.parse(policy.getString(start)),LocalTime.parse(policy.getString("end")))
    policy.scheduleBreaks().filter { day in it.days }.forEach {
        times.add(it.start)
        times.add(it.end)
    }
    policy.optJSONObject("school")?.takeIf { day<=5 && it.optString("zone").isNotEmpty() }?.let {
        times.add(LocalTime.parse(it.getString("start")))
        times.add(LocalTime.parse(it.getString("end")))
    }
    return nextLocalCheckMillis(now,times)
}
