package org.kidsphone.launcher

import android.app.Activity
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.kidsphone.WorkspaceScenario

class WorkspaceTest {
    @Test fun workspaceRequiresLivePolicy(){
        val legacy=Snapshot(settings=org.json.JSONObject("""{"schema":1,"revision":1,"apps":{},"numbers":[]}"""))
        val studio=Snapshot(settings=org.json.JSONObject(legacy.settings.toString()).put("currentPeriod","Everyday"))
        for(view in listOf("Calendar","Contacts")){
            check(!Snapshot().workspaceAllowed(view))
            check(!legacy.sameWorkspace(Snapshot(),view))
            check(legacy.workspaceAllowed(view))
            check(!studio.workspaceAllowed(view))
            check(Snapshot(parent=true).workspaceAllowed(view))
        }
        studio.settings.put("localDirectory",true)
        check(studio.workspaceAllowed("Contacts"))
        check(!legacy.sameWorkspace(studio,"Contacts"))
        studio.settings.put("calendarRules",org.json.JSONObject())
        check(!studio.workspaceAllowed("Calendar"))
    }

    @Test fun allowedEvent(){
        assumeTrue(InstrumentationRegistry.getArguments().getString("calendarWrite")=="disposable")
        val inst=InstrumentationRegistry.getInstrumentation()
        val c=inst.targetContext
        check(android.os.Build.MODEL.contains("sdk"))
        val ui=inst.uiAutomation
        fun shell(command:String)=android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))
            .bufferedReader().use { it.readText().trim() }
        check(shell("getprop ro.boot.qemu.avd_name")=="KidsPair")
        check(shell("dumpsys account").lineSequence().map { it.trim() }
            .filter { it.startsWith("Accounts:") }.toList()==listOf("Accounts: 0"))
        val rules=c.snapshot().settings.getJSONObject("calendarRules")
        check(rules.getJSONArray("Demo").getString(0)=="write")
        check(c.checkSelfPermission(android.Manifest.permission.WRITE_CALENDAR)==0)
        val start=java.time.LocalDateTime.now().plusDays(1)
        check(runCatching { c.createCalendarEvent("Hidden","Unavailable",start) }.isFailure)
        c.createCalendarEvent("Demo","Synthetic event",start)
        check(c.calendarRows(rules).any { it.endsWith("Synthetic event") })
        val original=c.editableEvents("Demo").single { it.title=="Synthetic event" }
        check(runCatching { c.createCalendarEvent("Hidden","Wrong calendar",start,original) }.isFailure)
        c.createCalendarEvent("Demo","Updated event",start.plusHours(1),original)
        check(runCatching { c.createCalendarEvent("Demo","Stale edit",start,original) }.isFailure)
        val changed=c.editableEvents("Demo").single { it.id==original.id }
        check(changed.title=="Updated event" && changed.end-changed.start==original.end-original.start)
        val reminders=org.json.JSONObject("""{"Demo":["read",true]}""")
        check(c.calendarRows(reminders,true).isEmpty())
        c.createCalendarEvent("Demo","Synthetic reminder",java.time.LocalDateTime.now().plusMinutes(10))
        check(c.calendarRows(rules,true).isEmpty())
        check(c.calendarRows(org.json.JSONObject(),true).isEmpty())
        val prompt=c.calendarRows(reminders,true).single()
        check(prompt.startsWith("Upcoming event at ") && "Synthetic" !in prompt)
    }

    @Test fun localProviderViews() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("workspaceTest")=="disposable")
        val inst=InstrumentationRegistry.getInstrumentation()
        val c=inst.targetContext
        lateinit var home:Activity
        WorkspaceScenario().run(
            start={ home=inst.startActivitySync(Intent(c,Home::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
            recreate={ inst.runOnMainSync { home.recreate() } },
            verifyMode={ check(!c.snapshot().parent) },
            verifyAgenda={
                val agenda=c.calendarRows()
                check(c.calendarRows(org.json.JSONObject()).isEmpty())
                val selected=org.json.JSONObject("""{"Demo":["read",false]}""")
                check(c.calendarRows(selected)==agenda)
                check(runCatching { c.createCalendarEvent("Demo","Blocked",java.time.LocalDateTime.now().plusDays(1)) }.isFailure)
                check(agenda.count { it.endsWith("Busy") }==2)
                check(agenda.any { "All day" in it && "School Holiday" in it })
                check(agenda.any { it.endsWith("Calendar event") })
                check(agenda.none { "Canceled Event" in it || "Hidden Calendar" in it })
                check(agenda.none { "@" in it || "Private" in it || "Confidential" in it })
            }
        )
    }
}
