package org.kidsphone.agent

import android.content.Context
import android.os.SystemClock
import org.kidsphone.parentWindows
import org.kidsphone.priorBootWindows

// Only the agent writes these parent intervals. Never accept them from a policy.
internal fun Context.parentUsage(
    elapsed:Long=SystemClock.elapsedRealtime(),wall:Long=System.currentTimeMillis(),bootId:Int=boot()
):LongArray {
    val p=prefs()
    val recordedBoot=p.getInt("boot",-1)
    if(recordedBoot<0 || bootId<recordedBoot)return longArrayOf()
    val origin=p.getLong("usageOrigin",0)
    if(origin<=0)return longArrayOf()
    val saved=p.getString("parentUsage","").orEmpty()
    val pairs=if(saved.isEmpty())longArrayOf() else runCatching {
        saved.split(',').map { it.toLong() }.toLongArray()
    }.getOrElse { return longArrayOf() }
    val start=p.getLong("start",0)
    val minutes=p.getInt("minutes",0)
    if(recordedBoot<bootId) {
        return priorBootWindows(pairs,start,minutes,origin,wall,elapsed,
            p.getLong("usageClosed",-1)==start)
    }
    if(wall-elapsed !in (origin-2000)..(origin+2000))return longArrayOf()
    return parentWindows(pairs,start,minutes,elapsed,origin)
}
