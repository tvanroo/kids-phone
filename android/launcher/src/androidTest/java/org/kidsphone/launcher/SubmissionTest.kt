package org.kidsphone.launcher

import android.app.Activity
import android.app.PendingIntent
import android.os.Build
import android.os.SystemClock
import android.provider.Telephony.Sms
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Uses the emulator SMS provider and real PendingIntents. No call to a carrier transport. */
class SubmissionTest {
    @Test fun multipart() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("submission")=="disposable")
        check(Build.MODEL.contains("sdk"))
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val state=c.snapshot()
        val line=requireNotNull(selectedSmsLine())
        val target="+1"+"2025550100"
        check(!state.parent && state.allows(target) && c.hasSmsRole() && c.hasSendPermission())
        fun type(text:String):Int? {
            return c.contentResolver.query(Sms.CONTENT_URI,arrayOf(Sms.TYPE,Sms.ADDRESS,Sms.SUBSCRIPTION_ID),
                "body=?",arrayOf(text),null)!!.use { rows ->
                if(!rows.moveToFirst())return@use null
                check(rows.count==1 && rows.getString(1)==target && rows.getInt(2)==line)
                rows.getInt(0)
            }
        }
        fun awaitType(text:String,expected:Int) {
            val deadline=SystemClock.elapsedRealtime()+5000
            while(type(text)!=expected){
                check(SystemClock.elapsedRealtime()<deadline)
                SystemClock.sleep(80)
            }
        }
        fun deliver(callback:PendingIntent,code:Int){
            val finished=CountDownLatch(1)
            callback.send(c,code,null,{_,_,_,_,_->finished.countDown()},null)
            check(finished.await(15,TimeUnit.SECONDS))
        }
        val denied=UUID.randomUUID().toString()
        var dispatched=false
        for((recipient,subscription) in listOf(target to (line+1),target to -1,("+1"+"2025550101") to line)){
            check(runCatching {
                c.submitSms(recipient,denied,state,subscription){_,_,_,_-> dispatched=true }
            }.isFailure)
            check(!dispatched && type(denied)==null)
        }
        for(fail in listOf(false,true)){
            val text=UUID.randomUUID().toString()+"x".repeat(330)
            val results=mutableListOf<PendingIntent>()
            c.submitSms(target,text,state,line){manager,number,parts,callbacks->
                check(manager.subscriptionId==line && number==target)
                check(parts.size>1 && parts.size==callbacks.size && parts.joinToString("")==text)
                results.addAll(callbacks)
            }
            check(results.size>=2 && type(text)==Sms.MESSAGE_TYPE_OUTBOX)
            val first=results.removeAt(results.lastIndex)
            deliver(first,if(fail)Activity.RESULT_CANCELED else Activity.RESULT_OK)
            if(fail)awaitType(text,Sms.MESSAGE_TYPE_FAILED)
            check(runCatching { first.send(Activity.RESULT_OK) }.exceptionOrNull() is PendingIntent.CanceledException)
            if(!fail)check(type(text)==Sms.MESSAGE_TYPE_OUTBOX)
            for((index,callback) in results.withIndex()){
                deliver(callback,Activity.RESULT_OK)
                if(fail)check(type(text)==Sms.MESSAGE_TYPE_FAILED)
                else if(index<results.lastIndex)check(type(text)==Sms.MESSAGE_TYPE_OUTBOX)
            }
            awaitType(text,if(fail)Sms.MESSAGE_TYPE_FAILED else Sms.MESSAGE_TYPE_SENT)
            val row=c.messages(state).single { it.text.endsWith(text) }
            check(row.text.startsWith(if(fail)"Send failed" else "To ") && row.replyTo==null)
        }
        // A modem can report all parts in one burst. Wait for all broadcasts,
        // without serializing their submission or assuming completion order.
        for(attempt in 0..2){
            val text=UUID.randomUUID().toString()+"y".repeat(360)
            val results=mutableListOf<PendingIntent>()
            c.submitSms(target,text,state,line){_,_,_,callbacks->results.addAll(callbacks)}
            check(results.size>1)
            val finished=CountDownLatch(results.size)
            for((index,callback) in results.asReversed().withIndex()){
                val code=if(attempt==1 && index==1)Activity.RESULT_CANCELED else Activity.RESULT_OK
                callback.send(c,code,null,{_,_,_,_,_->finished.countDown()},null)
            }
            check(finished.await(15,TimeUnit.SECONDS))
            awaitType(text,if(attempt==1)Sms.MESSAGE_TYPE_FAILED else Sms.MESSAGE_TYPE_SENT)
        }
    }
}
