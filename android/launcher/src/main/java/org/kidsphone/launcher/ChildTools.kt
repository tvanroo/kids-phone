package org.kidsphone.launcher

import android.media.AudioManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
        OutlinedButton(
            onClick={apps=!apps},
            shape=RoundedCornerShape(10.dp),
            border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),
            modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)
        ) { Text(if(apps)"Close app list" else "Add apps",fontWeight=FontWeight.SemiBold) }
        if(apps) {
            Surface(
                modifier=Modifier.fillMaxWidth(),
                shape=RoundedCornerShape(12.dp),
                color=MaterialTheme.colorScheme.surface,
                border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier=Modifier.padding(16.dp),
                    verticalArrangement=Arrangement.spacedBy(10.dp)
                ) {
                    choices.forEachIndexed { index, pkg ->
                        if(index>0) HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.5f))
                        Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            Text(
                                policy.optJSONObject("appNames")?.optString(pkg,pkg) ?: pkg,
                                style=MaterialTheme.typography.titleSmall,
                                fontWeight=FontWeight.SemiBold,
                                color=MaterialTheme.colorScheme.onSurface
                            )
                            val queue=policy.optJSONArray("queuedApps")
                            val queued=queue!=null && (0 until queue.length()).any { queue.getString(it)==pkg }
                            var result by remember(token,pkg){mutableStateOf("")}
                            if(queued) {
                                Text(
                                    "Waiting for parent installation",
                                    style=MaterialTheme.typography.bodySmall,
                                    color=MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                TextButton(
                                    onClick={
                                        result=runCatching {
                                            val reply=callAgent("requestOptional",pkg,null)
                                            check(reply?.getBoolean("queued")==true)
                                            "Saved. Waiting for sync."
                                        }.getOrDefault("Unavailable. Check with a parent.")
                                    },
                                    contentPadding=PaddingValues(horizontal=0.dp,vertical=4.dp)
                                ){Text("Ask a parent to install")}
                                if(result.isNotEmpty()) Text(
                                    result,
                                    style=MaterialTheme.typography.bodySmall,
                                    color=MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if(controls.isEmpty())return
    OutlinedButton(
        onClick={settings=!settings},
        shape=RoundedCornerShape(10.dp),
        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),
        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)
    ){Text(if(settings)"Close settings" else "Settings",fontWeight=FontWeight.SemiBold)}
    if(!settings)return
    val prefs=getSharedPreferences("appearance",0)
    fun allowed(key:String)=snapshot().let { !it.parent && key in it.settings.controls() }
    Surface(
        modifier=Modifier.fillMaxWidth(),
        shape=RoundedCornerShape(12.dp),
        color=MaterialTheme.colorScheme.surface,
        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier=Modifier.padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)
        ) {
            if("brightness" in controls){
                var value by remember { mutableFloatStateOf(window.attributes.screenBrightness.takeIf { it>=0 } ?: 0.5f) }
                Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Text("Launcher brightness",style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurface)
                    Slider(value,{ if(allowed("brightness")){
                        value=it
                        window.attributes=window.attributes.apply { screenBrightness=value }
                    } },valueRange=0.1f..1f)
                }
            }
            if("volume" in controls){
                val audio=getSystemService(AudioManager::class.java)
                val stream=AudioManager.STREAM_MUSIC
                val max=audio.getStreamMaxVolume(stream).coerceAtLeast(1)
                var volume by remember { mutableFloatStateOf(audio.getStreamVolume(stream).toFloat()) }
                Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Text("Media volume",style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurface)
                    Slider(volume,{ if(allowed("volume")){
                        runCatching { audio.setStreamVolume(stream,it.toInt(),0) }
                        volume=audio.getStreamVolume(stream).toFloat()
                    } },valueRange=0f..max.toFloat())
                }
            }
            if("theme" in controls) OutlinedButton(
                onClick={
                    if(allowed("theme")){
                        dark=!dark
                        prefs.edit().putBoolean("dark",dark).apply()
                    }
                },
                shape=RoundedCornerShape(8.dp),
                border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),
                modifier=Modifier.fillMaxWidth()
            ){Text(if(dark)"Use light theme" else "Use dark theme")}
            if("wallpaper" in controls) OutlinedButton(
                onClick={
                    if(allowed("wallpaper")){
                        wallpaper=(wallpaper+1)%3
                        prefs.edit().putInt("wallpaper",wallpaper).apply()
                    }
                },
                shape=RoundedCornerShape(8.dp),
                border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),
                modifier=Modifier.fillMaxWidth()
            ){Text("Launcher wallpaper · "+listOf("Default","Sky","Berry")[wallpaper])}
            if("timeout" in controls){
                var feedback by remember(token){ mutableStateOf("") }
                if(snapshot().owner){
                    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text("Screen timeout",style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurface)
                        Row(
                            modifier=Modifier.fillMaxWidth(),
                            horizontalArrangement=Arrangement.spacedBy(8.dp)
                        ) {
                            for(seconds in listOf(30,60,120)) OutlinedButton(
                                onClick={
                                    feedback=runCatching {
                                        check(allowed("timeout"))
                                        val reply=callAgent("childTimeout",(seconds*1000).toString(),null)
                                        check(reply?.getBoolean("saved")==true)
                                        "Saved"
                                    }.getOrDefault("Change unavailable")
                                },
                                shape=RoundedCornerShape(8.dp),
                                border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),
                                contentPadding=PaddingValues(horizontal=4.dp,vertical=8.dp),
                                modifier=Modifier.weight(1f)
                            ){Text("$seconds seconds",maxLines=1,style=MaterialTheme.typography.labelMedium)}
                        }
                        if(feedback.isNotEmpty()) Text(
                            feedback,
                            style=MaterialTheme.typography.bodySmall,
                            color=MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }else Text("Screen timeout requires a managed phone",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if("flashlight" in controls){
                var lit by remember(token){mutableStateOf(false)}
                var failed by remember(token){mutableStateOf(false)}
                fun light(on:Boolean)=runCatching {
                    val result=callAgent("flashlight",if(on)"on" else "off",null)
                    check(result?.getBoolean("saved")==true)
                }.isSuccess
                DisposableEffect(token){onDispose { if(lit)light(false) }}
                LaunchedEffect(lit){if(lit){kotlinx.coroutines.delay(120000L);lit=false}}
                OutlinedButton(
                    onClick={failed=!light(!lit);if(!failed)lit=!lit},
                    shape=RoundedCornerShape(8.dp),
                    border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),
                    modifier=Modifier.fillMaxWidth()
                ){
                    Text(if(lit)"Turn flashlight off" else "Flashlight · 2 minutes")
                }
                if(failed) Text(
                    "Flashlight unavailable. Check camera access with a parent.",
                    style=MaterialTheme.typography.bodySmall,
                    color=MaterialTheme.colorScheme.error
                )
            }
            SoundControls(controls)
            if("bluetooth" in controls || "wifi" in controls)
                key(token,controls){ ConnectionTools(controls,snapshot().owner) }
        }
    }
}
