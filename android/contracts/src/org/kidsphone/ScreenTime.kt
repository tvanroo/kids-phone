package org.kidsphone

enum class Use { RESUME, PAUSE, SCREEN_OFF, SCREEN_ON, LOCK, UNLOCK, RESTART }

data class UseEvent(val at:Long, val kind:Use, val pkg:String="")

/** Reconstruct one foreground timeline, counting at most one app at any instant. */
fun foregroundMillis(start:Long, end:Long, apps:Set<String>, events:Sequence<UseEvent>):Map<String,Long> {
    require(end>=start)
    val totals=mutableMapOf<String,Long>()
    var previous=start
    var active:String?=null
    var screen=true
    var unlocked=true
    fun advance(at:Long) {
        val next=at.coerceIn(previous,end)
        val pkg=active
        if(screen && unlocked && pkg!=null && pkg in apps)
            totals[pkg]=totals.getOrDefault(pkg,0L)+(next-previous)
        previous=next
    }
    for(event in events) {
        if(event.at>end) break
        advance(event.at)
        when(event.kind) {
            Use.RESUME -> active=event.pkg
            Use.PAUSE -> if(active==event.pkg) active=null
            Use.SCREEN_OFF -> screen=false
            Use.SCREEN_ON -> screen=true
            Use.LOCK -> unlocked=false
            Use.UNLOCK -> unlocked=true
            Use.RESTART -> { active=null; screen=true; unlocked=true }
        }
    }
    advance(end)
    return totals
}

/** A stale or ambiguous fix never adds a restriction to the ordinary schedule. */
fun insideZone(distanceMeters:Double, accuracyMeters:Double, radiusMeters:Double, ageMillis:Long,
               maxMinutes:Int):Boolean =
    maxMinutes in 1..1440 && ageMillis in 0..(maxMinutes*60000L) &&
    distanceMeters.isFinite() && distanceMeters>=0 && accuracyMeters.isFinite() &&
    accuracyMeters>0 && radiusMeters.isFinite() && distanceMeters+accuracyMeters<=radiusMeters
