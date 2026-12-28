package org.kidsphone.launcher

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.*
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.ImeAction
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.*

internal fun parseFlexibleAlarmTime(raw: String): LocalTime {
    val cleaned = raw.trim().uppercase(Locale.US).replace(Regex("\\s+"), " ")
    for (pattern in listOf("H:mm", "HH:mm", "h:mm a", "hh:mm a", "h:mma", "hh:mma")) {
        runCatching { LocalTime.parse(cleaned, DateTimeFormatter.ofPattern(pattern, Locale.US)) }
            .getOrNull()
            ?.let { return it }
    }
    return LocalTime.parse(cleaned, DateTimeFormatter.ISO_LOCAL_TIME)
}

internal fun Context.childCan(key:String)=snapshot().let { !it.parent && key in it.settings.controls() }

internal fun nextAlarm(time:LocalTime,now:ZonedDateTime):Long {
    val day=if(time>now.toLocalTime())now.toLocalDate() else now.toLocalDate().plusDays(1)
    val local=day.atTime(time)
    require(now.zone.rules.getValidOffsets(local).size==1)
    return local.atZone(now.zone).toInstant().toEpochMilli()
}

private fun Context.signal():PendingIntent=PendingIntent.getBroadcast(this,0,
    Intent(this,ChildAlarm::class.java),PendingIntent.FLAG_IMMUTABLE)

internal fun Context.setChildAlarm(time:LocalTime?):Long {
    check(childCan("alarm"))
    val manager=getSystemService(AlarmManager::class.java)
    val at=time?.let { nextAlarm(it,ZonedDateTime.now()) } ?: 0L
    if(at==0L)manager.cancel(signal())
    else {
        check(manager.canScheduleExactAlarms())
        manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,signal())
    }
    check(getSharedPreferences("childClock",0).edit().putLong("at",at).commit())
    return at
}

class ChildAlarm:BroadcastReceiver(){
    override fun onReceive(c:Context,intent:Intent){
        val prefs=c.getSharedPreferences("childClock",0)
        val at=prefs.getLong("at",0)
        if(at<=0)return
        val now=System.currentTimeMillis()
        if(intent.action==Intent.ACTION_BOOT_COMPLETED || intent.action==AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED){
            val manager=c.getSystemService(AlarmManager::class.java)
            if(at>now && manager.canScheduleExactAlarms())
                runCatching { manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,c.signal()) }
            return
        }
        if(at>now)return
        prefs.edit().remove("at").apply()
        if(now-at>60000)return
        val result=goAsync()
        Thread {
            try {
                if(!c.childCan("alarm"))return@Thread
                val tone=RingtoneManager.getRingtone(c,Settings.System.DEFAULT_ALARM_ALERT_URI) ?: return@Thread
                tone.audioAttributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                try {
                    tone.isLooping=true
                    tone.play()
                    Thread.sleep(6000)
                } finally { tone.stop() }
            } catch(_:Exception) {
                // A missing ringtone or unavailable policy must never launch another app.
            } finally { result.finish() }
        }.start()
    }
}

internal fun Context.builtInTones():Map<Uri,String>{
    val base=MediaStore.Audio.Media.INTERNAL_CONTENT_URI
    val columns=arrayOf(MediaStore.Audio.Media._ID,MediaStore.Audio.Media.TITLE)
    return buildMap {
        contentResolver.query(base,columns,"is_ringtone=1",null,"title ASC")?.use { items->
            while(items.moveToNext()){
                val title=items.getString(1) ?: continue
                put(ContentUris.withAppendedId(base,items.getLong(0)),title)
            }
        }
    }
}

internal fun Context.chooseTone(uri:Uri){
    check(Settings.System.canWrite(this) && uri in builtInTones() && childCan("ringtone"))
    RingtoneManager.setActualDefaultRingtoneUri(this,RingtoneManager.TYPE_RINGTONE,uri)
}

@Composable internal fun Home.SoundControls(controls:Set<String>){
    if("alarm" in controls){
        var text by remember { mutableStateOf("") }
        var error by remember { mutableStateOf(false) }
        var at by remember { mutableLongStateOf(getSharedPreferences("childClock",0).getLong("at",0)) }
        LaunchedEffect(at){
            if(at>0){delay((at-System.currentTimeMillis()).coerceAtLeast(0));at=0}
        }
        Text("One-time alarm")
        if(at>0){
            Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(at)))
            TextButton(onClick={error=runCatching { at=setChildAlarm(null) }.isFailure}){Text("Cancel alarm")}
        }
        if(!getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
            Text("Ask a parent to allow Alarms & reminders for Family Phone.")
        else {
            val use24h = snapshot().settings.optString("timeFormat") == "24h"
            val submitAlarm: () -> Unit = {
                error = runCatching {
                    at = setChildAlarm(parseFlexibleAlarmTime(text))
                    text = ""
                }.isFailure
            }
            Text("Chimes for six seconds if alarms are allowed at that time.")
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(8) },
                singleLine = true,
                label = { Text(if (use24h) "Time (HH:mm, e.g. 07:30)" else "Time (e.g. 7:30 AM)") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submitAlarm() }),
            )
            TextButton(onClick = submitAlarm) { Text(if (at > 0) "Replace alarm" else "Set alarm") }
        }
        if(error)Text("Check the time and alarm permission.")
    }
    if("ringtone" in controls){
        if(!Settings.System.canWrite(this))Text("Ask a parent to allow Modify system settings for ringtone changes.")
        else {
            var open by remember { mutableStateOf(false) }
            var message by remember { mutableStateOf("") }
            val scope=rememberCoroutineScope()
            var saving by remember { mutableStateOf(false) }
            TextButton(onClick={open=!open}){Text(if(open)"Close ringtones" else "Choose ringtone")}
            if(open){
                val tones by produceState<Map<Uri,String>?>(null){
                    value=withContext(Dispatchers.IO){runCatching{builtInTones()}.getOrDefault(emptyMap())}
                }
                if(tones?.isEmpty()==true)Text("No built-in ringtones found")
                tones?.forEach { (uri,name)->
                    TextButton(enabled=!saving,onClick={
                        saving=true
                        scope.launch{
                            val ok=withContext(Dispatchers.IO){runCatching{chooseTone(uri)}.isSuccess}
                            message=if(ok)"Ringtone set to "+name else "Ringtone unavailable"
                            saving=false;open=false
                        }
                    }){Text(name)}
                }
            }
            if(message.isNotEmpty())Text(message)
        }
    }
}
