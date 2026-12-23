package org.kidsphone.agent

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import org.json.JSONObject

private const val PLAY = "com.android.vending"
private val appId = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+""")

internal enum class ParentAction { PLAY_LISTING, REMOVAL_DETAILS }

private fun Context.configuredApps(): Map<String,String> {
    if (!active()) return emptyMap()
    val apps = policy().optJSONObject("apps") ?: return emptyMap()
    return apps.keys().asSequence().filter { appId.matches(it) && it.length <= 255 }
        .associateWith { apps.optString(it) }
        .filterValues { it in setOf("allow","hide","block","ask","install") }
        .toSortedMap()
}

internal fun Context.installedApp(pkg:String): ApplicationInfo? =
    runCatching { packageManager.getApplicationInfo(pkg,0) }.getOrNull()

private fun ApplicationInfo.preloaded() =
    flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

/** Only a preloaded system handler is eligible. Never fall back to a browser or chooser. */
private fun Context.systemTarget(intent:Intent, required:String?=null):Intent? {
    val handler = intent.resolveActivityInfo(packageManager,0) ?: return null
    if (required != null && handler.packageName != required) return null
    if (!handler.exported || !handler.enabled || !handler.applicationInfo.enabled ||
        !handler.applicationInfo.preloaded()) return null
    return intent.setClassName(handler.packageName,handler.name)
}

internal fun Context.alarmSettings():Intent? {
    if(!active() || !owner()) return null
    val uri=Uri.fromParts("package",packageName,null)
    return systemTarget(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,uri))
        ?.takeIf { active() }
}

internal fun Context.parentAppIntent(pkg:String, action:ParentAction):Intent? {
    val mode = configuredApps()[pkg] ?: return null
    val installed = installedApp(pkg)
    if (installed != null && (installed.preloaded() || protectedPackage(pkg))) return null
    val target = when (action) {
        ParentAction.PLAY_LISTING -> {
            if(mode=="install" && (installed!=null || installState()?.let { it.granted && it.pkg==pkg }!=true))
                return null
            if (mode == "block" || pkg == PLAY || pkg == packageName ||
                pkg == "org.kidsphone.launcher" || pkg == policy().optString("vpn") ||
                pkg.startsWith("io.homeassistant.companion.android")) return null
            val uri = Uri.Builder().scheme("market").authority("details")
                .appendQueryParameter("id",pkg).build()
            systemTarget(Intent(Intent.ACTION_VIEW,uri).setPackage(PLAY),PLAY)
        }
        ParentAction.REMOVAL_DETAILS -> {
            if (installed == null) return null
            val uri = Uri.fromParts("package",pkg,null)
            systemTarget(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,uri))
        }
    }
    return target?.takeIf { active() && configuredApps()[pkg] == mode }
}

private fun Context.launchParentApp(pkg:String, action:ParentAction):String {
    val target = parentAppIntent(pkg,action) ?: return "Session or app access changed. Refresh and check again."
    if (!active()) return "Parent session ended."
    startActivity(target)
    return "Check the installed status on return. Refresh if Android is still processing the change."
}

@Composable
internal fun ParentApps(activity:Main, busy:Boolean, tick:Int) {
    val handoff=remember(tick) { activity.installState()?.takeIf { it.granted && activity.active() } }
    if(handoff!=null) {
        val pkg=handoff.pkg
        val left=(handoff.deadline-android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)/1000
        var result by remember(handoff.id) { mutableStateOf("") }
        Text("Approved installation request · $left seconds left",style=MaterialTheme.typography.titleMedium)
        Text(pkg)
        if(activity.installedApp(pkg)!=null) {
            Text("Installation detected. The app stays hidden in kids mode. Sync to report its status.")
        } else {
            Text("Verify the package, publisher, price and permissions before installing. This approval doesn't authorize a file or give the child access.")
            if(activity.parentAppIntent(pkg,ParentAction.PLAY_LISTING)!=null) {
                OutlinedButton(enabled=!busy,onClick={
                    result=runCatching {
                        check(activity.hasWindowFocus() && activity.active() && activity.installState()==handoff)
                        activity.launchParentApp(pkg,ParentAction.PLAY_LISTING)
                    }.getOrDefault("Check the request and parent session again.")
                }) { Text("Review requested app in Google Play") }
            } else Text("A supported Google Play listing is unavailable here.")
            Text("For a local APK, approve the exact file separately in your family console, then sync.")
            if(result.isNotEmpty()) Text(result)
        }
    }
    var expanded by remember { mutableStateOf(false) }
    OutlinedButton(onClick={ expanded = !expanded }) {
        Text(if(expanded) "Close app management" else "Manage configured apps")
    }
    if (!expanded) return
    val apps = activity.configuredApps()
    if (apps.isEmpty()) {
        Text("Add an app rule in your family console and sync this phone.")
        return
    }
    var index by remember { mutableIntStateOf(0) }
    val current = index.coerceIn(0,apps.size-1)
    val pkg = apps.keys.elementAt(current)
    var message by remember(pkg) { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    // Invalidate the observation after Android returns from the store or settings.
    DisposableEffect(activity) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refresh++
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    val installed = remember(pkg,refresh) { activity.installedApp(pkg) }
    val protected = installed != null && (installed.preloaded() || activity.protectedPackage(pkg))
    val canPlay = remember(pkg,refresh,apps[pkg],protected,handoff?.id) {
        activity.parentAppIntent(pkg,ParentAction.PLAY_LISTING) != null
    }
    val canRemove = remember(pkg,refresh,protected) {
        activity.parentAppIntent(pkg,ParentAction.REMOVAL_DETAILS) != null
    }
    fun open(action:ParentAction) {
        message = runCatching {
            check(activity.hasWindowFocus())
            activity.launchParentApp(pkg,action)
        }.getOrDefault("Android could not open that screen. Check parent access and kiosk restrictions.")
    }
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text("App ${current+1} of ${apps.size} · ${apps[pkg]}",style=MaterialTheme.typography.titleMedium)
        Text(pkg)
        Text(when {
            installed == null -> "Installation not detected. Android may limit visibility."
            protected -> "Installed · protected from changes here"
            else -> "Installed"
        })
        if (canPlay) {
            Text("Check the publisher, permissions and price in Google Play before confirming.")
            OutlinedButton(enabled=!busy,onClick={open(ParentAction.PLAY_LISTING)}) {
                Text("Open in Google Play")
            }
        } else if (apps[pkg]=="install" && installed==null && handoff?.pkg!=pkg) {
            Text("Approve a request for this package in your family console, then sync.")
        } else if (!protected && apps[pkg] != "block" && apps[pkg] != "install") {
            Text("Google Play is unavailable or this app is protected.")
        }
        if (canRemove) {
            Text("To remove this app, back up its data first. Choose Uninstall on the next screen or go back to cancel. Reinstalling may not restore your data.")
            OutlinedButton(enabled=!busy,onClick={open(ParentAction.REMOVAL_DETAILS)}) {
                Text("Open Android app details")
            }
        } else if (installed != null && !protected) Text("Android app details unavailable.")
        Text("Return here before the parent session ends. Installation and removal do not change the household rule.")
        if (message.isNotEmpty()) Text(message)
        TextButton(onClick={ refresh++; message="" }) { Text("Refresh installed status") }
        if (current>0) TextButton(onClick={index=current-1}) { Text("Previous app") }
        if (current+1<apps.size) TextButton(onClick={index=current+1}) { Text("Next app") }
    }
}

internal enum class WorkspaceApp(val label:String,vararg val packages:String) {
    CONTACTS("Contacts","com.google.android.contacts","com.android.contacts","com.samsung.android.app.contacts"),
    CALENDAR("Calendar","com.google.android.calendar","com.android.calendar","com.samsung.android.calendar"),
    MAIL("Gmail","com.google.android.gm","com.google.android.gm.lite"),
    DRIVE("Drive","com.google.android.apps.docs"),
    DOCS("Docs","com.google.android.apps.docs.editors.docs"),
    SHEETS("Sheets","com.google.android.apps.docs.editors.sheets"),
    SLIDES("Slides","com.google.android.apps.docs.editors.slides")
}

internal fun Context.workspaceIntent(app:WorkspaceApp,sessionStart:Long):Intent? {
    fun current()=active() && prefs().getLong("start",-1)==sessionStart
    if(!current())return null
    return app.packages.firstNotNullOfOrNull { pkg ->
        runCatching {
            if(packageManager.isPackageSuspended(pkg))return@runCatching null
            val main=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
            // Resolve a single launcher activity, never let a chooser or deep link into this flow.
            val component=packageManager.getLaunchIntentForPackage(pkg)?.component ?: return@runCatching null
            if(component.packageName!=pkg)return@runCatching null
            systemTarget(main.setComponent(component),pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }.getOrNull()
    }?.takeIf { current() }
}

@Composable
internal fun ParentWorkspace(activity:Main,busy:Boolean) {
    val start=activity.prefs().getLong("start",-1)
    var expanded by remember(start) { mutableStateOf(false) }
    var failed by remember(start) { mutableStateOf(false) }
    OutlinedButton(enabled=!busy,onClick={ expanded=!expanded; failed=false }) {
        Text(if(expanded)"Close Workspace" else "Open Workspace")
    }
    if(!expanded)return
    val available=remember(start) { WorkspaceApp.entries.filter { activity.workspaceIntent(it,start)!=null } }
    for(app in available) {
        OutlinedButton(enabled=!busy,onClick={
            failed=runCatching {
                val target=checkNotNull(activity.workspaceIntent(app,start))
                check(activity.hasWindowFocus() && activity.active() && activity.prefs().getLong("start",-1)==start)
                activity.startActivity(target)
                expanded=false
            }.isFailure
        }) { Text(app.label) }
    }
    if(failed)Text("Could not open the app. Check parent access and reopen Workspace.")
    Text("Only supported preinstalled apps appear. Use their normal account and editing controls. Save changes before parent time ends.")
    if(!activity.owner())Text("Ordinary installs cannot close an open app when time runs out.")
}
