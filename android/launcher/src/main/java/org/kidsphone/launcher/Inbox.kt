package org.kidsphone.launcher

import android.app.Service
import android.content.*
import android.net.Uri
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import com.google.i18n.phonenumbers.PhoneNumberUtil
import org.json.JSONObject
import org.kidsphone.visible

data class Snapshot(val parent:Boolean=false,val settings:JSONObject=JSONObject(),val periods:JSONObject=JSONObject()) {
    fun allows(number:String) = number.isNotBlank() && (parent || periods.optLong(number,0)>0)
}
fun Context.snapshot():Snapshot = runCatching {
    val b=requireNotNull(contentResolver.call(Uri.parse("content://org.kidsphone.policy"),"read",null,null))
    Snapshot(b.getBoolean("parent"),JSONObject(b.getString("policy")!!),JSONObject(b.getString("periods")!!))
}.getOrDefault(Snapshot())

fun Context.number(raw:String):String = runCatching {
    require(raw.matches(Regex("""[+0-9 ().-]{3,30}""")))
    val util=PhoneNumberUtil.getInstance()
    val region=getSystemService(TelephonyManager::class.java).networkCountryIso.uppercase()
    val parsed=util.parse(raw,region)
    require(!parsed.hasExtension() && util.isPossibleNumber(parsed))
    util.format(parsed,PhoneNumberUtil.PhoneNumberFormat.E164)
}.getOrDefault("")

private fun Context.record(address:String,body:String,outgoing:Boolean,policy:Snapshot){
    val recipient=number(address)
    val period=if(policy.parent) 0L else policy.periods.optLong(recipient,0)
    val values=ContentValues().apply{
        put("address",address);put("body",body);put("date",System.currentTimeMillis())
        put("read",1);put("seen",1)
    }
    val uri=if(outgoing) Telephony.Sms.Sent.CONTENT_URI else Telephony.Sms.Inbox.CONTENT_URI
    val row=contentResolver.insert(uri,values) ?: return
    if(period>0) getSharedPreferences("periods",0).edit().putLong(row.lastPathSegment!!,period).commit()
}

class Inbox:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action!=Telephony.Sms.Intents.SMS_DELIVER_ACTION)return
        val parts=Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if(parts.isEmpty())return
        val sender=parts.first().originatingAddress.orEmpty()
        val state=if(parts.all{it.originatingAddress==sender}) context.snapshot() else Snapshot()
        context.record(sender,parts.joinToString(""){it.messageBody.orEmpty()},false,state)
    }
}

fun Context.messages():List<String>{
    val p=snapshot()
    val history=getSharedPreferences("periods",0)
    return buildList {
        contentResolver.query(Telephony.Sms.CONTENT_URI,arrayOf("_id","address","body","type"),
            "type IN (1,2)",null,"date DESC")?.use { cursor->
            while(cursor.moveToNext() && size<100){
                val sender=cursor.getString(1).orEmpty()
                if(visible(p.parent,history.getLong(cursor.getString(0),0),p.periods.optLong(number(sender),0))){
                    val prefix=if(cursor.getInt(3)==2)"To " else "From "
                    add(prefix+sender+"\n"+cursor.getString(2).orEmpty())
                }
            }
        }
    }
}

fun Context.send(raw:String,text:String){
    val n=number(raw)
    val p=snapshot()
    require(Telephony.Sms.getDefaultSmsPackage(this)==packageName && p.allows(n) && text.isNotBlank() && text.length<=1000)
    val sms=getSystemService(SmsManager::class.java)
    sms.sendMultipartTextMessage(n,null,sms.divideMessage(text),null,null)
    record(n,text,true,p)
}

// Preview: decline alternate reply paths. Preserve MMS notifications locally for future handling.
class Reply:Service(){
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
class Media:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action!=Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION)return
        val bytes=intent.getByteArrayExtra("data")?:return
        if(bytes.size in 1..65536)context.openFileOutput("pending-"+java.util.UUID.randomUUID(),0).use{it.write(bytes)}
    }
}
