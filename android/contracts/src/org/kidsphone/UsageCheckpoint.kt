package org.kidsphone

import android.content.Context
import android.provider.Settings
import org.json.JSONObject

private val Context.usageStore get()=getSharedPreferences("usage-checkpoint",Context.MODE_PRIVATE)

fun Context.usageCheckpoint():String?=usageStore.getString("today",null)

/** The agent can supply a second observation to the launcher over the private provider. */
internal class UsageCheckpoint(private val context:Context,private val day:Long,remote:String?) {
    private val boot=Settings.Global.getInt(context.contentResolver,Settings.Global.BOOT_COUNT,-1)
    private fun entries(raw:String?):JSONObject?=raw?.let { JSONObject(it) }
        ?.takeIf { it.optLong("day",-1)==day }?.getJSONObject("apps")
    private val sources=listOfNotNull(entries(context.usageCheckpoint()),entries(remote))

    private fun previous(pkg:String,key:String):Long = sources.maxOfOrNull { source ->
        val row=source.optJSONObject(pkg) ?: return@maxOfOrNull 0L
        val recorded=row.getInt("boot")
        when {
            recorded !in 0..boot -> 0L
            recorded<boot -> row.getLong("total")
            else -> row.getLong(key)
        }
    } ?: 0L

    fun hasPrior(apps:Set<String>)=apps.any { previous(it,"prior")>0 }

    fun combine(apps:Set<String>,full:Map<String,Long>,current:Map<String,Long>):Map<String,Long> {
        if(boot<0)return full
        val rows=entries(context.usageCheckpoint()) ?: JSONObject()
        val result=apps.associateWith { pkg ->
            val prior=previous(pkg,"prior")
            val total=measuredUsage(full[pkg] ?: 0,current[pkg] ?: 0,prior,previous(pkg,"total"))
            if(total>0)rows.put(pkg,JSONObject().put("boot",boot).put("prior",prior).put("total",total))
            total
        }
        if(rows.length()>256) {
            for(key in rows.keys().asSequence().toList()) {
                if(rows.length()<=256)break
                if(key !in apps)rows.remove(key)
            }
        }
        val saved=JSONObject().put("day",day).put("apps",rows).toString()
        if(saved!=context.usageCheckpoint())check(context.usageStore.edit().putString("today",saved).commit())
        return result
    }
}
