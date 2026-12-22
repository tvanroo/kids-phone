package org.kidsphone.agent

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.time.ZonedDateTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Paired with scripts/check_alarm_recovery.py on a disposable, unpaired owner AVD. */
class AlarmRecoveryTest {
    @Test fun timer() {
        val phase=InstrumentationRegistry.getArguments().getString("timerPhase")
        assumeTrue(phase!=null)
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val p=c.prefs()
        check(Build.MODEL.contains("sdk") && c.owner() && !p.contains("hosts"))
        check(p.all.isEmpty() || p.getBoolean("timerFixture",false))
        val kiosk=KioskSupervisor(c)
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        val admin=ComponentName(c,Admin::class.java)
        val app="org.example.kidsfixture"
        val report=JSONObject()
        kiosk.report(report)
        check(!c.active() && c.alarmSettings()==null)
        when(phase) {
            "denied","arm","parent","period","app","schedule","overlap" -> {
                val exact=phase!="denied"
                check(report.getBoolean("exactAlarms")==exact)
                check(dpm.getLockTaskPackages(admin).isEmpty())
                check(p.edit().putBoolean("timerFixture",true).commit())
                c.session(2)
                val settings=requireNotNull(c.alarmSettings())
                check(settings.component!=null && settings.data?.schemeSpecificPart==c.packageName)
                if(!exact) {
                    c.session(0)
                    return
                }
                val seconds=InstrumentationRegistry.getArguments().getString("grantSeconds")?.toInt() ?: 50
                check(seconds in 30..3600)
                val minutes=(seconds+59)/60
                val start=SystemClock.elapsedRealtime()
                val now=ZonedDateTime.now()
                val end=if(phase=="period")now.plusSeconds(95).withSecond(0).withNano(0) else now.plusSeconds(seconds.toLong())
                check(now.toLocalDate()==end.toLocalDate() && now.offset==end.offset)
                val policy=JSONObject().put("schema",1).put("numbers",JSONArray()).put("revision",c.policy().optLong("revision")+1)
                    .put("apps",JSONObject().put(app,"allow"))
                    .put("weekdayStart","00:00").put("weekendStart","00:00")
                    .put("end",end.toLocalTime().toString())
                    .put("weekday",1440).put("weekend",1440).put("individual",0)
                val overlap=phase=="overlap"
                val temporary=phase=="app" || phase=="schedule" || overlap
                val requested=if(overlap) "org.example.secondfixture" else app
                if(temporary) {
                    val rule=JSONObject().put("enabled",true).put("minutes",minutes).put("expires",5)
                    val requests=JSONObject()
                    policy.put("end","23:59:59").put("requests",requests)
                    if(phase=="app" || overlap) {
                        requests.put("app",rule)
                        policy.getJSONObject("apps").put(requested,"ask")
                    }
                    if(phase=="schedule" || overlap) {
                        requests.put("schedule",rule)
                        policy.put("breaks",JSONArray().put(JSONObject().put("days",JSONArray((1..7).toList()))
                            .put("start","00:00").put("end","23:59")))
                    }
                }
                if(phase=="period"){
                    // Keep the ordinary schedule open. Only the cached shared period removes access.
                    policy.put("end","23:59:59")
                    val studio=JSONObject("""{
                        "version":1,"periods":[{"id":"school","name":"School","days":[1,2,3,4,5,6,7],
                        "start":"${end.toLocalTime()}","end":"${end.plusMinutes(5).toLocalTime()}"}],
                        "rows":{"everyday":{"optional":"games"},"school":{"optional":"none"}},
                        "policies":{"optional":{"games":["$app"],"none":[]},"required":{},"background":{}}
                    }""")
                    c.applyPolicy(policy,response=JSONObject().put("studio",studio))
                } else c.applyPolicy(policy,response=JSONObject())
                kiosk.configure(true)
                val deadline=if(phase=="parent") {
                    c.session(1)
                    check(c.active())
                    p.getLong("start",0)+60000L
                } else {
                    c.session(0)
                    if(temporary) {
                        check(!dpm.isLockTaskPermitted(app))
                        val grant=JSONObject().put("revision",policy.getLong("revision"))
                            .put("minutes",minutes).put("until",1000+seconds)
                        val response=JSONObject().put("serverTime",1000)
                        val issued=SystemClock.elapsedRealtime()
                        if(phase=="app" || overlap) {
                            c.askForApp(requested)
                            val pending=requireNotNull(c.appState())
                            check(!pending.granted)
                            grant.put("id",pending.id).put("package",requested)
                            if(overlap) grant.put("until",1030)
                            c.updateApp(response.put("appGrant",grant),issued)
                            check(c.appState()?.granted==true)
                        }
                        if(phase=="schedule" || overlap) {
                            c.askForSchedule()
                            val pending=requireNotNull(c.scheduleState())
                            check(!pending.granted)
                            val exception=JSONObject().put("revision",policy.getLong("revision"))
                                .put("minutes",minutes).put("until",1000+seconds).put("id",pending.id).put("scope",pending.scope)
                            c.updateSchedule(response.put("scheduleGrant",exception),issued)
                            check(c.scheduleState()?.granted==true)
                        }
                        kiosk.reconcile()
                        if(overlap) check(dpm.isLockTaskPermitted(requested))
                        issued+seconds*1000L
                    } else start+java.time.Duration.between(now,end).toMillis()
                }
                check(dpm.isLockTaskPermitted(app))
                c.openFileOutput("timer-deadline",0).use { it.write(deadline.toString().toByteArray()) }
            }
            "grantDenied" -> {
                check(p.getBoolean("managedKiosk",false) && !c.canTimeGrants())
                check(!dpm.isLockTaskPermitted(app))
                check(!p.contains("appState") && !p.contains("scheduleState"))
                check(c.askForApp(app).contains("Alarms & reminders"))
                check(c.askForSchedule().contains("Alarms & reminders"))
                check(!p.contains("appState") && !p.contains("scheduleState"))
            }
            "release" -> {
                check(p.getBoolean("timerFixture",false))
                c.session(1)
                kiosk.configure(false)
                c.session(0)
            }
            "verify","recovered" -> {
                check(p.getBoolean("managedKiosk",false))
                check(!report.getBoolean("lockInterrupted"))
                if(phase=="verify") check(!dpm.isLockTaskPermitted(app))
                check(report.getBoolean("exactAlarms") && report.getBoolean("kiosk"))
                check(dpm.isLockTaskPermitted("org.kidsphone.launcher"))
                check(dpm.isLockTaskPermitted(c.getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage!!))
                c.session(1)
                val am=c.getSystemService(android.app.ActivityManager::class.java)
                val until=SystemClock.elapsedRealtime()+6000
                while(am.lockTaskModeState!=android.app.ActivityManager.LOCK_TASK_MODE_NONE &&
                    SystemClock.elapsedRealtime()<until) Thread.sleep(100)
                check(c.active() && am.lockTaskModeState==android.app.ActivityManager.LOCK_TASK_MODE_NONE)
                kiosk.recoverExit()
                check(!p.getBoolean("lockTaskLost",false))
                kiosk.configure(false)
                check(!p.contains("lockTaskLost"))
                c.session(0)
            }
            else -> error("Unexpected timer phase")
        }
    }
}
