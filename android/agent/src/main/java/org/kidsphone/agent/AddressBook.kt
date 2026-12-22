package org.kidsphone.agent

import org.kidsphone.ContactNumber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun AddressBook(access:JSONObject?, country:String?, raw:String?, queued:String?, busy:Boolean, onBack:()->Unit,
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
        Text(JSONObject(queued).getString("name")+" · Saved on this phone. Waiting for confirmation. Your parent may already have the request.")
        TextButton(enabled=!busy,onClick=onCancel) { Text("Remove local copy") }
    } else if(adding) {
        var name by remember { mutableStateOf("") }
        var phone by remember { mutableStateOf("") }
        var address by remember { mutableStateOf("") }
        OutlinedTextField(name,{if(it.length<=64)name=it},singleLine=true,label={Text("Name")})
        val number=ContactNumberField(phone,country) { phone=it }
        OutlinedTextField(address,{if(it.length<=160)address=it},singleLine=true,label={Text("Address (optional)")})
        val duplicate=rows.any { it.getString("number")==number }
        Text(if(duplicate)"Already in your contacts" else "A parent must approve this person before you can text them.")
        Button(enabled=!busy && name.isNotBlank() && !duplicate && number!=null,
            onClick={onSave(JSONObject().put("name",name.trim()).put("number",number).put("address",address.trim()))}) {
            Text("Save and ask a parent")
        }
        TextButton(enabled=!busy,onClick={adding=false}) { Text("Cancel") }
    } else if(raw!=null) Button(onClick={adding=true}) { Text("Add a friend") }
    OutlinedButton(enabled=!busy,onClick=onSync) { Text(if(busy)"Syncing…" else "Sync contacts") }
    for(c in rows) {
        HorizontalDivider()
        Text(if(c.getString("name")==c.getString("number")) ContactNumber.display(c.getString("number")) else c.getString("name"),style=MaterialTheme.typography.titleMedium)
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
        if(c.getString("number")!=c.getString("name")) Text(ContactNumber.display(c.getString("number")))
        if(c.getString("address").isNotEmpty()) Text(c.getString("address"))
    }
}

@Composable
internal fun ContactNumberField(raw:String, country:String?, change:(String)->Unit):String? {
    // A background sync can change the family country while the child is typing.
    // Keep the original interpretation until the child starts a new number.
    var draftCountry by remember { mutableStateOf(country) }
    val region=if(raw.isBlank())country else draftCountry
    val number=remember(raw,region) { ContactNumber.normalize(raw,region) }
    var focused by remember { mutableStateOf(false) }
    OutlinedTextField(raw,{
        if(it.length<=32){
            if(raw.isBlank())draftCountry=country
            change(it)
        }
    },singleLine=true,
        modifier=Modifier.onFocusChanged {
            if(focused && !it.isFocused && number!=null) change(ContactNumber.display(number))
            focused=it.isFocused
        },
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone),
        label={Text("Phone number")},
        isError=!focused && raw.isNotBlank() && number==null,
        supportingText={ androidx.compose.foundation.layout.Column {
            Text(when {
                number!=null -> ContactNumber.display(number)
                !focused && raw.isNotBlank() -> "Check the full number, including the area code"
                else -> ContactNumber.hint(region)
            })
            if(region!=country && !raw.trim().startsWith("+")){
                Text("Home country changed. Clear this number to use the new country.")
            }
        }})
    return number
}
