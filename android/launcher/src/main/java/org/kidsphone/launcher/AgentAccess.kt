package org.kidsphone.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle

private const val AGENT = "org.kidsphone.agent"
private const val POLICY = "org.kidsphone.policy"

// The signature permission protects the Agent from callers. Verify the other
// direction as well, including when the two packages are installed separately.
internal fun Context.requireAgent() {
    check(packageManager.checkSignatures(packageName, AGENT) == PackageManager.SIGNATURE_MATCH)
}

internal fun Context.agentIntent(): Intent {
    requireAgent()
    return Intent().setClassName(AGENT, "org.kidsphone.agent.Main")
}

internal fun Context.callAgent(method: String, arg: String?, extras: Bundle?): Bundle? {
    requireAgent()
    check(packageManager.resolveContentProvider(POLICY, 0)?.packageName == AGENT)
    return requireNotNull(contentResolver.acquireUnstableContentProviderClient(POLICY)).use {
        // Recheck after acquisition and use only the bound client for this operation.
        requireAgent()
        check(packageManager.resolveContentProvider(POLICY, 0)?.packageName == AGENT)
        it.call(method, arg, extras)
    }
}
