package org.kidsphone.launcher

import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecoveryWindowTest {
    @Test fun exposeFallback() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("windowTest") == "disposable")
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        // The fallback retries Home three times before staying on screen.
        // Bring its existing task forward again to exercise the real retry cap.
        repeat(5) {
            context.startActivity(Intent(context, KioskBase::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Thread.sleep(1100)
        }
        Thread.sleep(4500)
    }
}
