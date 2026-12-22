package org.kidsphone.agent

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.time.ZonedDateTime
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

class RequestClockTest {
    @Test fun expiredRequestsStayClosed() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("requestClock")=="disposable")
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val store=c.prefs()
        check(Build.MODEL.contains("sdk") && c.owner() && store.all.isEmpty())
        val dpm=c.getSystemService(DevicePolicyManager::class.java)
        val admin=ComponentName(c,Admin::class.java)
        val automatic=dpm.getAutoTimeEnabled(admin)
        val automaticZone=dpm.getAutoTimeZoneEnabled(admin)
        val zone=java.util.TimeZone.getDefault().id
        fun switchZone(id:String) {
            check(dpm.setTimeZone(admin,id))
            val until=SystemClock.elapsedRealtime()+10000
            while(java.util.TimeZone.getDefault().id!=id && SystemClock.elapsedRealtime()<until)
                SystemClock.sleep(100)
            check(java.util.TimeZone.getDefault().id==id)
        }
        val baseline=System.currentTimeMillis()
        val start=SystemClock.elapsedRealtime()
        fun expected()=baseline+SystemClock.elapsedRealtime()-start
        val app="org.example.reader"
        val rule=JSONObject().put("enabled",true)
        val p=JSONObject().put("revision",1).put("apps",JSONObject().put(app,"ask"))
            .put("requests",JSONObject().put("schedule",rule).put("app",rule).put("contact",rule))
            .put("weekdayStart","12:00").put("weekendStart","12:00").put("end","13:00")
        val keys=listOf("appState","contactState","scheduleState")
        try {
            dpm.setAutoTimeEnabled(admin,false)
            dpm.setAutoTimeZoneEnabled(admin,false)
            val morning=ZonedDateTime.now().withHour(10).withMinute(10).withSecond(0)
            val time=morning.toInstant().toEpochMilli()
            check(dpm.setTime(admin,time))
            check(store.edit().putString("policy",p.toString()).commit())
            for(granted in listOf(false,true)) {
                val now=ZonedDateTime.now()
                val values=keys.associateWith { key ->
                    JSONObject().put("id",randomHex(16)).put("revision",1).put("boot",c.boot())
                        .put("day",if(key=="scheduleState") now.dayKey() else now.toLocalDate().toString())
                        .put("zone",now.zone.id).put("deadline",SystemClock.elapsedRealtime()+300000)
                        .put("granted",granted).put("number","fixture").put("package",app)
                        .put("scope","early")
                }
                fun seed() {
                    values.forEach { (key,value) -> c.writeRequest(key,value) }
                    check(c.appState()?.granted==granted && c.contactState()?.granted==granted &&
                        c.scheduleState()?.granted==granted)
                }
                fun awaitRemoval(removed:List<String>) {
                    val until=SystemClock.elapsedRealtime()+10000
                    while(removed.any { store.contains(it) } && SystemClock.elapsedRealtime()<until)
                        SystemClock.sleep(100)
                    check(removed.none { store.contains(it) })
                }
                seed()
                // No state reads until the manifest receiver has processed the transition.
                check(dpm.setTime(admin,time+7200000))
                awaitRemoval(listOf("scheduleState"))
                check(dpm.setTime(admin,time))
                check(c.scheduleState()==null && c.appState()!=null && c.contactState()!=null)
                seed()
                check(dpm.setTime(admin,time+86400000))
                awaitRemoval(keys)
                check(dpm.setTime(admin,time))
                values.forEach { (key,value) -> c.writeRequest(key,value,value.toString()) }
                check(keys.none { store.contains(it) })
                seed()
                // Pick a nearby zone so the date stays fixed and cannot explain expiry.
                val other=listOf("Europe/Paris","Europe/Berlin","America/Chicago","Asia/Tokyo")
                    .first { id -> id!=zone &&
                        now.withZoneSameInstant(java.time.ZoneId.of(id)).toLocalDate()==now.toLocalDate() }
                switchZone(other)
                awaitRemoval(keys)
                switchZone(zone)
                check(keys.none { store.contains(it) })
            }
        } finally {
            try {
                try {
                    if(java.util.TimeZone.getDefault().id!=zone) switchZone(zone)
                } finally {
                    check(dpm.setTime(admin,expected()))
                }
            } finally {
                dpm.setAutoTimeZoneEnabled(admin,automaticZone)
                dpm.setAutoTimeEnabled(admin,automatic)
                val edit=store.edit().remove("policy")
                keys.forEach { edit.remove(it) }
                check(edit.commit())
            }
        }
    }
}
