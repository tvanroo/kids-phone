package org.kidsphone.launcher

import android.content.ContentProviderOperation
import android.content.ContentValues
import android.provider.CalendarContract
import android.content.Context
import android.provider.CalendarContract.Attendees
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
internal fun Context.selectedCalendars(rules:JSONObject,writing:Boolean=false):Map<String,Long>{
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
        if(level<(if(writing)Calendars.CAL_ACCESS_CONTRIBUTOR else Calendars.CAL_ACCESS_READ))return@mapNotNull null
        name to id
    }.toMap()
}

private fun String.validEventTitle()=length<=100 && safeLabel()!=null && none { it.isISOControl() }

internal data class EditableEvent(val id:Long,val calendar:Long,val title:String,val start:Long,val end:Long)

private val editableWhere=listOf(
    "${Events.CALENDAR_ID}=?", "${Events.DTSTART}>?", "${Events.DTEND}>${Events.DTSTART}",
    "${Events.DELETED}=0", "${Events.ALL_DAY}=0", "${Events.ACCESS_LEVEL} IN (0,3)",
    "(${Events.STATUS} IS NULL OR ${Events.STATUS}!=${Events.STATUS_CANCELED})",
    "${Events.RRULE} IS NULL", "${Events.RDATE} IS NULL", "${Events.ORIGINAL_ID} IS NULL",
    "(${Events.SELF_ATTENDEE_STATUS} IS NULL OR ${Events.SELF_ATTENDEE_STATUS}!=${Attendees.ATTENDEE_STATUS_DECLINED})",
    "${Events.HAS_ATTENDEE_DATA}=0"
).joinToString(" AND ")

internal fun Context.editableEvents(name:String):List<EditableEvent>{
    val state=snapshot()
    check(!state.parent)
    val rules=state.settings.getJSONObject("calendarRules")
    check(rules.getJSONArray(name).getString(0)=="write")
    val id=selectedCalendars(rules,writing=true).getValue(name)
    val now=System.currentTimeMillis()
    val columns=arrayOf(Events._ID,Events.TITLE,Events.DTSTART,Events.DTEND)
    val candidates=contentResolver.query(Events.CONTENT_URI,columns,
        "$editableWhere AND ${Events.VISIBLE}=1 AND ${Events.DTSTART}<?",
        arrayOf(id.toString(),now.toString(),(now+30L*86400000).toString()),Events.DTSTART+" ASC").use { c->
        checkNotNull(c)
        buildList {
            while(c.moveToNext()){
                val title=c.getString(1) ?: continue
                if(!title.validEventTitle())continue
                add(EditableEvent(c.getLong(0),id,title,c.getLong(2),c.getLong(3)))
            }
        }
    }
    // Local providers can leave HAS_ATTENDEE_DATA unset after adding guests.
    val invited=mutableSetOf<Long>()
    for(batch in candidates.chunked(200)){
        val ids=batch.map { it.id.toString() }.toTypedArray()
        val where="${Attendees.EVENT_ID} IN ("+ids.joinToString(",") { "?" }+")"
        contentResolver.query(Attendees.CONTENT_URI,arrayOf(Attendees.EVENT_ID),where,ids,null).use { rows->
            checkNotNull(rows)
            while(rows.moveToNext())invited.add(rows.getLong(0))
        }
    }
    return candidates.filterNot { it.id in invited }
}

internal fun Context.createCalendarEvent(name:String,title:String,whenLocal:LocalDateTime,
                                         original:EditableEvent?=null){
    require(title.validEventTitle())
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
    if(original!=null)check(original.calendar==id && original in editableEvents(name))
    val latest=snapshot()
    check(!latest.parent && current.settings.optLong("revision")==latest.settings.optLong("revision") &&
        latest.settings.getJSONObject("calendarRules").getJSONArray(name).getString(0)=="write")
    val values=ContentValues().apply{
        if(original==null)put(Events.CALENDAR_ID,id)
        put(Events.TITLE,title.trim())
        put(Events.DTSTART,start)
        put(Events.DTEND,start+(original?.let { it.end-it.start } ?: 3600000L))
        put(Events.EVENT_TIMEZONE,zone.id)
    }
    if(original==null)checkNotNull(contentResolver.insert(Events.CONTENT_URI,values))
    else {
        val where="$editableWhere AND ${Events._ID}=? AND ${Events.TITLE}=? AND ${Events.DTSTART}=? AND ${Events.DTEND}=?"
        val args=arrayOf(id.toString(),System.currentTimeMillis().toString(),original.id.toString(),
            original.title,original.start.toString(),original.end.toString())
        contentResolver.applyBatch(CalendarContract.AUTHORITY,arrayListOf(
            ContentProviderOperation.newAssertQuery(Attendees.CONTENT_URI)
                .withSelection("${Attendees.EVENT_ID}=?",arrayOf(original.id.toString()))
                .withExpectedCount(0).build(),
            ContentProviderOperation.newUpdate(Events.CONTENT_URI)
                .withValues(values).withSelection(where,args).withExpectedCount(1).build()
        ))
    }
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
    var editing by remember { mutableStateOf<EditableEvent?>(null) }
    var picking by remember { mutableStateOf("") }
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
        OutlinedButton(onClick={
            selected=name;notice="";editing=null;picking=""
            date=LocalDate.now().toString();time="";title=""
        }){Text("New event · "+name)}
        TextButton(onClick={picking=if(picking==name)"" else name}){
            Text(if(picking==name)"Close events" else "Edit upcoming event · "+name)
        }
        if(picking==name){
            var choices by remember(name){mutableStateOf<List<EditableEvent>?>(null)}
            LaunchedEffect(name){
                choices=withContext(Dispatchers.IO){runCatching{editableEvents(name)}.getOrDefault(emptyList())}
            }
            if(choices?.isEmpty()==true)Text("No editable events in the next 30 days.")
            choices?.forEach { event->
                val local=java.time.Instant.ofEpochMilli(event.start).atZone(ZoneId.systemDefault())
                TextButton(onClick={
                    scope.launch {
                        val current=withContext(Dispatchers.IO){
                            runCatching { event in editableEvents(name) }.getOrDefault(false)
                        }
                        if(picking!=name || selected.isNotEmpty())return@launch
                        picking=""
                        if(!current){notice="Event changed. Reopen the list.";return@launch}
                        editing=event;selected=name;title=event.title;notice=""
                        date=local.toLocalDate().toString()
                        time=local.format(DateTimeFormatter.ofPattern("HH:mm"))
                    }
                }){Text(event.title+" · "+local.format(DateTimeFormatter.ofPattern("MMM d, HH:mm")))}
            }
        }
    }else{
        Text((if(editing==null)"One-hour event · " else "Edit event · ")+selected)
        OutlinedTextField(title,{title=it.take(100)},enabled=!saving,label={Text("Title")},singleLine=true)
        if(title.isNotEmpty() && !title.validEventTitle())
            Text("Use a short event name without email addresses or @ signs.")
        OutlinedTextField(date,{date=it},enabled=!saving,label={Text("Date (YYYY-MM-DD)")},singleLine=true)
        OutlinedTextField(time,{time=it},enabled=!saving,label={Text("Time (24-hour HH:mm)")},singleLine=true)
        Button(enabled=!saving && title.validEventTitle(),onClick={
            saving=true
            scope.launch{
                val success=withContext(Dispatchers.IO){
                    runCatching {
                        createCalendarEvent(selected,title,LocalDateTime.of(LocalDate.parse(date),
                            LocalTime.parse(time,DateTimeFormatter.ISO_LOCAL_TIME)),editing)
                    }.isSuccess
                }
                if(success){title="";selected="";notice=if(editing==null)"Event added" else "Event updated";editing=null}
                else notice="Check the time and calendar access. Reopen the event if it changed."
                saving=false
            }
        }){Text("Save event")}
        TextButton(enabled=!saving,onClick={selected="";title="";notice=""}){Text("Cancel")}
    }
    if(notice.isNotEmpty())Text(notice)
}
