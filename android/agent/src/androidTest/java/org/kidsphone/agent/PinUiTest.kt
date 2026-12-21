package org.kidsphone.agent

import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import androidx.test.platform.app.InstrumentationRegistry
import java.security.SecureRandom
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Run once on a fresh, unpaired KidsPair AVD. No PIN crosses the process boundary. */
class PinUiTest {
    private val inst = InstrumentationRegistry.getInstrumentation()

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText().trim() }

    private fun onMain(block: () -> Boolean): Boolean {
        var result: Result<Boolean>? = null
        inst.runOnMainSync { result = runCatching(block) }
        return checkNotNull(result).getOrThrow()
    }

    private fun awaitIdle(activity: Main) {
        val deadline = SystemClock.elapsedRealtime() + 45000L
        while (onMain { activity.busy || !activity.hasWindowFocus() }) {
            check(SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(100)
        }
    }

    @Test fun foregroundRequiredForSetupAndUnlock() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("pinUi") == "yes")
        val c = inst.targetContext
        check(Build.MODEL.contains("sdk") && shell("getprop ro.kernel.qemu") == "1")
        check(shell("getprop ro.boot.qemu.avd_name") == "KidsPair")
        check(shell("dumpsys account").lineSequence().map { it.trim() }
            .filter { it.startsWith("Accounts:") }.toList() == listOf("Accounts: 0"))
        val prefs = c.prefs()
        check(prefs.all.isEmpty() && !c.active())
        val value = (10000000 + SecureRandom().nextInt(90000000)).toString()
        val activity = inst.startActivitySync(Intent(c, Main::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as Main
        fun cycle() {
            inst.callActivityOnPause(activity)
            check(activity.pin.isEmpty() && activity.confirm.isEmpty())
            inst.callActivityOnResume(activity)
        }
        fun submit(setup: Boolean, interrupt: Boolean, focusLoss: Boolean = false) {
            awaitIdle(activity)
            check(onMain {
                activity.pin = value
                activity.confirm = if (setup) value else ""
                activity.submitPin()
                check(activity.busy && activity.pin.isEmpty() && activity.confirm.isEmpty())
                // Do both callbacks in the submission turn so even a fast worker
                // cannot apply its result until the activity has resumed.
                if (interrupt) cycle()
                if (focusLoss) {
                    activity.onWindowFocusChanged(false)
                    activity.onWindowFocusChanged(true)
                }
                true
            })
            awaitIdle(activity)
        }
        try {
            awaitIdle(activity)
            check(onMain {
                check(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                activity.pin = value
                activity.confirm = value
                cycle()
                true
            })
            // Exercise an actual display transition in addition to deterministic callback races.
            val power = c.getSystemService(PowerManager::class.java)
            check(power.isInteractive && onMain {
                activity.pin = value
                activity.confirm = value
                true
            })
            try {
                shell("input keyevent KEYCODE_SLEEP")
                val limit = SystemClock.elapsedRealtime() + 15000L
                while (power.isInteractive || onMain { activity.pin.isNotEmpty() || activity.confirm.isNotEmpty() }) {
                    check(SystemClock.elapsedRealtime() < limit)
                    SystemClock.sleep(100)
                }
                check(onMain {
                    activity.pin = value
                    activity.confirm = value
                    activity.submitPin()
                    activity.pin = ""
                    activity.confirm = ""
                    !activity.busy && !power.isInteractive
                })
            } finally {
                shell("input keyevent KEYCODE_WAKEUP")
                shell("wm dismiss-keyguard")
            }
            awaitIdle(activity)
            check(!prefs.contains("verifier") && !c.active())
            submit(setup = true, interrupt = true)
            check(!prefs.contains("verifier") && !c.active())
            submit(setup = true, interrupt = false, focusLoss = true)
            check(!prefs.contains("verifier") && !c.active())
            submit(setup = true, interrupt = false)
            check(prefs.contains("verifier") && !c.active())
            check(onMain {
                activity.pin = value
                c.session(1)
                check(activity.pin.isEmpty() && activity.confirm.isEmpty())
                c.session(0)
                true
            })
            submit(setup = false, interrupt = true)
            check(!c.active())
            val remaining = prefs.getLong("retryElapsed", 0) - SystemClock.elapsedRealtime()
            check(remaining <= 3000L)
            if (remaining > 0) SystemClock.sleep(remaining + 100)
            submit(setup = false, interrupt = false)
            check(c.active() && prefs.getInt("minutes", 0) == 15)
            check(!prefs.contains("fails") && !prefs.contains("retryElapsed"))
        } finally {
            if (c.active()) c.session(0)
            inst.runOnMainSync { activity.finish() }
        }
        check(!c.active())
    }
}
