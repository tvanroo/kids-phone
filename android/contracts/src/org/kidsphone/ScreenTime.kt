package org.kidsphone

enum class Use { RESUME, PAUSE, SCREEN_OFF, SCREEN_ON, LOCK, UNLOCK, RESTART }

data class UseEvent(val at:Long, val kind:Use, val pkg:String="")

/** Closed wall-clock pairs plus the last session, bounded by its actual or scheduled end. */
fun parentWindows(saved:LongArray,start:Long,minutes:Int,elapsed:Long,origin:Long):LongArray {
    if(saved.size%2!=0 || saved.size>512 || elapsed<0 || origin<=0)return longArrayOf()
    val now=origin+elapsed
    val pairs=mutableListOf<Long>()
    fun append(from:Long,to:Long) {
        if(to<=now-2*86400000L || to<=from)return
        if(pairs.isNotEmpty() && from==pairs.last())pairs[pairs.lastIndex]=to
        else { pairs.add(from);pairs.add(to) }
    }
    for(i in saved.indices step 2) {
        val from=saved[i]
        val to=saved[i+1]
        if(from<0 || to<=from || to>now || (i>0 && from<saved[i-1]))return longArrayOf()
        append(from,to)
    }
    if(minutes in 1..1440 && start in 0..elapsed) {
        val from=origin+start
        if(pairs.isEmpty() || from>=pairs.last())append(from,minOf(now,from+minutes*60000L))
    }
    return pairs.takeLast(512).toLongArray()
}

/** Carry closed history only. An interrupted unlock never earns its unused duration. */
fun priorBootWindows(saved:LongArray,start:Long,minutes:Int,origin:Long,wall:Long,
                     elapsed:Long,closed:Boolean):LongArray {
    val bootWall=wall-elapsed
    if(elapsed<0 || origin<=0 || bootWall<=origin || start !in 0..(bootWall-origin))
        return longArrayOf()
    if(saved.isNotEmpty() && saved.last()>origin+start)return longArrayOf()
    val confirmed=if(closed && minutes in 1..1440 && minutes*60000L<=bootWall-origin-start)
        minutes else 0
    return parentWindows(saved,start,confirmed,wall-origin,origin)
}

/** Reconstruct one foreground timeline, counting at most one app at any instant. */
fun foregroundMillis(start:Long, end:Long, apps:Set<String>, events:Sequence<UseEvent>,
                     parentUsage:LongArray=longArrayOf()):Map<String,Long> {
    require(end>=start)
    val totals=mutableMapOf<String,Long>()
    var window=0
    var previous=start
    var active:String?=null
    var screen=true
    var unlocked=true
    fun advance(at:Long) {
        val next=at.coerceIn(previous,end)
        val pkg=active
        if(screen && unlocked && pkg!=null && pkg in apps) {
            var duration=next-previous
            while(window+1<parentUsage.size && parentUsage[window]<next) {
                val until=parentUsage[window+1]
                duration-=(minOf(next,until)-maxOf(previous,parentUsage[window])).coerceAtLeast(0)
                if(until>next)break
                window+=2
            }
            totals[pkg]=totals.getOrDefault(pkg,0L)+duration.coerceAtLeast(0)
        }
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

/** Android may return all, some or none of the preceding boot's events. */
fun measuredUsage(full:Long,current:Long,prior:Long,last:Long):Long =
    maxOf(full,prior+current,last)
