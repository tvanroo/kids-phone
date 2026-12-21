package org.kidsphone.agent

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.security.SecureRandom
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Each run has private fixture preferences. The agent enrollment store is never modified. */
class PinStateTest {
    @Test fun staleAndInterruptedChecks() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("pinState")=="yes")
        val target=InstrumentationRegistry.getInstrumentation().targetContext
        check(Build.MODEL.contains("sdk") && !target.prefs().contains("hosts") && !target.active())
        val store=target.getSharedPreferences("pin-state-"+SystemClock.elapsedRealtimeNanos(),Context.MODE_PRIVATE)
        var failNext=false
        val state=object:SharedPreferences by store {
            override fun edit():SharedPreferences.Editor {
                val edit=store.edit()
                return object:SharedPreferences.Editor by edit {
                    override fun putLong(key:String?,value:Long)=apply { edit.putLong(key,value) }
                    override fun putInt(key:String?,value:Int)=apply { edit.putInt(key,value) }
                    override fun remove(key:String?)=apply { edit.remove(key) }
                    override fun commit():Boolean {
                        val written=edit.commit()
                        if(!failNext)return written
                        failNext=false
                        return false
                    }
                }
            }
        }
        val c=object:ContextWrapper(target) {
            override fun getSharedPreferences(name:String,mode:Int):SharedPreferences =
                if(name=="private")state else target.getSharedPreferences("pin-state-test-$name",mode)
        }
        val pin=(10000000+SecureRandom().nextInt(90000000)).toString()
        val setup=c.preparePin(pin,pin)
        check(!state.contains("verifier"))
        setup.finish()
        check(runCatching { setup.finish() }.isFailure)
        val stale=c.preparePin(pin,"")
        c.session(1)
        c.session(0)
        check(runCatching { stale.finish() }.isFailure && !c.active())
        check(state.getInt("fails",0)==1)
        SystemClock.sleep(c.pinRetrySeconds()*1000)
        val valid=c.preparePin(pin,"")
        // Model a grant write that updates in-memory preferences before returning false.
        failNext=true
        check(runCatching { valid.finish() }.isFailure && !failNext)
        check(!c.active() && store.getInt("minutes",-1)==0)
        check(runCatching { valid.finish() }.isFailure)
        check(!target.active())
    }
}
