package org.kidsphone.launcher

import android.media.AudioManager
import androidx.compose.material3.*
import androidx.compose.runtime.*
import org.json.JSONObject

internal fun JSONObject.controls():Set<String>{
    val keys=optJSONArray("childControls") ?: return emptySet()
    return (0 until keys.length()).map { keys.getString(it) }.toSet()
}

@Composable
internal fun Home.ChildTools(policy:JSONObject){
    val controls=policy.controls()
    val token=policy.optString("currentPeriod")+policy.optLong("revision")
    var settings by remember(token){mutableStateOf(false)}
    var apps by remember(token){mutableStateOf(false)}
    val optional=policy.optJSONObject("optionalApps")
    val choices=optional?.keys()?.asSequence()?.filter {
        packageManager.getLaunchIntentForPackage(it)==null
    }?.toList().orEmpty()
    if(choices.isNotEmpty()){
        OutlinedButton(onClick={apps=!apps}) { Text(if(apps)"Close app list" else "Add apps") }
        if(apps)for(pkg in choices){
            Text(pkg)
            val queue=policy.optJSONArray("queuedApps")
            val queued=queue!=null && (0 until queue.length()).any { queue.getString(it)==pkg }
            var result by remember(token,pkg){mutableStateOf("")}
            if(queued)Text("Waiting for parent installation")
            else {
                TextButton(onClick={
                    result=runCatching {
                        val reply=contentResolver.call(android.net.Uri.parse("content://org.kidsphone.policy"),
                            "requestOptional",pkg,null)
                        check(reply?.getBoolean("queued")==true)
                        "Saved. Waiting for sync."
                    }.getOrDefault("Unavailable. Check with a parent.")
                }){Text("Ask a parent to install")}
                if(result.isNotEmpty())Text(result)
            }
        }
    }
    if(controls.isEmpty())return
    OutlinedButton(onClick={settings=!settings}){Text(if(settings)"Close settings" else "Settings")}
    if(!settings)return
    val prefs=getSharedPreferences("appearance",0)
    fun allowed(key:String)=snapshot().let { !it.parent && key in it.settings.controls() }
    if("brightness" in controls){
        var value by remember { mutableFloatStateOf(window.attributes.screenBrightness.takeIf { it>=0 } ?: 0.5f) }
        Text("Launcher brightness")
        Slider(value,{ if(allowed("brightness")){
            value=it
            window.attributes=window.attributes.apply { screenBrightness=value }
        } },valueRange=0.1f..1f)
    }
    if("volume" in controls){
        val audio=getSystemService(AudioManager::class.java)
        val stream=AudioManager.STREAM_MUSIC
        val max=audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        var volume by remember { mutableFloatStateOf(audio.getStreamVolume(stream).toFloat()) }
        Text("Media volume")
        Slider(volume,{ if(allowed("volume")){
            runCatching { audio.setStreamVolume(stream,it.toInt(),0) }
            volume=audio.getStreamVolume(stream).toFloat()
        } },valueRange=0f..max.toFloat())
    }
    if("theme" in controls)TextButton(onClick={
        if(allowed("theme")){
            dark=!dark
            prefs.edit().putBoolean("dark",dark).apply()
        }
    }){Text(if(dark)"Use light theme" else "Use dark theme")}
    if(controls.any { it !in setOf("volume","theme","brightness") })
        Text("Other approved controls are unavailable in this preview.")
}
