package org.kidsphone.agent

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import org.json.JSONObject
import org.kidsphone.validOptionalPackage

internal data class AppPause(val id:String,val pkg:String,val deadline:Long) {
    fun covers(name:String)=pkg=="*" || pkg==name
}

private val pauseLock=Any()
private const val KEY="automationPause"

// During a boot only elapsed time counts. Rebase once after a restart using the
// phone's original wall deadline, never more than the remaining duration saved.
internal fun rebasedPauseDeadline(saved:JSONObject,boot:Int,elapsed:Long,wall:Long):Long {
    if(saved.getLong("deadline")==0L)return 0L
    if(saved.getInt("boot")==boot)return saved.getLong("deadline")
    return minOf(saved.getLong("bound"),elapsed+(saved.getLong("wallUntil")-wall)).coerceAtLeast(0L)
}

private fun Context.loadPause():JSONObject? {
    val saved=JSONObject(prefs().getString(KEY,null) ?: return null)
    val boot=boot()
    if(saved.getInt("boot")!=boot) {
        val elapsed=SystemClock.elapsedRealtime()
        val deadline=rebasedPauseDeadline(saved,boot,elapsed,System.currentTimeMillis())
        val left=(deadline-elapsed).coerceAtLeast(0L)
        saved.put("boot",boot).put("deadline",if(left==0L) 0L else deadline)
            .put("bound",left).put("wallUntil",System.currentTimeMillis()+left)
        check(prefs().edit().putString(KEY,saved.toString()).commit())
    }
    return saved
}

private fun JSONObject.whole(key:String):Long {
    val n=get(key)
    require(n is Int || n is Long)
    return (n as Number).toLong()
}

// Commit the restriction and policy together, before kiosk reconciliation.
// Keep a cancelled ID inert if an old reply is repeated on the same revision.
internal fun Context.commitWithPause(edit:SharedPreferences.Editor,p:JSONObject,response:JSONObject?,started:Long) =
    synchronized(pauseLock) {
        val old=loadPause()
        if(response?.has("appPause")!=true) {
            if(old!=null)edit.putString(KEY,old.put("deadline",0L).toString())
        } else {
            val pause=response.getJSONObject("appPause")
            val id=pause.get("id")
            val pkg=pause.get("package")
            require(id is String && id.matches(Regex("[0-9a-f]{32}")))
            require(pkg is String && (pkg=="*" || (validOptionalPackage(pkg) &&
                p.getJSONObject("apps").opt(pkg) in setOf("allow","ask"))))
            val rev=pause.whole("revision")
            require(rev==p.getLong("revision"))
            val now=response.whole("serverTime")
            val minutes=pause.whole("minutes")
            val until=pause.whole("until")
            require(now>0 && until>now && minutes in 1..60 && until-now<=minutes*60)
            val elapsed=SystemClock.elapsedRealtime()
            require(started in 0..elapsed)
            var deadline=started+(until-now)*1000L
            if(old!=null && old.getString("id")==id) {
                require(old.getString("package")==pkg && old.getLong("revision")==rev)
                deadline=minOf(deadline,old.getLong("deadline"))
            }
            val left=(deadline-elapsed).coerceAtLeast(0L)
            val saved=JSONObject().put("id",id).put("package",pkg).put("revision",rev)
                .put("deadline",if(left==0L) 0L else deadline).put("boot",boot())
                .put("wallUntil",System.currentTimeMillis()+left).put("bound",left)
            edit.putString(KEY,saved.toString())
        }
        check(edit.commit())
    }

internal fun Context.appPause(p:JSONObject=policy()):AppPause? = synchronized(pauseLock) {
    val saved=loadPause() ?: return null
    if(saved.getLong("revision")!=p.optLong("revision"))return null
    val deadline=saved.getLong("deadline")
    if(deadline<=SystemClock.elapsedRealtime())return null
    AppPause(saved.getString("id"),saved.getString("package"),deadline)
}

internal fun Context.attachPause(p:JSONObject):Long {
    p.remove("localPause")
    p.remove("localPauseDeadline")
    val pause=appPause(p) ?: return Long.MAX_VALUE
    p.put("localPause",pause.pkg).put("localPauseDeadline",pause.deadline)
    return pause.deadline-SystemClock.elapsedRealtime()
}
