package org.kidsphone.launcher

import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Test

class SoundTest {
    @Test fun clockBoundaries(){
        val now=ZonedDateTime.parse("2026-05-01T20:00:00Z")
        check(nextAlarm(LocalTime.of(20,1),now)==now.plusMinutes(1).toInstant().toEpochMilli())
        check(nextAlarm(LocalTime.of(20,0),now)==now.plusDays(1).toInstant().toEpochMilli())
        val dst=ZonedDateTime.parse("2026-03-08T00:00:00-08:00[America/Los_Angeles]")
        check(runCatching{nextAlarm(LocalTime.of(2,30),dst)}.isFailure)
    }

    @Test fun disposableControls(){
        val mode=InstrumentationRegistry.getArguments().getString("soundTest")
        org.junit.Assume.assumeTrue(mode in listOf("allow","deny"))
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        check(android.os.Build.MODEL.contains("sdk"))
        val enabled=mode=="allow"
        check(c.childCan("alarm")==enabled && c.childCan("ringtone")==enabled)
        val later=LocalTime.now().plusMinutes(10)
        check(runCatching { c.setChildAlarm(later) }.isSuccess==enabled)
        if(enabled)check(c.setChildAlarm(null)==0L)
        check(runCatching { c.chooseTone(android.net.Uri.EMPTY) }.isFailure)
        val tones=c.builtInTones()
        check(tones.isNotEmpty())
        val first=tones.keys.first()
        check(runCatching { c.chooseTone(first) }.isSuccess==enabled)
        if(enabled){
            val actual=android.media.RingtoneManager.getActualDefaultRingtoneUri(c,android.media.RingtoneManager.TYPE_RINGTONE)
            check(actual?.path==first.path)
        }
    }
}
