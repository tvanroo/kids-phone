package org.kidsphone.launcher

import android.Manifest.permission.*
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in only. Local synthetic records remain on the disposable emulator. */
class WorkspaceTest {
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
                it.packageName==c.packageName && it.isVisibleToUser && it.text?.contains(label)==true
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

    private fun fixture() {
        val resolver=c.contentResolver
        fun insert(uri:android.net.Uri,values:ContentValues)=
            ContentUris.parseId(checkNotNull(resolver.insert(uri,values)))
        val raw=insert(ContactsContract.RawContacts.CONTENT_URI,ContentValues().apply {
            putNull("account_name")
            putNull("account_type")
        })
        fun field(mime:String,value:String) {
            insert(ContactsContract.Data.CONTENT_URI,ContentValues().apply {
                put("raw_contact_id",raw)
                put("mimetype",mime)
                put("data1",value)
            })
        }
        field(ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,"Demo Book")
        field(ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,"5550182")
        field(ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,"Private Email Field")
        val local=CalendarContract.ACCOUNT_TYPE_LOCAL
        val uri=CalendarContract.Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER,"true")
            .appendQueryParameter("account_name","Demo").appendQueryParameter("account_type",local).build()
        val calendar=insert(uri,ContentValues().apply {
            put("account_name","Demo")
            put("account_type",local)
            put("name","Demo")
            put("calendar_displayName","Demo")
            put("calendar_access_level",CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put("ownerAccount","Demo")
            put("visible",1)
            put("sync_events",1)
        })
        val now=System.currentTimeMillis()
        insert(CalendarContract.Events.CONTENT_URI,ContentValues().apply {
            put("calendar_id",calendar)
            put("eventTimezone","UTC")
            put("dtstart",now+3600000L)
            put("dtend",now+7200000L)
            put("title","Demo Class")
            put("description","Private Description")
            put("eventLocation","Private Room")
        })
    }

    @Test fun localProviderViews() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("workspaceTest")=="disposable")
        check(Build.MODEL.contains("sdk") || Build.FINGERPRINT.contains("generic"))
        val declared=c.packageManager.getPackageInfo(c.packageName,PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty()
        check(WRITE_CALENDAR !in declared && WRITE_CONTACTS !in declared)
        check(!c.snapshot().parent)
        ui.adoptShellPermissionIdentity(WRITE_CALENDAR,WRITE_CONTACTS,READ_CONTACTS,READ_CALENDAR)
        try { fixture() } finally { ui.dropShellPermissionIdentity() }
        val home=inst.startActivitySync(Intent(c,Home::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        find("KIDS PHONE")
        for((permission,label) in listOf(READ_CALENDAR to "Calendar",READ_CONTACTS to "Contacts")) {
            if(c.checkSelfPermission(permission)==PackageManager.PERMISSION_DENIED) {
                tap(label)
                find("Ask a parent to finish setup")
                check(c.checkSelfPermission(permission)==PackageManager.PERMISSION_DENIED)
            }
        }
        for(permission in listOf(READ_CALENDAR,READ_CONTACTS))
            ui.grantRuntimePermission(c.packageName,permission)
        check(c.checkSelfPermission(WRITE_CONTACTS)==PackageManager.PERMISSION_DENIED)
        check(c.checkSelfPermission(WRITE_CALENDAR)==PackageManager.PERMISSION_DENIED)
        inst.runOnMainSync { home.recreate() }
        find("KIDS PHONE")
        for((label,expected) in listOf("Contacts" to "Demo Book","Calendar" to "Demo Class")){
            tap(label)
            val row=find(expected)
            if(label=="Contacts")check(row.text.contains("5550182"))
            check(!row.isEditable && !row.isClickable && !row.isLongClickable)
            for(secret in listOf("Private Email Field","Private Description","Private Room"))
                check(nodes(checkNotNull(ui.rootInActiveWindow)).none { it.text?.contains(secret)==true })
            tap("Back home")
            find("Phone")
        }
    }
}
