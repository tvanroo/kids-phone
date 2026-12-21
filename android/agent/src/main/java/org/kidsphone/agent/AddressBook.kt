package org.kidsphone.agent

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun AddressBook(access:JSONObject?, raw:String?, queued:String?, busy:Boolean, onBack:()->Unit,
                         onSync:()->Unit, onSave:(JSONObject)->Unit, onCancel:()->Unit) {
    Text("My contacts",style=MaterialTheme.typography.headlineLarge)
    if(access!=null)Text("Texting · "+access.optString("name","Unavailable"))
    TextButton(onClick=onBack) { Text("Back home") }
    val rows=remember(raw) {
        val data=JSONArray(raw ?: "[]")
        (0 until data.length()).map { data.getJSONObject(it) }.sortedBy { it.getString("name").lowercase() }
    }
    var adding by remember(queued) { mutableStateOf(false) }
    if(raw==null) Text("Sync with an updated Kids Phone in Home Assistant to see contacts.")
    if(queued!=null) {
        Text(JSONObject(queued).getString("name")+" · Saved on this phone. Waiting to sync.")
        TextButton(enabled=!busy,onClick=onCancel) { Text("Remove unsent copy") }
    } else if(adding) {
        var name by remember { mutableStateOf("") }
        var phone by remember { mutableStateOf("") }
        var address by remember { mutableStateOf("") }
        OutlinedTextField(name,{if(it.length<=64)name=it},singleLine=true,label={Text("Name")})
        OutlinedTextField(phone,{if(it.length<=32)phone=it},singleLine=true,
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone),
            label={Text("Number with + and country code")})
        OutlinedTextField(address,{if(it.length<=160)address=it},singleLine=true,label={Text("Address (optional)")})
        val number=phone.replace(Regex("[ ().-]"),"")
        val duplicate=rows.any { it.getString("number")==number }
        Text(if(duplicate)"Already in your contacts" else "A parent must approve this person before you can text them.")
        Button(enabled=!busy && name.isNotBlank() && !duplicate && internationalNumber.matches(number),
            onClick={onSave(JSONObject().put("name",name.trim()).put("number",number).put("address",address.trim()))}) {
            Text("Save and ask a parent")
        }
        TextButton(enabled=!busy,onClick={adding=false}) { Text("Cancel") }
    } else if(raw!=null) Button(onClick={adding=true}) { Text("Add a friend") }
    OutlinedButton(enabled=!busy,onClick=onSync) { Text(if(busy)"Syncing…" else "Sync contacts") }
    for(c in rows) {
        HorizontalDivider()
        Text(c.getString("name"),style=MaterialTheme.typography.titleMedium)
        if(c.optBoolean("pending")) Text("Waiting for a parent")
        else if(access!=null){
            val n=c.getString("number")
            val send=access.optJSONObject("send")?.has(n)==true
            val read=access.optJSONObject("receive")?.has(n)==true
            Text(when {
                send && read -> "Can send and receive"
                send -> "Can send only"
                read -> "Read only · No replies"
                else -> "Texting paused"
            })
        }
        if(c.getString("number")!=c.getString("name")) Text(c.getString("number"))
        if(c.getString("address").isNotEmpty()) Text(c.getString("address"))
    }
}
