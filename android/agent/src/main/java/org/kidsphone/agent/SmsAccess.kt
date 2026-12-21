package org.kidsphone.agent

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONObject
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private val checkingSms=AtomicBoolean()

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
            app.contentResolver.acquireUnstableContentProviderClient(authority)?.use {
                it.call("smsStatus",null,null)
            }
        } finally {
            checkingSms.set(false)
        }
    }
    runCatching {
        Thread(task,"SMS status").start()
        val result=task.get(2,TimeUnit.SECONDS) ?: return
        for(key in listOf("sms","smsRead","smsReceive","smsSend")) {
            val value=result.get(key)
            if(value is Boolean)report.put(key,value)
        }
    }
}
