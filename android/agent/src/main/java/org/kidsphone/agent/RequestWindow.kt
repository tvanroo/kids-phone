package org.kidsphone.agent

import android.content.Context
import android.os.SystemClock
import java.time.ZonedDateTime
import org.json.JSONObject
import org.kidsphone.pauses

private val requestLock=Any()

internal fun Context.canTimeGrants() =
    !prefs().getBoolean("managedKiosk",false) || KioskSupervisor(this).exactAccess()

internal fun Context.closeKioskRequests() {
    synchronized(requestLock) {
        check(prefs().edit().remove("scheduleState").remove("appState").commit())
    }
}

// A late response or clock check must never overwrite a newer request or revive a closed one.
internal fun Context.writeRequest(key:String,value:JSONObject?,expected:String?=null) {
    synchronized(requestLock) {
        val store=prefs()
        if(expected!=null && store.getString(key,null)!=expected) return
        val edit=store.edit()
        if(value==null) edit.remove(key) else edit.putString(key,value.toString())
        check(edit.commit())
    }
}

internal fun Context.currentRequest(key:String,now:ZonedDateTime=ZonedDateTime.now(),
                                    schedule:JSONObject?=null):JSONObject? {
    val raw=prefs().getString(key,null) ?: return null
    if((key=="scheduleState" || key=="appState") && !canTimeGrants()) {
        closeKioskRequests()
        return null
    }
    val saved=JSONObject(raw)
    val currentBoot=boot()
    val inWindow=if(key=="scheduleState") {
        saved.getString("day")==now.dayKey() && (schedule==null ||
            saved.getLong("revision")!=schedule.optLong("revision") ||
            schedule.pauses(now).any { it.scope==saved.getString("scope") })
    } else {
        saved.getString("day")==now.toLocalDate().toString() && saved.getString("zone")==now.zone.id
    }
    if(currentBoot>=0 && saved.getInt("boot")==currentBoot && inWindow &&
        SystemClock.elapsedRealtime()<saved.getLong("deadline")) return saved
    writeRequest(key,null,raw)
    return null
}

// Ordinary installs also need to observe transitions while the launcher is closed.
internal fun Context.expireRequests() {
    runCatching { currentRequest("appState") }
    runCatching { currentRequest("contactState") }
    runCatching { scheduleState() }
}
