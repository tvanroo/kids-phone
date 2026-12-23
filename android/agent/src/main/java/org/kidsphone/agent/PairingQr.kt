package org.kidsphone.agent

import android.util.JsonReader
import android.util.JsonToken
import java.io.StringReader
import java.net.URI
import org.json.JSONArray

// Enrollment and credential repair have different QR contracts. Validate the
// complete enrollment document before creating a local device identity.
internal fun parsePairingQr(raw:String):Pair<JSONArray,String> {
    require(raw.length in 1..4096)
    val hosts=linkedSetOf<String>()
    var ticket:String?=null
    JsonReader(StringReader(raw)).use { reader ->
        reader.beginObject()
        while(reader.hasNext()){
            when(reader.nextName()){
                "hosts" -> {
                    require(hosts.isEmpty())
                    reader.beginArray()
                    while(reader.hasNext()){
                        require(hosts.size<2 && reader.peek()==JsonToken.STRING)
                        val value=reader.nextString()
                        val uri=URI(value).parseServerAuthority()
                        require(uri.scheme.equals("https",true) && !uri.host.isNullOrEmpty() &&
                            uri.rawUserInfo==null && uri.rawPath=="" && uri.rawQuery==null &&
                            uri.rawFragment==null && !value.endsWith(':') &&
                            (uri.port==-1 || uri.port in 1..65535))
                        require(hosts.add(value))
                    }
                    reader.endArray()
                    require(hosts.isNotEmpty())
                }
                "ticket" -> {
                    require(ticket==null && reader.peek()==JsonToken.STRING)
                    ticket=reader.nextString().also { require(it.matches(Regex("[A-Za-z0-9_-]{43}"))) }
                }
                else -> error("Unexpected pairing field")
            }
        }
        reader.endObject()
        require(reader.peek()==JsonToken.END_DOCUMENT)
    }
    require(hosts.isNotEmpty())
    return JSONArray(hosts) to requireNotNull(ticket)
}
