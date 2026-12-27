package org.kidsphone.agent

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*

@Composable
internal fun PlatformUpdate(activity:Main,busy:Boolean,tick:Int,
                            submit:(PlatformGrant,Long,Uri,Uri)->Unit) {
    val grant=remember(tick){activity.platformApproval()}
    val journal=activity.installPrefs()
    journal.getString("platformState",null)?.let { Text("Family Phone update · $it") }
    if(!activity.supportsPlatformInstall()) {
        Text("Paired updates require Device Owner on Android 12 and 12L. Keep both apps on the same verified build.")
        return
    }
    if(grant==null || journal.contains("platformSession"))return
    val start=activity.prefs().getLong("start",-1)
    var agent by remember(grant,start){mutableStateOf<Uri?>(null)}
    var launcher by remember(grant,start){mutableStateOf<Uri?>(null)}
    fun current()=activity.platformApproval()==grant && activity.prefs().getLong("start",-1)==start
    val pickAgent=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        agent=uri?.takeIf { it.scheme=="content" && current() }
    }
    val pickLauncher=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        launcher=uri?.takeIf { it.scheme=="content" && current() }
    }
    Text("Update both Family Phone apps",style=MaterialTheme.typography.titleMedium)
    if(!activity.owner()) Text("Confirm both Android prompts before parent access expires. If a prompt stays open afterward, tap Cancel and request a new approval.")
    Text("Version code ${grant.version} · Both files must match the approved release and installed signer.")
    if(!activity.owner() && !activity.packageManager.canRequestPackageInstalls()) {
        Text("Allow the agent to request installs in Android settings during parent access.")
        return
    }
    Text("Agent SHA-256 · ${grant.agentSha256}")
    OutlinedButton(enabled=!busy,onClick={
        if(current())runCatching { pickAgent.launch("application/vnd.android.package-archive") }
    }) { Text(if(agent==null)"Choose agent APK" else "Change agent APK") }
    Text("Launcher SHA-256 · ${grant.launcherSha256}")
    OutlinedButton(enabled=!busy,onClick={
        if(current())runCatching { pickLauncher.launch("application/vnd.android.package-archive") }
    }) { Text(if(launcher==null)"Choose launcher APK" else "Change launcher APK") }
    val a=agent
    val l=launcher
    if(a!=null && l!=null) {
        if(a==l)Text("Choose two different files.")
        Text("Keep the phone with you. Both apps may restart and end parent mode. Check the kiosk and both versions after sync.")
        Button(enabled=!busy && a!=l,onClick={
            if(activity.hasWindowFocus() && current()) {
                agent=null
                launcher=null
                submit(grant,start,a,l)
            }
        }) { Text("Verify and update both apps") }
        TextButton(onClick={agent=null;launcher=null}) { Text("Clear selections") }
    }
}
