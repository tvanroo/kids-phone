package org.kidsphone.launcher

import android.content.Context
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone

// A provider can derive a contact name from an email field. Keep address-like
// labels out of the shared launcher view even when saved as a structured name.
internal fun String?.safeLabel()=this?.trim()?.takeUnless {
    it.isEmpty() || '@' in it || '＠' in it || it.contains("mailto:",ignoreCase=true)
}

// Only a known legacy policy may fall back to the device address book and full agenda.
internal fun Snapshot.workspaceAllowed(view:String):Boolean {
    if(parent)return true
    if(settings.optInt("schema")!=1 || settings.optLong("revision")<=0)return false
    val legacy=!settings.has("currentPeriod") && settings.optJSONArray("numbers")!=null
    return when(view){
        "Contacts" -> settings.optBoolean("localDirectory") || (legacy && !settings.has("localDirectory"))
        "Calendar" -> if(!settings.has("calendarRules"))legacy else
            (settings.optJSONObject("calendarRules")?.length() ?: 0)>0
        else -> false
    }
}

internal fun Snapshot.sameWorkspace(other:Snapshot,view:String)=workspaceAllowed(view) &&
    other.workspaceAllowed(view) && parent==other.parent && parentStart==other.parentStart &&
    parentDeadline==other.parentDeadline && settings.optLong("revision")==other.settings.optLong("revision") &&
    settings.optString("currentPeriod")==other.settings.optString("currentPeriod") &&
    settings.optBoolean("localDirectory")==other.settings.optBoolean("localDirectory") &&
    settings.optJSONObject("calendarRules")?.toString()==other.settings.optJSONObject("calendarRules")?.toString()

internal fun Context.contactRows(expected:Snapshot):List<String> {
    if(!expected.sameWorkspace(snapshot(),"Contacts") ||
        (!expected.parent && expected.settings.optBoolean("localDirectory")))return emptyList()
    val columns=arrayOf(Phone.DISPLAY_NAME,Phone.NUMBER,Phone.DISPLAY_NAME_SOURCE)
    return contentResolver.query(Phone.CONTENT_URI,columns,null,null,Phone.DISPLAY_NAME)?.use { c->
        buildList {
            while(c.moveToNext()) {
                val number=c.getString(1).safeLabel() ?: continue
                val name=if(c.getInt(2)==ContactsContract.DisplayNameSources.EMAIL) null
                    else c.getString(0).safeLabel()
                add(if(name==null || name==number)number else "$name\n$number")
            }
        }
    } ?: emptyList()
}

internal fun Context.calendarRows(rules:org.json.JSONObject?=null,remindersOnly:Boolean=false):List<String> {
    if(remindersOnly && rules==null)return emptyList()
    val ids=rules?.let { selectedCalendars(it) }
    val now=System.currentTimeMillis()
    val columns=arrayOf(CalendarContract.Instances.BEGIN,Events.TITLE,Events.ACCESS_LEVEL,
        Events.ALL_DAY,Events.STATUS,Events.SELF_ATTENDEE_STATUS,Events.VISIBLE,Events.CALENDAR_DISPLAY_NAME,Events.CALENDAR_ID)
    val timed=DateFormat.getDateTimeInstance()
    // Android stores all-day dates as UTC midnight, independent of the device zone.
    val date=DateFormat.getDateInstance().apply { timeZone=TimeZone.getTimeZone("UTC") }
    val end=now+if(remindersOnly)15L*60000 else 30L*86400000
    return CalendarContract.Instances.query(contentResolver,columns,now,end).use { c->
        buildList {
            while(c.moveToNext()) {
                if(ids!=null && (c.isNull(7) || ids[c.getString(7)]!=c.getLong(8)))continue
                if(c.getInt(6)!=1 || c.getInt(4)==Events.STATUS_CANCELED ||
                    c.getInt(5)==CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED)continue
                val start=Date(c.getLong(0))
                if(remindersOnly){
                    if(start.time !in (now+1)..end || c.getInt(3)!=0 || c.isNull(2) ||
                        c.getInt(2) !in setOf(Events.ACCESS_DEFAULT,Events.ACCESS_PUBLIC) ||
                        rules?.optJSONArray(c.getString(7))?.optBoolean(1)!=true)continue
                    add("Upcoming event at "+DateFormat.getTimeInstance(DateFormat.SHORT).format(start))
                    break
                }
                val whenText=if(c.getInt(3)==1)date.format(start)+" · All day" else timed.format(start)
                val title=when {
                    c.isNull(2) -> "Busy"
                    c.getInt(2)==Events.ACCESS_DEFAULT || c.getInt(2)==Events.ACCESS_PUBLIC ->
                        c.getString(1).safeLabel() ?: "Calendar event"
                    else -> "Busy"
                }
                add("$whenText\n$title")
            }
        }
    }
}
