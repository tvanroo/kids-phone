package org.kidsphone.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONObject
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private val checkingSms=AtomicBoolean()
private val smsGrants=mapOf(
    "smsRead" to Manifest.permission.READ_SMS,
    "smsReceive" to Manifest.permission.RECEIVE_SMS,
    "smsSend" to Manifest.permission.SEND_SMS
)

/** Never delay policy sync indefinitely for a stalled launcher. No previous result is reused. */
internal fun Context.reportSmsAccess(report:JSONObject) {
    if(!checkingSms.compareAndSet(false,true))return
    val app=applicationContext
    val task=FutureTask {
        try {
            val launcher="org.kidsphone.launcher"
            val authority="org.kidsphone.smsstatus"
            val pm=app.packageManager
            check(pm.checkSignatures(app.packageName,launcher)==PackageManager.SIGNATURE_MATCH)
            check(pm.resolveContentProvider(authority,0)?.packageName==launcher)
            // During role transitions the launcher can restart between reads.
            // Only report access if both packages see the grant throughout the probe.
            fun grants()=smsGrants.mapValues { (_,permission) ->
                pm.checkPermission(permission,launcher)==PackageManager.PERMISSION_GRANTED
            }
            val before=grants()
            val result=app.contentResolver.acquireUnstableContentProviderClient(authority)?.use {
                it.call("smsStatus",null,null)
            } ?: return@FutureTask emptyMap<String,Boolean>()
            val after=grants()
            buildMap {
                (result.get("sms") as? Boolean)?.let { put("sms",it) }
                if(result.get("sms")==true)
                    (result.get("smsLine") as? Boolean)?.let { put("smsLine",it) }
                for(key in smsGrants.keys) {
                    val reported=result.get(key) as? Boolean ?: continue
                    put(key,reported && before.getValue(key) && after.getValue(key))
                }
            }
        } finally {
            checkingSms.set(false)
        }
    }
    runCatching {
        Thread(task,"SMS status").start()
        for((key,value) in task.get(2,TimeUnit.SECONDS))report.put(key,value)
    }
}
