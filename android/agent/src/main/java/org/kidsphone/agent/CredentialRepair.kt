package org.kidsphone.agent

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import java.io.IOException
import java.io.StringReader
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

// Parse separately from enrollment. A repair QR has no authority to change endpoints.
private fun ticketFor(raw:String,id:String):String {
    require(raw.length<=512 && id.matches(Regex("[0-9a-f]{32}")))
    val fields=mutableMapOf<String,String>()
    JsonReader(StringReader(raw)).use { reader ->
        reader.beginObject()
        while(reader.hasNext()){
            val key=reader.nextName()
            require(key in setOf("device","repairTicket") && key !in fields && reader.peek()==JsonToken.STRING)
            fields[key]=reader.nextString()
        }
        reader.endObject()
        require(reader.peek()==JsonToken.END_DOCUMENT)
    }
    require(fields["device"]==id)
    return requireNotNull(fields["repairTicket"]).also { require(it.matches(Regex("[A-Za-z0-9_-]{43}"))) }
}

private fun Context.sameParent(start:Long)=active() && prefs().getLong("start",0)==start

private fun Context.repairPost(hosts:JSONArray,id:String,proof:String,body:JSONObject,start:Long?=null):JSONObject? {
    require(hosts.length() in 1..2)
    val bytes=body.toString().toByteArray()
    for(i in 0 until hosts.length()){
        val host=hosts.getString(i)
        URL(host).run { require(protocol=="https" && userInfo==null && file.isEmpty() && ref==null) }
        val con=URL("$host/api/kids_phone/sync").openConnection() as HttpsURLConnection
        try {
            con.instanceFollowRedirects=false
            con.connectTimeout=4500
            con.readTimeout=6000
            con.doOutput=true
            con.requestMethod="POST"
            con.setRequestProperty("Content-Type","application/json")
            con.setRequestProperty("X-Device",id)
            con.setRequestProperty("X-Device-Proof",proof)
            con.setFixedLengthStreamingMode(bytes.size)
            if(start!=null && !sameParent(start))return null
            con.outputStream.use { it.write(bytes) }
            if(con.responseCode==403)return null
            if(con.responseCode!=200)continue
            return JSONObject(con.inputStream.bufferedReader().use { it.readText() })
        } catch(_:IOException) {
            continue
        } catch(_:JSONException) {
            return null
        } finally {
            con.disconnect()
        }
    }
    return null
}

private fun Context.readableProof(id:String):Boolean {
    val stored=prefs().getString("proof",null) ?: return false
    return runCatching { DeviceProof.open(id,stored) }.isSuccess
}

internal fun Context.repairCredential(raw:String):String {
    val p=prefs()
    val start=p.getLong("start",0)
    check(sameParent(start))
    return synchronized(transportLock) {
        check(sameParent(start) && p.contains("policy"))
        val id=requireNotNull(p.getString("id",null))
        val ticket=ticketFor(raw,id)
        val hosts=JSONArray(requireNotNull(p.getString("hosts",null)))
        val revision=policy().getLong("revision")
        check(revision>0 && !readableProof(id))
        // Keep the same candidate across retries. An interrupted call might have
        // reached the server, including when the previous code has since expired.
        val previous=p.getString("repairProof",null)
        // A rescan must not overwrite a usable reserve with a damaged primary.
        val sealed=listOfNotNull(previous,p.getString("repairFallback",null)).firstOrNull {
            runCatching { DeviceProof.open(id,it) }.isSuccess
        } ?: run {
            val candidate=randomHex(32)
            val stored=DeviceProof.sealForRepair(id,candidate)
            check(DeviceProof.open(id,stored)==candidate && sameParent(start) && !readableProof(id))
            // A prior candidate might already be approved but temporarily unreadable.
            // Retain one fallback until the server acknowledges a matching proof.
            val edit=p.edit().putString("repairProof",stored)
            if(previous!=null)edit.putString("repairFallback",previous)
            check(edit.commit())
            stored
        }
        val proof=DeviceProof.open(id,sealed)
        val body=JSONObject().put("repairTicket",ticket).put("status",JSONObject().put("revision",revision))
        val reply=repairPost(hosts,id,proof,body,start)
        val code=reply?.opt("confirmation") as? String
        if(!sameParent(start))return@synchronized "Parent session ended"
        if(reply?.length()!=2 || reply.opt("repairPending")!=true ||
            code==null || !code.matches(Regex("[0-9a-f]{8}")))
            return@synchronized "Repair unavailable. Sync first, then check the owner’s repair QR."
        "Confirm $code for phone "+id.takeLast(8)+" in your family console repair panel, then sync."
    }
}

// Caller holds transportLock. A probe has no privileges and carries no request,
// app claim or policy data. Only a dedicated success response permits promotion.
internal fun Context.resumeRepair(id:String,hosts:JSONArray):Boolean {
    val p=prefs()
    for(slot in listOf("repairProof","repairFallback")) {
        val staged=p.getString(slot,null) ?: continue
        val proof=runCatching { DeviceProof.open(id,staged) }.getOrNull() ?: continue
        val reply=repairPost(hosts,id,proof,JSONObject().put("repairProbe",true))
        if(reply?.length()==1 && reply.opt("repairReady")==true) {
            // A failed commit may already be visible to this process. Keep the
            // approved candidate staged until the primary write succeeds.
            if(!p.edit().putString("proof",staged).commit())return false
            return p.edit().remove("repairProof").remove("repairFallback").commit()
        }
    }
    // A temporarily inaccessible original credential may have become usable again.
    // A partially promoted candidate still needs an affirmative server probe.
    val current=p.getString("proof",null)
    if(current==p.getString("repairProof",null) || current==p.getString("repairFallback",null))return false
    return readableProof(id)
}
