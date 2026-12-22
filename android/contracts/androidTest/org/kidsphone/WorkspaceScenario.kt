package org.kidsphone

import android.Manifest.permission.*
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry

/** Opt-in only. Local synthetic records remain on the disposable emulator. */
class WorkspaceScenario {
    private val launcher="org.kidsphone.launcher"
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private val ui=inst.uiAutomation

    private fun nodes(root:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = buildList {
        if(root!=null) {
            add(root)
            for(index in 0 until root.childCount)addAll(nodes(root.getChild(index)))
        }
    }

    private fun find(label:String):AccessibilityNodeInfo {
        val end=SystemClock.elapsedRealtime()+8000
        while(SystemClock.elapsedRealtime()<end) {
            val node=nodes(ui.rootInActiveWindow).firstOrNull {
                it.packageName==launcher && it.isVisibleToUser && it.text?.contains(label)==true
            }
            if(node!=null)return node
            Thread.sleep(150)
        }
        error("Missing synthetic view: $label")
    }

    private fun tap(label:String) {
        var node=find(label)
        while(!node.isClickable)node=checkNotNull(node.parent)
        check(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private lateinit var phoneUri:android.net.Uri
    private lateinit var eventUri:android.net.Uri

    private fun fixture() {
        val resolver=c.contentResolver
        fun insert(uri:android.net.Uri,values:ContentValues)=
            ContentUris.parseId(checkNotNull(resolver.insert(uri,values)))
        var raw=insert(ContactsContract.RawContacts.CONTENT_URI,ContentValues().apply {
            putNull("account_name")
            putNull("account_type")
        })
        fun field(mime:String,value:String):Long {
            return insert(ContactsContract.Data.CONTENT_URI,ContentValues().apply {
                put("raw_contact_id",raw)
                put("mimetype",mime)
                put("data1",value)
            })
        }
        field(ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,"Demo Book")
        phoneUri=ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI,
            field(ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,"5550182"))
        field(ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,"Private Email Field")
        raw=insert(ContactsContract.RawContacts.CONTENT_URI,ContentValues().apply {
            putNull("account_name")
            putNull("account_type")
        })
        field(ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,"hidden@example.org")
        field(ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,"5550183")
        val local=CalendarContract.ACCOUNT_TYPE_LOCAL
        val uri=CalendarContract.Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER,"true")
            .appendQueryParameter("account_name","Demo").appendQueryParameter("account_type",local).build()
        fun calendar(name:String,visible:Int)=insert(uri,ContentValues().apply {
            put("account_name","Demo")
            put("account_type",local)
            put("name",name)
            put("calendar_displayName",name)
            put("calendar_access_level",CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put("ownerAccount","Demo")
            put("visible",visible)
            put("sync_events",1)
        })
        val calendar=calendar("Demo",1)
        val hidden=calendar("Hidden",0)
        val now=System.currentTimeMillis()
        fun event(title:String,access:Int,hour:Long,allDay:Boolean=false,
                  id:Long=calendar,canceled:Boolean=false):Long {
            val start=if(allDay)(now/86400000+1)*86400000 else now+hour*3600000
            return insert(CalendarContract.Events.CONTENT_URI,ContentValues().apply {
                put("accessLevel",access)
                put("calendar_id",id)
                if(canceled)put("eventStatus",CalendarContract.Events.STATUS_CANCELED)
                put("eventTimezone","UTC")
                put("allDay",if(allDay)1 else 0)
                put("dtstart",start)
                put("dtend",start+if(allDay)86400000 else 3600000)
                put("title",title)
                put("description","Private Description")
                put("eventLocation","Private Room")
            })
        }
        eventUri=ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI,
            event("Demo Class",CalendarContract.Events.ACCESS_DEFAULT,1))
        event("Private Appointment",CalendarContract.Events.ACCESS_PRIVATE,2)
        event("Confidential Appointment",CalendarContract.Events.ACCESS_CONFIDENTIAL,3)
        event("hidden@example.org",CalendarContract.Events.ACCESS_PUBLIC,4)
        event("Hidden Calendar",CalendarContract.Events.ACCESS_PUBLIC,5,id=hidden)
        event("Canceled Event",CalendarContract.Events.ACCESS_PUBLIC,6,canceled=true)
        event("School Holiday",CalendarContract.Events.ACCESS_PUBLIC,0,true)
    }

    private fun update(label:String) {
        // Simulate local provider changes while the read-only list is on screen.
        ui.adoptShellPermissionIdentity(WRITE_CONTACTS,WRITE_CALENDAR,READ_CONTACTS,READ_CALENDAR)
        try {
            val rows=if(label=="Contacts")
                c.contentResolver.update(phoneUri,ContentValues().apply { put("data1","5550184") },null,null)
            else c.contentResolver.update(eventUri,ContentValues().apply {
                put("accessLevel",CalendarContract.Events.ACCESS_PRIVATE)
            },null,null)
            check(rows==1)
        } finally { ui.dropShellPermissionIdentity() }
        val end=SystemClock.elapsedRealtime()+8000
        while(SystemClock.elapsedRealtime()<end) {
            val values=nodes(ui.rootInActiveWindow).map { it.text?.toString().orEmpty() }
            if(label=="Contacts") {
                if(values.any { "5550184" in it } && values.none { "5550182" in it })return
            } else if(values.count { "Busy" in it }>=3 && values.none { "Demo Class" in it })return
            Thread.sleep(150)
        }
        error("Stale $label view")
    }

    fun run(start:()->Unit, recreate:()->Unit, verifyMode:()->Unit, verifyAgenda:()->Unit) {
        check(Build.MODEL.contains("sdk") || Build.FINGERPRINT.contains("generic"))
        fun shell(command:String)=ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))
            .bufferedReader().use { it.readText().trim() }
        check(shell("getprop ro.kernel.qemu")=="1" && shell("getprop ro.boot.qemu.avd_name")=="KidsPair")
        check(shell("dumpsys account").lineSequence().map { it.trim() }
            .filter { it.startsWith("Accounts:") }.toList()==listOf("Accounts: 0"))
        val declared=c.packageManager.getPackageInfo(launcher,PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty()
        check(WRITE_CONTACTS !in declared)
        // Calendar writes require a distinct parent opt-in in addition to a write policy.
        check(c.packageManager.checkPermission(WRITE_CALENDAR,launcher)==PackageManager.PERMISSION_DENIED)
        verifyMode()
        ui.adoptShellPermissionIdentity(WRITE_CALENDAR,WRITE_CONTACTS,READ_CONTACTS,READ_CALENDAR)
        try { fixture() } finally { ui.dropShellPermissionIdentity() }
        start()
        find("KIDS PHONE")
        for((permission,label) in listOf(READ_CALENDAR to "Calendar",READ_CONTACTS to "Contacts")) {
            if(c.packageManager.checkPermission(permission,launcher)==PackageManager.PERMISSION_DENIED) {
                tap(label)
                find("Ask a parent to finish setup")
                check(c.packageManager.checkPermission(permission,launcher)==PackageManager.PERMISSION_DENIED)
            }
        }
        for(permission in listOf(READ_CALENDAR,READ_CONTACTS))
            ui.grantRuntimePermission(launcher,permission)
        check(c.packageManager.checkPermission(WRITE_CONTACTS,launcher)==PackageManager.PERMISSION_DENIED)
        check(c.packageManager.checkPermission(WRITE_CALENDAR,launcher)==PackageManager.PERMISSION_DENIED)
        recreate()
        find("KIDS PHONE")
        for((label,expected) in listOf("Contacts" to "Demo Book","Calendar" to "Demo Class")){
            tap(label)
            val row=find(expected)
            verifyMode()
            if(label=="Contacts")check(row.text.contains("5550182"))
            check(!row.isEditable && !row.isClickable && !row.isLongClickable)
            if(label=="Contacts")find("5550183") else {
                find("Busy")
                verifyAgenda()
            }
            for(secret in listOf("Private Email Field","Private Description","Private Room",
                "hidden@example.org","Private Appointment","Confidential Appointment"))
                check(nodes(checkNotNull(ui.rootInActiveWindow)).none { it.text?.contains(secret)==true })
            update(label)
            verifyMode()
            tap("Back home")
            find("Phone")
        }
    }
}
