package org.kidsphone.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import org.json.JSONObject
import org.kidsphone.agentPackage
import org.kidsphone.policyAuthority

data class Snapshot(
    val parent: Boolean = false,
    val settings: JSONObject = JSONObject(),
    val periods: JSONObject = JSONObject(),
    val owner: Boolean = false,
    val parentStart: Long = 0,
    val parentDeadline: Long = 0,
    val parentUsage: LongArray = longArrayOf(),
    val usageCheckpoint: String? = null,
    val incomingCallsHidden: Boolean = false
)

fun Context.snapshotOrNull(foreground: Boolean = false): Snapshot? = runCatching {
    // Keep Home alive if the agent process exits mid-read. Acquire a fresh client on each read.
    val b = requireNotNull(callAgent("read", if (foreground) "foreground" else null, null))
    Snapshot(
        b.getBoolean("parent"),
        JSONObject(b.getString("policy")!!),
        JSONObject(b.getString("periods") ?: "{}"),
        b.getBoolean("owner"),
        b.getLong("parentStart"),
        b.getLong("parentDeadline"),
        b.getLongArray("parentUsage") ?: longArrayOf(),
        b.getString("usageCheckpoint"),
        b.getBoolean("incomingCallsHidden")
    )
}.getOrNull()

fun Context.snapshot(foreground: Boolean = false): Snapshot = snapshotOrNull(foreground) ?: Snapshot()

// The signature permission protects the Agent from callers. Verify the other
// direction as well, including when the two packages are installed separately.
internal fun Context.requireAgent() {
    check(packageManager.checkSignatures(packageName, agentPackage()) == PackageManager.SIGNATURE_MATCH)
}

internal fun Context.agentIntent(): Intent {
    requireAgent()
    return Intent().setClassName(agentPackage(), "org.kidsphone.agent.Main")
}

internal fun Context.callAgent(method: String, arg: String?, extras: Bundle?): Bundle? {
    requireAgent()
    val authority = policyAuthority()
    val agent = agentPackage()
    check(packageManager.resolveContentProvider(authority, 0)?.packageName == agent)
    return requireNotNull(contentResolver.acquireUnstableContentProviderClient(authority)).use {
        // Recheck after acquisition and use only the bound client for this operation.
        requireAgent()
        check(packageManager.resolveContentProvider(authority, 0)?.packageName == agent)
        it.call(method, arg, extras)
    }
}
