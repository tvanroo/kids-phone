package org.kidsphone.agent

import org.kidsphone.ContactNumber
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

@Composable
private fun ContactCard(
    accent:Boolean=false,
    content:@Composable ColumnScope.()->Unit
) {
    Surface(
        modifier=Modifier.fillMaxWidth(),
        shape=RoundedCornerShape(12.dp),
        color=if(accent) Color(0xFFF6FBF9) else MaterialTheme.colorScheme.surface,
        border=BorderStroke(1.dp,if(accent) Color(0xFF115E59) else MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier=Modifier.padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp),
            content=content
        )
    }
}

@Composable
internal fun AddressBook(access:JSONObject?, country:String?, raw:String?, queued:String?, busy:Boolean, onBack:()->Unit,
                         onSync:()->Unit, onSave:(JSONObject)->Unit, onCancel:()->Unit) {
    Row(
        modifier=Modifier.fillMaxWidth(),
        horizontalArrangement=Arrangement.spacedBy(12.dp),
        verticalAlignment=Alignment.Top
    ) {
        Column(
            modifier=Modifier.weight(1f),
            verticalArrangement=Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "My contacts",
                style=MaterialTheme.typography.headlineMedium,
                fontWeight=FontWeight.Bold,
                color=MaterialTheme.colorScheme.onBackground
            )
            if(access!=null) {
                Surface(
                    shape=RoundedCornerShape(50),
                    color=MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        "Texting · "+access.optString("name","Unavailable"),
                        modifier=Modifier.padding(horizontal=10.dp,vertical=4.dp),
                        style=MaterialTheme.typography.labelMedium,
                        fontWeight=FontWeight.SemiBold,
                        color=MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
        OutlinedButton(
            onClick=onBack,
            shape=RoundedCornerShape(8.dp),
            border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),
            contentPadding=PaddingValues(horizontal=14.dp,vertical=8.dp)
        ) { Text("Back home") }
    }
    val rows=remember(raw) {
        val data=JSONArray(raw ?: "[]")
        (0 until data.length()).map { data.getJSONObject(it) }.sortedBy { it.getString("name").lowercase() }
    }
    var adding by remember(queued) { mutableStateOf(false) }
    val showAddButton = queued==null && !adding && raw!=null
    Row(
        modifier=Modifier.fillMaxWidth(),
        horizontalArrangement=Arrangement.spacedBy(10.dp)
    ) {
        if(showAddButton) {
            Button(
                onClick={adding=true},
                shape=RoundedCornerShape(8.dp),
                modifier=Modifier.weight(1f).heightIn(min=44.dp)
            ) { Text("Add a friend",fontWeight=FontWeight.SemiBold) }
        }
        OutlinedButton(
            enabled=!busy,
            onClick=onSync,
            shape=RoundedCornerShape(8.dp),
            border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),
            modifier=Modifier.weight(1f).heightIn(min=44.dp)
        ) { Text(if(busy)"Syncing…" else "Sync contacts") }
    }
    if(raw==null) {
        Surface(
            modifier=Modifier.fillMaxWidth(),
            shape=RoundedCornerShape(12.dp),
            color=MaterialTheme.colorScheme.surfaceVariant,
            border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline)
        ) {
            Text(
                "Sync with your family console to see contacts.",
                modifier=Modifier.padding(16.dp),
                style=MaterialTheme.typography.bodyMedium,
                color=MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if(queued!=null) {
        ContactCard(accent=true) {
            Text(
                JSONObject(queued).getString("name")+" · Saved on this phone. Waiting for confirmation. Your parent may already have the request.",
                style=MaterialTheme.typography.bodyMedium,
                color=MaterialTheme.colorScheme.onSurface
            )
            OutlinedButton(
                enabled=!busy,
                onClick=onCancel,
                shape=RoundedCornerShape(8.dp),
                border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline)
            ) { Text("Remove local copy") }
        }
    } else if(adding) {
        ContactCard(accent=true) {
            var name by remember { mutableStateOf("") }
            var phone by remember { mutableStateOf("") }
            var address by remember { mutableStateOf("") }
            OutlinedTextField(
                name,
                {if(it.length<=64)name=it},
                modifier=Modifier.fillMaxWidth(),
                singleLine=true,
                label={Text("Name")}
            )
            val number=ContactNumberField(phone,country) { phone=it }
            OutlinedTextField(
                address,
                {if(it.length<=160)address=it},
                modifier=Modifier.fillMaxWidth(),
                singleLine=true,
                label={Text("Address (optional)")}
            )
            val duplicate=rows.any { it.getString("number")==number }
            Text(
                if(duplicate)"Already in your contacts" else "A parent must approve this person before you can text them.",
                style=MaterialTheme.typography.bodySmall,
                color=if(duplicate) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                enabled=!busy && name.isNotBlank() && !duplicate && number!=null,
                shape=RoundedCornerShape(8.dp),
                modifier=Modifier.fillMaxWidth().height(46.dp),
                onClick={onSave(JSONObject().put("name",name.trim()).put("number",number).put("address",address.trim()))}
            ) {
                Text("Save and ask a parent",fontWeight=FontWeight.SemiBold)
            }
            OutlinedButton(
                enabled=!busy,
                onClick={adding=false},
                shape=RoundedCornerShape(8.dp),
                border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),
                modifier=Modifier.fillMaxWidth()
            ) { Text("Cancel") }
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        for(c in rows) {
            ContactCard(accent=false) {
                val pending = c.optBoolean("pending")
                val statusLabel = if(pending) "Waiting for a parent"
                else if(access!=null){
                    val n=c.getString("number")
                    val send=access.optJSONObject("send")?.has(n)==true
                    val read=access.optJSONObject("receive")?.has(n)==true
                    when {
                        send && read -> "Can send and receive"
                        send -> "Can send only"
                        read -> "Read only · No replies"
                        else -> "Texting paused"
                    }
                } else null
                Text(
                    if(c.getString("name")==c.getString("number")) ContactNumber.display(c.getString("number")) else c.getString("name"),
                    style=MaterialTheme.typography.titleMedium,
                    fontWeight=FontWeight.SemiBold,
                    color=MaterialTheme.colorScheme.onSurface
                )
                if(statusLabel!=null) {
                    val (bg, fg) = when(statusLabel) {
                        "Waiting for a parent" -> Color(0xFFFEF3C7) to Color(0xFF78350F)
                        "Can send and receive" -> Color(0xFFDCFCE7) to Color(0xFF14532D)
                        else -> Color(0xFFE3ECE9) to Color(0xFF475553)
                    }
                    Surface(
                        shape=RoundedCornerShape(50),
                        color=bg
                    ) {
                        Text(
                            statusLabel,
                            modifier=Modifier.padding(horizontal=10.dp,vertical=4.dp),
                            style=MaterialTheme.typography.labelSmall,
                            fontWeight=FontWeight.SemiBold,
                            color=fg
                        )
                    }
                }
                if(c.getString("number")!=c.getString("name")) {
                    Text(
                        ContactNumber.display(c.getString("number")),
                        style=MaterialTheme.typography.bodyMedium,
                        color=MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if(c.getString("address").isNotEmpty()) {
                    Text(
                        c.getString("address"),
                        style=MaterialTheme.typography.bodySmall,
                        color=MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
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
        modifier=Modifier.fillMaxWidth().onFocusChanged {
            if(focused && !it.isFocused && number!=null) change(ContactNumber.display(number))
            focused=it.isFocused
        },
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone),
        label={Text("Phone number")},
        isError=!focused && raw.isNotBlank() && number==null,
        supportingText={ Column {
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
