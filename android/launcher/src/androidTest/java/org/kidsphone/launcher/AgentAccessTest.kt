package org.kidsphone.launcher

import android.content.pm.PackageManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test

class AgentAccessTest {
    @Test fun verifyPair() {
        val expected = InstrumentationRegistry.getArguments().getString("agentState")
        assumeTrue(expected in listOf("missing", "mismatch", "matched"))
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        val signature = c.packageManager.checkSignatures(c.packageName, "org.kidsphone.agent")
        when (expected) {
            "matched" -> {
                check(signature == PackageManager.SIGNATURE_MATCH)
                check(c.agentIntent().component?.packageName == "org.kidsphone.agent")
                check(c.callAgent("read", null, null)?.containsKey("policy") == true)
                return
            }
            "mismatch" -> check(signature == PackageManager.SIGNATURE_NO_MATCH)
            else -> check(signature == PackageManager.SIGNATURE_UNKNOWN_PACKAGE)
        }
        check(runCatching { c.agentIntent() }.exceptionOrNull() is IllegalStateException)
        check(runCatching { c.callAgent("read", null, null) }.exceptionOrNull() is IllegalStateException)
        val state = c.snapshot()
        check(!state.parent && !state.owner && state.settings.length() == 0 && state.periods.length() == 0)
    }
}
