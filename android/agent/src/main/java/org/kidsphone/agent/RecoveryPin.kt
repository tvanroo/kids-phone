package org.kidsphone.agent

import android.content.Context
import android.os.SystemClock
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import java.security.MessageDigest


private fun derive(pin:String,salt:String):String {
    val spec=PBEKeySpec(pin.toCharArray(),salt.toByteArray(),600000,256)
    return try { android.util.Base64.encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(spec).encoded,android.util.Base64.NO_WRAP) } finally {spec.clearPassword()}
}

private const val MAX_FAILURES=10
private fun delayMillis(count:Int)=1000L shl count.coerceIn(1,MAX_FAILURES)

private fun Context.retryMillis(now:Long,currentBoot:Int):Long {
    val p=prefs()
    val failures=p.getInt("fails",0)
    if(failures==0)return 0
    // Use only elapsed time. A new boot starts the full charged interval at boot.
    val delay=delayMillis(failures)
    val end=if(p.getInt("retryBoot",-2)==currentBoot)p.getLong("retryElapsed",delay) else delay
    return (end-now).coerceAtLeast(0)
}

internal fun Context.pinRetrySeconds():Long =
    (retryMillis(SystemClock.elapsedRealtime(),boot())+999L)/1000L

/** A completed calculation is single use. Only the original foreground screen may finish it. */
internal class PinResult(private var action:(()->String)?) {
    @Synchronized fun finish():String {
        val run=checkNotNull(action)
        action=null
        return run()
    }
}

private val attempts=Any()

internal fun Context.preparePin(pin:String,confirm:String):PinResult {
    if(!pin.matches(Regex("[0-9]{8,16}")))return PinResult { "Use 8 to 16 digits." }
    val p=prefs()
    val currentBoot=boot()
    check(currentBoot>=0 && !active())
    val started=SystemClock.elapsedRealtime()
    val sessionStart=p.getLong("start",-1)
    val verifier=p.getString("verifier",null)
    val salt:String
    val count:Int
    val deadline:Long
    synchronized(attempts) {
        check(p.getString("verifier",null)==verifier)
        if(verifier==null) {
            check(!p.contains("hosts") && !p.contains("policy") && !p.contains("salt"))
            if(pin!=confirm)return PinResult { "The two PINs must match." }
            salt=randomHex(16)
            count=0
            deadline=0L
        } else {
            if(retryMillis(started,currentBoot)>0)return PinResult { "Try again later" }
            salt=requireNotNull(p.getString("salt",null))
            count=p.getInt("fails",0).coerceIn(0,MAX_FAILURES-1)+1
            deadline=started+delayMillis(count)
            // Persist the attempt before expensive verification, even if the process exits.
            check(p.edit().putInt("fails",count).putInt("retryBoot",currentBoot)
                .putLong("retryElapsed",deadline).remove("retry").commit())
        }
    }
    val hash=derive(pin,salt)
    if(verifier!=null && !MessageDigest.isEqual(hash.toByteArray(),verifier.toByteArray())) {
        synchronized(attempts) {
            if(p.getLong("retryElapsed",-1)==deadline && p.getInt("fails",0)==count)
                check(p.edit().putLong("retryElapsed",SystemClock.elapsedRealtime()+delayMillis(count)).commit())
        }
        return PinResult { "Access denied" }
    }
    return PinResult {
        synchronized(attempts) {
            check(currentBoot==boot() && SystemClock.elapsedRealtime()-started in 0L..30000L)
            check(p.getString("verifier",null)==verifier && p.getLong("start",-1)==sessionStart && !active())
            if(verifier==null) {
                check(!p.contains("hosts") && !p.contains("policy") && !p.contains("salt"))
                check(p.edit().putString("salt",salt).putString("verifier",hash).commit())
                "Recovery PIN saved. Unlock to pair before handoff."
            } else {
                check(p.getString("salt",null)==salt && p.getInt("fails",0)==count &&
                    p.getLong("retryElapsed",-1)==deadline && p.getInt("retryBoot",-1)==currentBoot)
                openOfflineSession(sessionStart)
                "Parent session active"
            }
        }
    }
}
