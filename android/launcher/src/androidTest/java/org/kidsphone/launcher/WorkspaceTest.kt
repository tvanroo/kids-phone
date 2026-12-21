package org.kidsphone.launcher

import android.app.Activity
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.kidsphone.WorkspaceScenario

class WorkspaceTest {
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
                check(agenda.count { it.endsWith("Busy") }==2)
                check(agenda.any { "All day" in it && "School Holiday" in it })
                check(agenda.any { it.endsWith("Calendar event") })
                check(agenda.none { "Canceled Event" in it || "Hidden Calendar" in it })
                check(agenda.none { "@" in it || "Private" in it || "Confidential" in it })
            }
        )
    }
}
