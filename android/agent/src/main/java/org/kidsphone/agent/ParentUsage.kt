package org.kidsphone.agent

import android.content.Context
import android.os.SystemClock
import org.kidsphone.parentWindows

// Only the agent writes these parent intervals. Never accept them from a policy.
internal fun Context.parentUsage(
    elapsed:Long=SystemClock.elapsedRealtime(),wall:Long=System.currentTimeMillis(),bootId:Int=boot()
):LongArray {
    val p=prefs()
    if(bootId<0 || p.getInt("boot",-1)!=bootId)return longArrayOf()
    val origin=p.getLong("usageOrigin",0)
    if(origin<=0 || wall-elapsed !in (origin-2000)..(origin+2000))return longArrayOf()
    val saved=p.getString("parentUsage","").orEmpty()
    val pairs=if(saved.isEmpty())longArrayOf() else runCatching {
        saved.split(',').map { it.toLong() }.toLongArray()
    }.getOrElse { return longArrayOf() }
    return parentWindows(pairs,p.getLong("start",0),p.getInt("minutes",0),elapsed,origin)
}
