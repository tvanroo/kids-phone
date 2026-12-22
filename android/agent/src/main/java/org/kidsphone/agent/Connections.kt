@file:Suppress("DEPRECATION")
package org.kidsphone.agent

import android.bluetooth.BluetoothManager
import android.content.Context
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Bundle

internal fun WifiConfiguration.childNetwork():String? {
    if(networkId<0 || hiddenSSID)return null
    val key=allowedKeyManagement ?: return null
    if(!key[WifiConfiguration.KeyMgmt.WPA_PSK] && !key[WifiConfiguration.KeyMgmt.SAE])return null
    if(key[WifiConfiguration.KeyMgmt.NONE])return null
    val name=SSID?.removeSurrounding("\"") ?: return null
    return name.takeIf { it.isNotBlank() && it.none { ch->ch.isISOControl() } }
}

internal fun Context.connectionControl(key:String,request:Bundle?):Bundle {
    fun authorized(){
        check(owner() && !active())
        val keys=policy().getJSONArray("childControls")
        check((0 until keys.length()).any { keys.getString(it)==key })
    }
    authorized()
    val result=Bundle()
    when(key){
        "wifi" -> {
            val manager=applicationContext.getSystemService(WifiManager::class.java)
            if(!manager.isWifiEnabled)return result.apply { putString("problem","off") }
            if(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)!=0 ||
                !getSystemService(android.location.LocationManager::class.java).isLocationEnabled)
                return result.apply { putString("problem","location") }
            val options=manager.configuredNetworks.mapNotNull { wifi->
                wifi.childNetwork()?.let { wifi.networkId to it }
            }.toMap()
            if(request==null){
                if(options.isEmpty() && checkSelfPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)!=0)
                    result.putString("problem","location")
                else options.forEach { (id,name)->result.putString(id.toString(),name) }
            } else {
                val id=request.getInt("id",-1)
                check(options.containsKey(id) && options[id]==request.getString("name"))
                authorized()
                check(manager.enableNetwork(id,true))
                result.putBoolean("requested",true)
            }
        }
        "bluetooth" -> {
            val adapter=checkNotNull(getSystemService(BluetoothManager::class.java).adapter)
            if(adapter.isEnabled)result.putBoolean("alreadyOn",true)
            else {
                authorized()
                check(adapter.enable())
            }
            result.putBoolean("requested",true)
        }
        else -> error("Unsupported connection")
    }
    return result
}
