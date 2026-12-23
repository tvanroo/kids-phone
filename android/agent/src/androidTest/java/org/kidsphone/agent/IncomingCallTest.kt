package org.kidsphone.agent

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only the host harness drives the emulator modem. The Agent observes phone state only. */
class IncomingCallTest {
    @Test fun kiosk() {
        val phase=InstrumentationRegistry.getArguments().getString("incomingPhase")
        assumeTrue(phase!=null)
        val inst=InstrumentationRegistry.getInstrumentation()
        val c=inst.targetContext
        check(Build.MODEL.contains("sdk") && c.owner())
        check(android.os.ParcelFileDescriptor.AutoCloseInputStream(
            inst.uiAutomation.executeShellCommand("getprop ro.boot.qemu.avd_name")
        ).bufferedReader().use { it.readText().trim() }=="KidsPair")
        val p=c.prefs()
        check(!p.contains("hosts"))
        val supervisor=KioskSupervisor(c)
        val admin=ComponentName(c,Admin::class.java)
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        val tasks=c.getSystemService(ActivityManager::class.java)
        when(phase){
            "prepare" -> {
                check((p.all.isEmpty() || p.getBoolean("incomingFixture",false)) && dpm.getLockTaskPackages(admin).isEmpty())
                check(p.edit().putBoolean("incomingFixture",true).commit())
                c.session(2)
                c.applyPolicy(JSONObject().put("schema",1).put("revision",c.policy().optLong("revision")+1)
                    .put("numbers",JSONArray()).put("apps",JSONObject()))
                supervisor.configure(true)
                c.session(0)
                check(p.getBoolean("managedKiosk",false))
                check(JSONObject().also(supervisor::report).getBoolean("phoneStateAccess"))
            }
            "release" -> {
                check(p.getBoolean("incomingFixture",false))
                c.session(1)
                val until=SystemClock.elapsedRealtime()+8000
                while(tasks.lockTaskModeState!=ActivityManager.LOCK_TASK_MODE_NONE &&
                    SystemClock.elapsedRealtime()<until)Thread.sleep(100)
                check(tasks.lockTaskModeState==ActivityManager.LOCK_TASK_MODE_NONE)
                supervisor.configure(false)
                c.session(0)
                check(dpm.getLockTaskPackages(admin).isEmpty() && !p.contains("guardBaseline"))
            }
            else -> error("Unexpected fixture phase")
        }
    }
}
