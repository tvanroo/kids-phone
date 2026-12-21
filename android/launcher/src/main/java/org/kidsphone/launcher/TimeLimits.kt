package org.kidsphone.launcher

import android.content.Context
import java.time.ZonedDateTime
import org.kidsphone.*

fun Context.hasUsageAccess() = hasBudgetAccess()

fun Context.remainingTime(snapshot:Snapshot):Map<String,Long> {
    if(snapshot.parent) return emptyMap()
    val now=ZonedDateTime.now()
    return budgetSeconds(snapshot.settings,now,schoolApplies(snapshot,now),snapshot.parentUsage,checkpoint=true,inherited=snapshot.usageCheckpoint)
}

internal fun Context.schoolApplies(snapshot:Snapshot, now:ZonedDateTime):Boolean =
    schoolApplies(snapshot.settings,now,background=false)
