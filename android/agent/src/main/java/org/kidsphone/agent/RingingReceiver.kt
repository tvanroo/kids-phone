package org.kidsphone.agent

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.telecom.TelecomManager
import android.telephony.TelephonyManager

internal fun Context.phoneStateAccess() =
    checkSelfPermission(Manifest.permission.READ_PHONE_STATE)==PackageManager.PERMISSION_GRANTED

// Lock task suppresses heads-up notifications. Ask Telecom to show its own UI.
// Do not read caller identity, answer calls or change notification restrictions.
class RingingReceiver:BroadcastReceiver(){
    private fun eligible(c:Context)=c.phoneStateAccess() && c.owner() &&
        c.prefs().getBoolean("managedKiosk",false) && !c.active()

    override fun onReceive(context:Context,intent:Intent){
        if(intent.action!=TelephonyManager.ACTION_PHONE_STATE_CHANGED ||
            intent.getStringExtra(TelephonyManager.EXTRA_STATE)!=TelephonyManager.EXTRA_STATE_RINGING ||
            !eligible(context))return
        // Telecom may still be binding the dialer when ringing is first broadcast.
        val pending=goAsync()
        val handler=Handler(Looper.getMainLooper())
        val posted=handler.postDelayed({
            try {
                if(eligible(context)){
                    // Aggregate state covers either SIM, without selecting a subscription.
                    @Suppress("DEPRECATION")
                    val state=context.getSystemService(TelephonyManager::class.java)?.callState
                    if(state==TelephonyManager.CALL_STATE_RINGING)
                        context.getSystemService(TelecomManager::class.java)?.showInCallScreen(false)
                }
            } catch(_:SecurityException) {
                // Access can be revoked between checking and calling Telecom.
            } catch(_:UnsupportedOperationException) {
                // A vendor may omit Telecom support.
            } finally { pending.finish() }
        },1200)
        if(!posted)pending.finish()
    }
}
