package org.kidsphone.agent

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*

@Composable
internal fun ApprovedInstall(activity:Main,busy:Boolean,tick:Int,
                             submit:(ApprovedApk,Long,Uri)->Unit) {
    val prefs=activity.prefs()
    val approval=remember(tick){activity.apkApproval()}
    activity.installPrefs().getString("installState",null)?.let { Text("Last APK submission · $it") }
    if(approval==null)return
    val start=prefs.getLong("start",-1)
    var selected by remember(approval,start){ mutableStateOf<Uri?>(null) }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        selected=uri?.takeIf { it.scheme=="content" && activity.apkApproval()==approval }
    }
    Text("Approved local APK",style=MaterialTheme.typography.titleMedium)
    if(!activity.owner()) Text("Finish the Android prompt before parent access expires. If it stays open afterward, tap Cancel and request a new approval.")
    Text(approval.pkg+" · version code "+approval.version)
    Text("File SHA-256 · "+approval.sha)
    Text("Publisher certificate SHA-256 · "+approval.signer)
    Text("Choose the exact single APK from the trusted publisher. The phone checks the file and requests fresh approval status before installing. The shortcut stays hidden.")
    if(!activity.owner() && !activity.packageManager.canRequestPackageInstalls()){
        Text("Android has not allowed this agent to request app installs. Check Install unknown apps in Android settings during parent access.")
        return
    }
    OutlinedButton(enabled=!busy,onClick={
        if(activity.active())runCatching { picker.launch("application/vnd.android.package-archive") }
    }) { Text(if(selected==null)"Select approved APK" else "Select another APK") }
    selected?.let { uri->
        Text("Android may install immediately. An update can change or remove app data. Continue only if you trust the publisher and have a backup.")
        Button(enabled=!busy,onClick={
            selected=null
            if(activity.hasWindowFocus() && activity.active())submit(approval,start,uri)
        }) { Text("Verify and install") }
        TextButton(onClick={selected=null}){Text("Cancel selection")}
    }
}
