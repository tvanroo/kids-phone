package org.kidsphone.agent

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

class SmsReportTest {
    @Test fun independentPermissionCheck() {
        val expected=InstrumentationRegistry.getArguments().getString("smsReport")
        assumeTrue(expected!=null)
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        check(Build.MODEL.contains("sdk") && !c.prefs().contains("hosts"))
        val status=JSONObject()
        c.reportSmsAccess(status)
        if(expected=="missing") {
            check(status.length()==0)
            return
        }
        val permissions=mapOf("smsSend" to Manifest.permission.SEND_SMS,
            "smsRead" to Manifest.permission.READ_SMS,"smsReceive" to Manifest.permission.RECEIVE_SMS)
        check(status.length()==4)
        check(status.getBoolean("sms")==(expected!="withdrawn"))
        for((key,permission) in permissions) {
            val granted=c.packageManager.checkPermission(permission,"org.kidsphone.launcher")==PackageManager.PERMISSION_GRANTED
            check(status.getBoolean(key)==granted) { "Launcher disagrees with Android for $key" }
            if(key==expected)check(!granted) { "Android still grants $key" }
            if(expected=="ready")check(granted)
        }
    }
}
