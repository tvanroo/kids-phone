package org.kidsphone.agent

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject

internal data class PlatformGrant(
    val id:String, val version:Long, val agentSha256:String, val launcherSha256:String,
    val signer:String, val revision:Long, val until:Long
)

private val sha256=Regex("[a-f0-9]{64}")
private fun JSONObject.integer(field:String):Long {
    val value=get(field)
    require(value is Int || value is Long)
    return (value as Number).toLong()
}

private fun parseGrant(raw:JSONObject,policy:JSONObject):PlatformGrant {
    val g=PlatformGrant(raw.get("id") as String,raw.integer("version"),
        raw.get("agentSha256") as String,raw.get("launcherSha256") as String,
        raw.get("signer") as String,raw.integer("revision"),raw.integer("until"))
    require(g.id.matches(Regex("[a-f0-9]{32}")) && g.revision==policy.getLong("revision"))
    require(g.version in 1L..2100000000L && g.agentSha256!=g.launcherSha256)
    require(listOf(g.agentSha256,g.launcherSha256,g.signer).all { sha256.matches(it) })
    return g
}

internal fun Context.updatePlatformApproval(data:JSONObject,started:Long) {
    val p=prefs()
    val edit=p.edit().remove("platformApproval")
    val raw=data.optJSONObject("platformApproval")
    if(raw!=null && !data.has("apkApproval")) {
        val deadline=runCatching {
            val g=parseGrant(raw,policy())
            val server=data.integer("serverTime")
            require(server>0 && g.until>server && g.until-server<=900L)
            require(g.id!=p.getString("submittedPlatform",null))
            val bootId=boot()
            require(bootId>=0)
            val limit=started+(g.until-server)*1000L
            val end=if(p.getString("platformId",null)==g.id) {
                require(p.getInt("platformBoot",-1)==bootId)
                minOf(limit,p.getLong("platformEnd",0))
            } else limit
            require(end>SystemClock.elapsedRealtime())
            Triple(g.id,end,bootId)
        }.getOrNull()
        if(deadline!=null) {
            edit.putString("platformApproval",raw.toString()).putString("platformId",deadline.first)
                .putLong("platformEnd",deadline.second).putInt("platformBoot",deadline.third)
        }
    }
    check(edit.commit())
}

internal fun Context.platformApproval():PlatformGrant? = runCatching {
    val p=prefs()
    val raw=p.getString("platformApproval",null) ?: return null
    check(active() && boot()>=0 && p.getInt("platformBoot",-1)==boot() &&
        SystemClock.elapsedRealtime()<p.getLong("platformEnd",0))
    parseGrant(JSONObject(raw),policy()).also {
        check(it.id==p.getString("platformId",null) && it.id!=p.getString("submittedPlatform",null))
    }
}.getOrNull()

internal fun Context.consumePlatformApproval(grant:PlatformGrant,sessionStart:Long):Boolean =
    synchronized(transportLock) {
        fun valid()=prefs().getLong("start",-1)==sessionStart && platformApproval()==grant
        valid() && claimPlatform(grant.id) && valid() &&
            prefs().edit().putString("submittedPlatform",grant.id).remove("platformApproval").commit()
    }
