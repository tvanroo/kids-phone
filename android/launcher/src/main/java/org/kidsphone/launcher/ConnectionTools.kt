package org.kidsphone.launcher

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Composable internal fun Home.ConnectionTools(controls:Set<String>,managed:Boolean){
    val scope=rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var networks by remember { mutableStateOf<Map<String,String>?>(null) }
    fun request(kind:String,choice:Bundle?=null){
        if(busy)return
        busy=true
        notice=""
        scope.launch{
            val reply=withContext(Dispatchers.IO){
                runCatching {
                    check(childCan(kind))
                    contentResolver.call(Uri.parse("content://org.kidsphone.policy"),kind,null,choice)
                }.getOrNull()
            }
            busy=false
            if(reply==null){
                notice="Unavailable. Ask a parent to check permissions and connections."
                networks=null
            }else if(reply.containsKey("problem")){
                networks=null
                notice=if(reply.getString("problem")=="off")"Ask a parent to turn Wi-Fi on."
                    else "Ask a parent to check Location and the Agent’s precise location access."
            }else if(reply.getBoolean("requested")){
                networks=null
                notice=when {
                    kind=="wifi" -> "Connection requested"
                    reply.getBoolean("alreadyOn") -> "Bluetooth is on. Turn on your paired headphones."
                    else -> "Bluetooth is starting. Turn on your paired headphones."
                }
            }else if(kind=="wifi"){
                networks=reply.keySet().associateWith { reply.getString(it).orEmpty() }
            }
        }
    }
    if("bluetooth" in controls){
        var connected by remember { mutableStateOf(false) }
        LaunchedEffect(Unit){
            val audio=getSystemService(AudioManager::class.java)
            while(true){
                connected=audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                    it.type in setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,AudioDeviceInfo.TYPE_BLE_HEADSET)
                }
                delay(3000)
            }
        }
        if(connected)Text("Bluetooth audio connected")
        else if(managed)TextButton(enabled=!busy,onClick={request("bluetooth")}){Text("Enable Bluetooth for paired headphones")}
        else Text("Turn on your paired headphones. Ask a parent if Bluetooth is off.")
    }
    if("wifi" in controls){
        if(!managed)Text("Choosing saved Wi-Fi requires a managed phone")
        else {
            TextButton(enabled=!busy,onClick={if(networks==null)request("wifi") else networks=null}){
                Text(if(networks==null)"Choose saved Wi-Fi" else "Close Wi-Fi list")
            }
            if(networks?.isEmpty()==true)Text("No saved personal networks available")
            networks?.forEach { (id,name)->
                OutlinedButton(enabled=!busy,onClick={
                    request("wifi",Bundle().apply {putInt("id",id.toInt());putString("name",name)})
                }){Text(name)}
            }
        }
    }
    if(notice.isNotEmpty())Text(notice)
}
