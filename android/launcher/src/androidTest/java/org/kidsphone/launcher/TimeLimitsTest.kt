package org.kidsphone.launcher

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

class TimeLimitsTest {
    @Test fun usagePermissionAndSchedule() {
        val mode=InstrumentationRegistry.getArguments().getString("usage")
        assumeTrue(mode!=null)
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val app="org.example.reader"
        val settings=JSONObject().put("apps",JSONObject().put(app,"allow"))
            .put("weekday",60).put("weekend",90).put("individual",20)
            .put("weekdayStart","00:00").put("weekendStart","00:00").put("end","23:59:59.999999999")
        val snapshot=Snapshot(settings=settings)
        if(mode=="deny") {
            check(!c.hasUsageAccess())
            check(c.remainingTime(snapshot).isEmpty())
            return
        }
        check(c.hasUsageAccess())
        check(c.remainingTime(snapshot)[app]==1200L)
        settings.put("end","00:00")
        check(c.remainingTime(snapshot)[app]==0L)
        check(c.remainingTime(snapshot.copy(parent=true)).isEmpty())
        check(!snapshot.allows("unapproved"))
    }
}
