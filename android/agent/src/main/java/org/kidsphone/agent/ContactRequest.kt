package org.kidsphone.agent

import android.content.Context
import android.content.pm.PackageManager
import org.kidsphone.TextingMode
import android.os.SystemClock
import java.time.Duration
import java.time.ZonedDateTime
import org.json.JSONObject

internal fun Context.supportsTextingModes()=runCatching {
    packageManager.getApplicationInfo("org.kidsphone.launcher",PackageManager.GET_META_DATA)
        .metaData?.getBoolean("org.kidsphone.textingModes")==true
}.getOrDefault(false)

internal fun JSONObject.textingMode()=TextingMode.fromWire(opt("texting"))

internal val internationalNumber=Regex("""\+[1-9][0-9]{7,14}""")
internal fun JSONObject.contactRule()=optJSONObject("requests")?.optJSONObject("contact")
    ?.takeIf { textingMode().send && it.opt("enabled")==true }

internal data class ContactState(val id:String,val number:String,val deadline:Long,val granted:Boolean)

internal fun Context.contactState():ContactState? {
    val saved=currentRequest("contactState") ?: return null
    val deadline=saved.getLong("deadline")
    val p=policy()
    if(p.contactRule()==null || saved.getLong("revision")!=p.getLong("revision")) return null
    return ContactState(saved.getString("id"),saved.getString("number"),deadline,saved.getBoolean("granted"))
}

// A temporary approval never enters the durable list or inherits its history.
// Use a separate range above all server epochs, keyed to this phone's random request.
@Synchronized internal fun Context.smsPeriods(resolved:JSONObject=policy()):JSONObject {
    // Older launchers interpret every readable period as permission to send.
    val mode=resolved.textingMode()
    if(!mode.read || (!mode.send && !supportsTextingModes()))return JSONObject()
    val result=JSONObject(prefs().getString("periods","{}")!!)
    resolved.optJSONObject("contactAudience")?.let { audience ->
        for(number in result.keys().asSequence().toList()) if(audience.opt(number)!=true)result.remove(number)
        return result
    }
    val state=contactState()?.takeIf { it.granted } ?: return result
    if(!result.has(state.number)) result.put(state.number,(1L shl 52) or state.id.take(13).toLong(16))
    return result
}

internal fun Context.askForContact(number:String):String = synchronized(transportLock) {
    check(!active() && policy().textingMode().send)
    require(internationalNumber.matches(number))
    val state=contactState()
    if(state!=null) {
        require(state.number==number)
        if(state.granted) return "Contact approved"
        return sync(contact=state.id)
    }
    if(smsPeriods().has(number)) return "Already approved for texting"
    val p=policy()
    val expires=requireNotNull(p.contactRule()).getInt("expires")
    require(expires in 1..1440 && boot()>=0)
    val start=SystemClock.elapsedRealtime()
    val now=ZonedDateTime.now()
    val end=start+Duration.between(now,now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).toMillis()
    val id=randomHex(16)
    val saved=JSONObject().put("id",id).put("number",number).put("revision",p.getLong("revision"))
        .put("boot",boot()).put("day",now.toLocalDate().toString()).put("zone",now.zone.id)
        .put("end",end).put("granted",false).put("deadline",minOf(end,start+expires*60000L))
    writeRequest("contactState",saved)
    sync(contact=id)
}

internal fun Context.updateContact(data:JSONObject,started:Long) {
    val raw=prefs().getString("contactState",null) ?: return
    val state=contactState()
    val grant=data.optJSONObject("contactGrant")
    if(grant==null && state?.granted==false) return
    val p=policy()
    val now=data.optLong("serverTime")
    val minutes=grant?.optInt("minutes") ?: 0
    val seconds=(grant?.optLong("until") ?: 0)-now
    val cap=p.contactRule()?.optInt("minutes") ?: 0
    if(state==null || grant==null || grant.optString("id")!=state.id || grant.optString("number")!=state.number ||
        grant.optLong("revision")!=p.optLong("revision") || now<=0 || minutes !in 1..minOf(cap,60) ||
        seconds !in 1..minutes*60L) {
        writeRequest("contactState",null,raw)
        return
    }
    val saved=JSONObject(raw)
    val limit=if(state.granted) state.deadline else saved.getLong("end")
    saved.put("granted",true).put("deadline",minOf(limit,started+seconds*1000L))
    writeRequest("contactState",saved,raw)
}
