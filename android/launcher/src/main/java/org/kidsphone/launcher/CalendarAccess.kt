package org.kidsphone.launcher

import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import androidx.compose.material3.*
import androidx.compose.runtime.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Ignore ambiguous names rather than exposing another account's identically named calendar. */
internal fun Context.selectedCalendars(rules:JSONObject):Map<String,Long>{
    val candidates=mutableMapOf<String,MutableList<Pair<Long,Int>>>()
    val columns=arrayOf(Calendars._ID,Calendars.CALENDAR_DISPLAY_NAME,Calendars.CALENDAR_ACCESS_LEVEL)
    contentResolver.query(Calendars.CONTENT_URI,columns,null,null,null)?.use { c->
        while(c.moveToNext()){
            val name=c.getString(1) ?: continue
            if(rules.has(name))candidates.getOrPut(name){mutableListOf()}.add(c.getLong(0) to c.getInt(2))
        }
    }
    return candidates.mapNotNull { (name,items)->
        val (id,level)=items.singleOrNull() ?: return@mapNotNull null
        if(level<Calendars.CAL_ACCESS_READ)return@mapNotNull null
        name to id
    }.toMap()
}

internal fun Context.createCalendarEvent(name:String,title:String,whenLocal:LocalDateTime){
    require(title.isNotBlank() && title.length<=100 && title.none { it.isISOControl() })
    val zone=ZoneId.systemDefault()
    require(zone.rules.getValidOffsets(whenLocal).size==1)
    val start=whenLocal.atZone(zone).toInstant().toEpochMilli()
    require(start>System.currentTimeMillis())
    val current=snapshot()
    check(!current.parent)
    val rules=current.settings.getJSONObject("calendarRules")
    check(rules.getJSONArray(name).getString(0)=="write")
    val id=selectedCalendars(rules).getValue(name)
    contentResolver.query(Calendars.CONTENT_URI,arrayOf(Calendars.CALENDAR_ACCESS_LEVEL),
        "_id=? AND visible=1",arrayOf(id.toString()),null).use { cursor ->
        check(cursor!=null && cursor.moveToFirst() && cursor.getInt(0)>=Calendars.CAL_ACCESS_CONTRIBUTOR)
    }
    val latest=snapshot()
    check(!latest.parent && current.settings.optLong("revision")==latest.settings.optLong("revision") &&
        latest.settings.getJSONObject("calendarRules").getJSONArray(name).getString(0)=="write")
    val values=ContentValues().apply{
        put(Events.CALENDAR_ID,id)
        put(Events.TITLE,title.trim())
        put(Events.DTSTART,start)
        put(Events.DTEND,start+3600000L)
        put(Events.EVENT_TIMEZONE,zone.id)
    }
    checkNotNull(contentResolver.insert(Events.CONTENT_URI,values))
}

@Composable internal fun Home.AgendaReminder(rules:JSONObject){
    val key=rules.toString()
    var notice by remember(key){mutableStateOf<String?>(null)}
    if(rules.keys().asSequence().none { rules.optJSONArray(it)?.optBoolean(1)==true })return
    LaunchedEffect(key){
        while(true){
            notice=if(hasWindowFocus())withContext(Dispatchers.IO){
                runCatching { calendarRows(rules,remindersOnly=true).firstOrNull() }.getOrNull()
            }else null
            kotlinx.coroutines.delay(15000L)
        }
    }
    notice?.let { Text(it,style=MaterialTheme.typography.titleMedium) }
}

@Composable internal fun Home.EventComposer(rules:JSONObject){
    val scope=rememberCoroutineScope()
    var selected by remember{mutableStateOf("")}
    var title by remember{mutableStateOf("")}
    var date by remember{mutableStateOf(LocalDate.now().toString())}
    var time by remember{mutableStateOf("")}
    var notice by remember{mutableStateOf("")}
    var saving by remember{mutableStateOf(false)}
    val writable=rules.keys().asSequence().filter { rules.getJSONArray(it).getString(0)=="write" }.toList()
    if(writable.isEmpty())return
    if(checkSelfPermission(android.Manifest.permission.WRITE_CALENDAR)!=0){
        Text("Ask a parent to enable calendar writing in parent mode.")
        return
    }
    if(selected.isEmpty())for(name in writable){
        OutlinedButton(onClick={selected=name;notice=""}){Text("New event · "+name)}
    }else{
        Text("One-hour event · "+selected)
        OutlinedTextField(title,{title=it.take(100)},enabled=!saving,label={Text("Title")},singleLine=true)
        OutlinedTextField(date,{date=it},enabled=!saving,label={Text("Date (YYYY-MM-DD)")},singleLine=true)
        OutlinedTextField(time,{time=it},enabled=!saving,label={Text("Time (24-hour HH:mm)")},singleLine=true)
        Button(enabled=!saving && title.isNotBlank(),onClick={
            saving=true
            scope.launch{
                val success=withContext(Dispatchers.IO){
                    runCatching {
                        createCalendarEvent(selected,title,LocalDateTime.of(LocalDate.parse(date),
                            LocalTime.parse(time,DateTimeFormatter.ISO_LOCAL_TIME)))
                    }.isSuccess
                }
                if(success){title="";selected="";notice="Event added"}
                else notice="Check the date, time and calendar access."
                saving=false
            }
        }){Text("Save event")}
        TextButton(enabled=!saving,onClick={selected="";title="";notice=""}){Text("Cancel")}
    }
    if(notice.isNotEmpty())Text(notice)
}
