package org.kidsphone.launcher

import org.kidsphone.ContactNumber
import android.app.Activity
import android.app.PendingIntent
import android.app.Service
import android.app.role.RoleManager
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.telephony.SubscriptionManager
import org.json.JSONObject
import android.provider.Telephony.Sms
import java.util.UUID
import org.kidsphone.TextingMode

data class Snapshot(val parent:Boolean=false,val settings:JSONObject=JSONObject(),val periods:JSONObject=JSONObject(),val owner:Boolean=false,
                    val parentStart:Long=0,val parentDeadline:Long=0,val parentUsage:LongArray=longArrayOf(),
                    val usageCheckpoint:String?=null,val incomingCallsHidden:Boolean=false) {
    val texting = if(parent) TextingMode.APPROVED else TextingMode.fromWire(settings.opt("texting"))
    val homeCountry=settings.opt("contactCountry") as? String
    private val access=settings.optJSONObject("localTextAccess")
    private val audience=settings.optJSONObject("contactAudience")
    fun grant(number:String, outgoing:Boolean):Long {
        // An older Agent may return a wider legacy grant alongside the new audience.
        if(audience!=null && audience.opt(number)!=true)return 0L
        if(access==null)return periods.optLong(number,0)
        return access.optJSONObject(if(outgoing)"send" else "receive")?.optLong(number,0) ?: 0L
    }
    fun allows(number:String) = number.isNotBlank() && (parent || (texting.send && grant(number,true)>0))
    fun sameMessageAccess(other:Snapshot) = parent==other.parent && homeCountry==other.homeCountry &&
        settings.optJSONObject("localNames")?.toString()==other.settings.optJSONObject("localNames")?.toString() &&
        parentStart==other.parentStart && parentDeadline==other.parentDeadline && texting==other.texting && access?.toString()==other.access?.toString() &&
        audience?.toString()==other.audience?.toString() &&
        periods.toString()==other.periods.toString() && settings.optLong("revision")==other.settings.optLong("revision")
}
fun Context.snapshot(foreground:Boolean=false):Snapshot = runCatching {
    // Keep Home alive if the agent process exits mid-read. A failed read yields
    // the restricted empty snapshot below. Acquire a fresh client on each read.
    val b=requireNotNull(callAgent("read",if(foreground)"foreground" else null,null))
    Snapshot(b.getBoolean("parent"),JSONObject(b.getString("policy")!!),JSONObject(b.getString("periods")!!),b.getBoolean("owner"),
        b.getLong("parentStart"),b.getLong("parentDeadline"),b.getLongArray("parentUsage") ?: longArrayOf(),b.getString("usageCheckpoint"),
        b.getBoolean("incomingCallsHidden"))
}.getOrDefault(Snapshot())

private fun Context.receivedNumber(raw:String,home:String?,delivery:Intent?):String? = runCatching {
    if(raw.startsWith("+"))return@runCatching SmsAddress.atReceipt(raw,home,null,null)
    val extras=delivery?.extras ?: return@runCatching null
    @Suppress("DEPRECATION")
    fun id(key:String):Int? = when(val value=extras.get(key)){
        is Int -> value
        is Long -> value.toInt().takeIf { it.toLong()==value }
        else -> null
    }
    val keys=listOf(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX,"subscription").filter(extras::containsKey)
    val sub=keys.map { id(it) }.distinct().singleOrNull() ?: return@runCatching null
    if(!SubscriptionManager.isValidSubscriptionId(sub) || sub==SubscriptionManager.DEFAULT_SUBSCRIPTION_ID)
        return@runCatching null
    val radio=getSystemService(TelephonyManager::class.java).createForSubscriptionId(sub)
    SmsAddress.atReceipt(raw,home,radio.simCountryIso,radio.networkCountryIso)
}.getOrNull()

private val columns = arrayOf("_id","address","body","type","date")
private val Context.history get() = getSharedPreferences("sms-bindings-v2", Context.MODE_PRIVATE)

private fun Context.record(address:String,body:String,outgoing:Boolean,policy:Snapshot,
                           date:Long=System.currentTimeMillis(),delivery:Intent?=null,
                           line:Int?=null):Long {
    val canonical=receivedNumber(address,policy.homeCountry,delivery).orEmpty()
    val period=if(policy.parent || !policy.texting.read || canonical.isEmpty()) 0L else policy.grant(canonical,outgoing)
    val values=ContentValues().apply{
        if(outgoing)put(Sms.SUBSCRIPTION_ID,requireNotNull(line))
        put("address",address);put("body",body);put("date",date)
        put("read",1);put("seen",1)
    }
    val uri=if(outgoing) Sms.Outbox.CONTENT_URI else Sms.Inbox.CONTENT_URI
    val id=ContentUris.parseId(requireNotNull(contentResolver.insert(uri,values)))
    val editor=history.edit().remove("pending/$id")
    if(period>0) {
        val fingerprint=smsFingerprint(id,date,address,canonical,body,outgoing)
        editor.putString("row/$id","$period/$fingerprint")
    } else editor.remove("row/$id")
    check(editor.commit())
    return id
}

class Inbox:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action!=Telephony.Sms.Intents.SMS_DELIVER_ACTION)return
        val parts=Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if(parts.isEmpty())return
        val sender=parts.first().originatingAddress.orEmpty()
        val state=if(parts.all{it.originatingAddress==sender}) context.snapshot() else Snapshot()
        runCatching { context.record(sender,parts.joinToString(""){it.messageBody.orEmpty()},false,state,delivery=intent) }
    }
}

internal fun Context.holdsSmsRole():Boolean {
    // On the API 36 emulator the telephony lookup can be null even with the SMS role.
    // A conflicting holder still closes the inbox. Never substitute permission for role.
    val holder=Sms.getDefaultSmsPackage(this)
    return getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_SMS) &&
        (holder==null || holder==packageName)
}

internal fun Context.hasSmsRole():Boolean = runCatching {
    holdsSmsRole() &&
        checkSelfPermission(android.Manifest.permission.READ_SMS)==PackageManager.PERMISSION_GRANTED
}.getOrDefault(false)

internal data class ViewRow(val text:String,val replyTo:String?=null)

internal fun Context.messages(expected:Snapshot?=null):List<ViewRow>{
    check(hasSmsRole())
    val p=snapshot()
    if(!p.texting.read || (expected!=null && !expected.sameMessageAccess(p)))return emptyList()
    val rows=buildList {
        contentResolver.query(Sms.CONTENT_URI,columns,"type IN (1,2,4,5)",null,"date DESC")?.use { cursor->
            while(cursor.moveToNext() && size<100){
                val id=cursor.getLong(0)
                val sender=cursor.getString(1).orEmpty()
                val body=cursor.getString(2).orEmpty()
                val type=cursor.getInt(3)
                var replyTo:String?=null
                var label=sender
                if(!p.parent){
                    val binding=history.getString("row/$id",null) ?: continue
                    val canonical=SmsAddress.forHistory(sender,p.homeCountry) ?: continue
                    val fingerprint=smsFingerprint(id,cursor.getLong(4),sender,canonical,body,type!=Sms.MESSAGE_TYPE_INBOX)
                    if(!matchesGrant(binding,p.grant(canonical,type!=Sms.MESSAGE_TYPE_INBOX),fingerprint))continue
                    val name=p.settings.optJSONObject("localNames")?.optString(canonical).orEmpty()
                    if(name.isNotBlank())label=name+" · "+ContactNumber.display(canonical)
                    // Bind replies only to the verified row address, never to the displayed text.
                    if(type==Sms.MESSAGE_TYPE_INBOX && p.allows(canonical))replyTo=canonical
                }
                val prefix=when(type){
                    Sms.MESSAGE_TYPE_INBOX -> "From "
                    Sms.MESSAGE_TYPE_SENT -> "To "
                    Sms.MESSAGE_TYPE_OUTBOX -> "Pending · To "
                    Sms.MESSAGE_TYPE_FAILED -> "Send failed · To "
                    else -> continue
                }
                add(ViewRow(prefix+label+"\n"+body,replyTo))
            }
        }
    }
    return if(hasSmsRole() && p.sameMessageAccess(snapshot()))rows else emptyList()
}

private const val RESULT_ACTION="org.kidsphone.launcher.SMS_SENT"

private fun Context.setState(id:Long, date:Long, state:SendState) {
    val type=when(state) {
        SendState.SENT -> Sms.MESSAGE_TYPE_SENT
        SendState.FAILED -> Sms.MESSAGE_TYPE_FAILED
        SendState.PENDING -> return
    }
    val values=ContentValues().apply { put("type",type) }
    contentResolver.update(Sms.CONTENT_URI,values,"_id=? AND date=? AND type=?",
        arrayOf(id.toString(),date.toString(),Sms.MESSAGE_TYPE_OUTBOX.toString()))
    history.edit().remove("pending/$id").commit()
}

/** Non-exported and invoked by explicit one-shot PendingIntents, one per part. */
class SmsResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if(intent.action!=RESULT_ACTION)return
        val data=intent.data ?: return
        val id=data.host?.toLongOrNull() ?: return
        val job=data.pathSegments.getOrNull(0) ?: return
        val part=data.pathSegments.getOrNull(1)?.toIntOrNull() ?: return
        runCatching {
            val record=JSONObject(context.history.getString("pending/$id",null) ?: return)
            if(record.getString("job")!=job)return
            val date=record.getLong("date")
            val remaining=record.getString("remaining").split(",").map { it.toInt() }.toSet()
            val next=Submission(remaining).result(part,resultCode==Activity.RESULT_OK)
            if(next.state==SendState.PENDING){
                record.put("remaining",next.remaining.joinToString(","))
                context.history.edit().putString("pending/$id",record.toString()).commit()
            } else {
                val row=ContentUris.withAppendedId(Sms.CONTENT_URI,id)
                val same=context.contentResolver.query(row,columns,null,null,null)?.use { c->
                    if(!c.moveToFirst() || c.getInt(3)!=Sms.MESSAGE_TYPE_OUTBOX)return@use false
                    val address=c.getString(1).orEmpty()
                    smsFingerprint(id,c.getLong(4),address,address,c.getString(2).orEmpty(),true)==record.getString("fingerprint")
                }
                if(same==true)context.setState(id,date,next.state)
            }
        }
    }
}

internal fun Context.hasSendPermission() =
    checkSelfPermission(android.Manifest.permission.SEND_SMS)==PackageManager.PERMISSION_GRANTED

internal fun Context.authorizeSms(raw:String,text:String,expected:Snapshot?=null):Pair<String,Snapshot> {
    check(hasSendPermission())
    val p=snapshot()
    val n=requireNotNull(ContactNumber.normalize(raw,p.homeCountry))
    require(hasSmsRole() && p.allows(n) && text.isNotBlank() && text.length<=1000)
    if(expected!=null)check(expected.sameMessageAccess(p))
    return n to p
}

/** A missing default must never fall back to a different SIM or launch a SIM picker. */
private fun readSmsLine():Int? =
    SubscriptionManager.getDefaultSmsSubscriptionId().takeIf {
        SubscriptionManager.isValidSubscriptionId(it) && it!=SubscriptionManager.DEFAULT_SUBSCRIPTION_ID
    }

internal fun selectedSmsLine():Int? = runCatching { readSmsLine() }.getOrNull()

// An unavailable telephony service is unknown, distinct from a confirmed missing default.
internal fun smsLineSelected():Boolean? = runCatching { readSmsLine()!=null }.getOrNull()

internal fun Context.send(raw:String,text:String,draft:Snapshot,line:Int){
    submitSms(raw,text,draft,line) { sms,number,parts,callbacks ->
        sms.sendMultipartTextMessage(number,null,parts,callbacks,null)
    }
}

/** The transport is mandatory so instrumentation can exercise real rows without carrier traffic. */
internal fun Context.submitSms(raw:String,text:String,draft:Snapshot,line:Int,
                              dispatch:(SmsManager,String,ArrayList<String>,ArrayList<PendingIntent>)->Unit){
    val (n,p)=authorizeSms(raw,text,draft)
    check(selectedSmsLine()==line)
    val sms=getSystemService(SmsManager::class.java).createForSubscriptionId(line)
    check(sms.subscriptionId==line)
    val parts=sms.divideMessage(text)
    require(parts.isNotEmpty())
    val job=UUID.randomUUID().toString()
    val date=System.currentTimeMillis()
    val id=record(n,text,true,p,date,line=line)
    try {
        val record=JSONObject().put("job",job).put("date",date)
            .put("fingerprint",smsFingerprint(id,date,n,n,text,true))
            .put("remaining",parts.indices.joinToString(","))
        check(history.edit().putString("pending/$id",record.toString()).commit())
        val callbacks=parts.indices.mapTo(ArrayList<PendingIntent>()) { index ->
            val intent=Intent(this,SmsResult::class.java).setAction(RESULT_ACTION)
                .setData(Uri.parse("sms-result://$id/$job/$index"))
            PendingIntent.getBroadcast(this,0,intent,PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE)
        }
        val (verified,_)=authorizeSms(n,text,p)
        check(verified==n && selectedSmsLine()==line)
        dispatch(sms,n,parts,callbacks)
    } catch(failure:Exception){
        setState(id,date,SendState.FAILED)
        throw failure
    }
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
