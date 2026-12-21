package org.kidsphone

import android.app.AppOpsManager
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import java.time.LocalTime
import java.time.ZonedDateTime
import org.json.JSONObject

@Suppress("DEPRECATION")
fun Context.hasBudgetAccess() = getSystemService(AppOpsManager::class.java)
    .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(),packageName) ==
    AppOpsManager.MODE_ALLOWED

fun JSONObject.permitsApp(pkg:String):Boolean = opt("localPause")!="*" && opt("localPause")!=pkg && when(optJSONObject("apps")?.optString(pkg)) {
    "allow" -> true
    "ask" -> opt("localApp")==pkg && optJSONObject("requests")?.optJSONObject("app")?.opt("enabled")==true
    else -> false
}

/** Daily quotas are deferred. Keep app permissions and scheduled restrictions independent of usage access. */
fun JSONObject.availableApps(now:ZonedDateTime,school:Boolean):Set<String> {
    val rules=optJSONObject("apps") ?: return emptySet()
    if(school || schedulePause(now)!=null)return emptySet()
    return rules.keys().asSequence().filter { permitsApp(it) }.toSet()
}

private val packageId=Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+""")

internal fun validOptionalPackage(pkg:String)=pkg.length<=255 && !pkg.startsWith("org.kidsphone.") && packageId.matches(pkg)

/** Missing overrides inherit the default. Explicit zero keeps the shared limit only. */
fun JSONObject.appMinutes():Map<String,Int> {
    if(!has("appMinutes")) return emptyMap()
    val overrides=getJSONObject("appMinutes")
    require(overrides.length()<=200)
    return overrides.keys().asSequence().associateWith { pkg ->
        require(validOptionalPackage(pkg))
        val minutes=overrides.get(pkg)
        require(minutes is Int && minutes in 0..1440)
        minutes
    }
}

@Synchronized fun Context.budgetSeconds(p:JSONObject, now:ZonedDateTime, school:Boolean, parentUsage:LongArray=longArrayOf(),
    checkpoint:Boolean=false, inherited:String?=null):Map<String,Long> {
    val rules=p.optJSONObject("apps") ?: return emptyMap()
    val apps=rules.keys().asSequence().filter { rules.optString(it) in setOf("allow","ask") }.toSet()
    if(apps.isEmpty() || !hasBudgetAccess())return emptyMap()
    if(school || p.schedulePause(now)!=null)return apps.associateWith { 0L }
    val day=if(now.dayOfWeek.value>=6)"weekend" else "weekday"
    val overrides=p.appMinutes()
    val budget=Budget(p.getInt(day),p.getInt("individual"),LocalTime.parse(p.getString(day+"Start")),
        LocalTime.parse(p.getString("end")))
    val start=now.toLocalDate().atStartOfDay(now.zone).toInstant().toEpochMilli()
    val end=now.toInstant().toEpochMilli()
    val history=getSystemService(UsageStatsManager::class.java).queryEvents(start-86400000L,end)
        ?: return emptyMap()
    val events=sequence {
        val e=Event()
        while(history.hasNextEvent()){
            if(!history.getNextEvent(e))break
            val kind=when(e.eventType) {
                Event.ACTIVITY_RESUMED -> Use.RESUME
                Event.ACTIVITY_PAUSED -> Use.PAUSE
                Event.SCREEN_INTERACTIVE -> Use.SCREEN_ON
                Event.SCREEN_NON_INTERACTIVE -> Use.SCREEN_OFF
                Event.KEYGUARD_SHOWN -> Use.LOCK
                Event.KEYGUARD_HIDDEN -> Use.UNLOCK
                Event.DEVICE_SHUTDOWN,Event.DEVICE_STARTUP -> Use.RESTART
                else -> continue
            }
            yield(UseEvent(e.timeStamp,kind,e.packageName.orEmpty()))
        }
    }
    val times=if(checkpoint) {
        val bootWall=System.currentTimeMillis()-android.os.SystemClock.elapsedRealtime()
        val ledger=UsageCheckpoint(this,start,inherited)
        val recent=if(bootWall>start && ledger.hasPrior(apps))mutableListOf<UseEvent>() else null
        val full=foregroundMillis(start,end,apps,events.onEach {
            if(it.at>=bootWall)recent?.add(it)
        },parentUsage)
        val current=if(recent==null)full else
            foregroundMillis(bootWall.coerceAtMost(end),end,apps,recent.asSequence(),parentUsage)
        ledger.combine(apps,full,current)
    } else foregroundMillis(start,end,apps,events,parentUsage)
    val shared=times.values.sum()/1000
    // Expired ask-only apps still consume their share of today's budget.
    return apps.filter { p.permitsApp(it) }.associateWith { pkg ->
        budget.forPackage(pkg,overrides).remaining(now.toLocalTime(),shared,times.getOrDefault(pkg,0L)/1000,
            bonus=p.optInt("extraMinutes",0),school=school,exception=p.optString("localException"))
    }
}
