package org.kidsphone.agent

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.security.SecureRandom
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Driven by scripts/check_pin_restart.py. Never put test PINs in arguments or files. */
class PinRestartTest {
    private fun Context.verifyPin(pin:String, confirm:String) = preparePin(pin,confirm).finish()

    private fun newCode() = SecureRandom().nextInt(90000000).plus(10000000).toString()

    @Test fun restart() {
        val args=InstrumentationRegistry.getArguments()
        val phase=args.getString("pinPhase")
        assumeTrue(phase!=null)
        val run=requireNotNull(args.getString("fixtureRun"))
        check(run.matches(Regex("[0-9]{1,20}")))
        val target=InstrumentationRegistry.getInstrumentation().targetContext
        check(Build.MODEL.contains("sdk") && target.prefs().all.isEmpty())
        fun fixture(kind:String)=object:ContextWrapper(target) {
            override fun getSharedPreferences(name:String, mode:Int)=
                target.getSharedPreferences("pin-test-$run-$kind-$name",Context.MODE_PRIVATE)
        }
        val parent=fixture("parent")
        val denied=fixture("denied")
        val texting=fixture("texting")
        val session=parent.prefs()
        val retry=denied.prefs()
        val boot=parent.boot()
        check(boot>=0)
        when(phase) {
            "arm" -> {
                check(session.all.isEmpty() && retry.all.isEmpty())
                val server=System.currentTimeMillis()/1000
                val plan=JSONObject().put("override",JSONObject().put("index",0).put("until",server+600))
                val policyWithTimer=JSONObject().put("textPlan",plan)
                val edit=texting.prefs().edit().putString("policy",policyWithTimer.toString())
                texting.stageTextTimer(edit,policyWithTimer,JSONObject().put("serverTime",server),SystemClock.elapsedRealtime())
                check(edit.commit())
                val code=newCode()
                parent.verifyPin(code,code)
                check(session.contains("verifier") && !parent.active())
                val policy=JSONObject().put("offlineMinutes",7).put("onlineMinutes",2)
                check(session.edit().putString("policy",policy.toString())
                    .putInt("fixturePid",Process.myPid()).commit())
                check(parent.verifyPin(code,"")=="Parent session active")
                val other=newCode()
                denied.verifyPin(other,other)
                // Seed only earlier failures. The tenth charge must come from a real mismatch.
                check(retry.edit().putInt("fails",9).putInt("retryBoot",boot)
                    .putLong("retryElapsed",SystemClock.elapsedRealtime()-1).commit())
                val wrong=(if(other.first()=='1')"2" else "1")+other.drop(1)
                val before=SystemClock.elapsedRealtime()
                check(denied.verifyPin(wrong,"")=="Access denied")
                check(retry.getLong("retryElapsed",0)>=before+1024000L)
                check(denied.verifyPin(other,"")=="Try again later")
            }
            "process" -> {
                check(session.getInt("fixturePid",-1)!=Process.myPid())
                check(session.getInt("boot",-1)==boot)
                check(retry.getInt("retryBoot",-1)==boot)
            }
            "clock" -> {
                check(target.owner() && session.getInt("boot",-1)==boot && parent.active())
                val dpm=target.getSystemService(DevicePolicyManager::class.java)
                val component=ComponentName(target,Admin::class.java)
                val automatic=dpm.getAutoTimeEnabled(component)
                val baseline=System.currentTimeMillis()
                val start=SystemClock.elapsedRealtime()
                fun expected()=baseline+(SystemClock.elapsedRealtime()-start)
                val before=denied.pinRetrySeconds()
                try {
                    dpm.setAutoTimeEnabled(component,false)
                    for(offset in listOf(3600000L,-3600000L)) {
                        check(dpm.setTime(component,expected()+offset))
                        check(kotlin.math.abs(System.currentTimeMillis()-expected()-offset)<5000)
                        check(parent.active() && denied.verifyPin(newCode(),"")=="Try again later")
                        check(texting.overrideState(texting.policy().getJSONObject("textPlan"))==OverrideState.MANUAL)
                        val elapsed=(SystemClock.elapsedRealtime()-start)/1000
                        check(kotlin.math.abs(before-denied.pinRetrySeconds()-elapsed)<=2)
                    }
                } finally {
                    try {
                        check(dpm.setTime(component,expected()))
                        check(kotlin.math.abs(System.currentTimeMillis()-expected())<5000)
                    } finally {
                        dpm.setAutoTimeEnabled(component,automatic)
                        check(dpm.getAutoTimeEnabled(component)==automatic)
                    }
                }
            }
            "reboot" -> {
                check(session.getInt("boot",-1) in 0 until boot)
                check(retry.getInt("retryBoot",-1) in 0 until boot)
                check(SystemClock.elapsedRealtime()<1024000L)
            }
            else -> error("Unknown phase")
        }
        val expectedState=if(phase=="reboot")OverrideState.UNCERTAIN else OverrideState.MANUAL
        check(texting.overrideState(texting.policy().getJSONObject("textPlan"))==expectedState)
        check(session.getInt("minutes",0)==7 && parent.policy().getInt("offlineMinutes")==7)
        check(parent.active()==(phase!="reboot"))
        check(retry.getInt("fails",0)==10)
        // Neither a past nor future legacy wall-clock deadline may decide access.
        for(value in listOf(0L,Long.MAX_VALUE)){
            check(retry.edit().putLong("retry",value).commit())
            check(denied.verifyPin(newCode(),"")=="Try again later")
            check(retry.getInt("fails",0)==10 && !denied.active())
        }
        check(target.prefs().all.isEmpty())
    }
}
