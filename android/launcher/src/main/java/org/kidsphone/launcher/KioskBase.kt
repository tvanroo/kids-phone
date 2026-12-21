package org.kidsphone.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout

/** Independent bottom task. If Home dies, Android can resume this screen inside lock task. */
class KioskBase:Activity() {
    companion object {
        const val RELEASE="org.kidsphone.launcher.RELEASE"
    }

    // Never trust an intent alone. Android may recreate this task with an
    // old release intent long after the parent session expired.
    private var releasing=false
    private fun releaseParent(request:Intent) {
        if(request.action!=RELEASE || !snapshot().parent) return
        if(runCatching { stopLockTask() }.isFailure)return
        // Android can still clear the old Main task asynchronously after
        // stopLockTask returns. Keep this base visible through that transition.
        releasing=true
        window.decorView.removeCallbacks(retry)
        window.decorView.postDelayed({
            if(!isFinishing && !isDestroyed) {
                if(snapshot().parent)runCatching {
                    startActivity(Intent().setClassName("org.kidsphone.agent","org.kidsphone.agent.Main")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }
                finish()
            }
        },350)
    }

    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        releaseParent(intent)
    }

    private fun home() {
        if(releasing || isFinishing || isDestroyed) return
        runCatching {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setClass(this,Home::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
    }

    override fun onCreate(saved:Bundle?) {
        super.onCreate(saved)
        releaseParent(intent)
        if(isFinishing) return
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContentView(LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER
            addView(Button(context).apply { text="Return to Kids Phone"; setOnClickListener { home() } })
            addView(Button(context).apply {
                text="Phone"
                setOnClickListener {
                    val dialer=getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage
                    if(dialer!=null) runCatching { startActivity(Intent(Intent.ACTION_DIAL).setPackage(dialer)) }
                }
            })
            addView(Button(context).apply {
                text="Parent access"
                setOnClickListener {
                    runCatching { startActivity(Intent().setClassName("org.kidsphone.agent","org.kidsphone.agent.Main")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }
                }
            })
        })
    }

    // Wait until this task is actually foreground before launching Home.
    // A process starting during a task transition may lose the first launch.
    private var attempts=0
    private var since=0L
    private val retry=Runnable { if(hasWindowFocus()) home() }

    override fun onWindowFocusChanged(hasFocus:Boolean) {
        super.onWindowFocusChanged(hasFocus)
        window.decorView.removeCallbacks(retry)
        if(hasFocus && !releasing && !isFinishing) {
            val now=android.os.SystemClock.elapsedRealtime()
            if(now-since>15000L) attempts=0
            if(attempts==0) since=now
            // Keep phone and parent controls accessible if Home repeatedly crashes.
            if(++attempts>3) return
            home()
            window.decorView.postDelayed(retry,1500)
        }
    }

    override fun onDestroy() {
        window.decorView.removeCallbacks(retry)
        super.onDestroy()
    }
}
