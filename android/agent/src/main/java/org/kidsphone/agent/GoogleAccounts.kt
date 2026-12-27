package org.kidsphone.agent

import android.accounts.AccountManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun Context.accountChecks(): JSONObject {
    val dpm=getSystemService(DevicePolicyManager::class.java)
    fun installed(pkg:String)=pkg.isNotEmpty() && runCatching {
        packageManager.getApplicationInfo(pkg,0).enabled
    }.getOrDefault(false)
    val relay=BuildConfig.RELAY_STAGING_PACKAGE
    val present=installed(relay)
    fun grant(name:String)=present &&
        packageManager.checkPermission("android.permission.$name",relay)==PackageManager.PERMISSION_GRANTED
    return JSONObject()
        .put("owner",owner())
        .put("restricted",getSystemService(UserManager::class.java).hasUserRestriction(UserManager.DISALLOW_MODIFY_ACCOUNTS)
            || "com.google" in dpm.accountTypesWithManagementDisabled.orEmpty())
        .put("otherAdmin",dpm.activeAdmins.orEmpty().any { it.packageName!=packageName })
        .put("emmInstalled",installed("com.manageengine.mdm.android"))
        .put("androidPolicy",installed("com.google.android.apps.work.clouddpc"))
        .put("google",AccountManager.get(this).authenticatorTypes.any { it.type=="com.google" })
        .put("relay",present).put("camera",grant("CAMERA")).put("sms",grant("READ_SMS"))
        .put("images",grant(if(Build.VERSION.SDK_INT>=33)"READ_MEDIA_IMAGES" else "READ_EXTERNAL_STORAGE"))
        .put("notifications",present && (Build.VERSION.SDK_INT<33 || grant("POST_NOTIFICATIONS")))
        .put("location",grant("ACCESS_COARSE_LOCATION")).put("precise",grant("ACCESS_FINE_LOCATION"))
}

internal fun setupIntent(action:String):Intent {
    require(action=="add" || action=="remove")
    return Intent(if(action=="add") Settings.ACTION_ADD_ACCOUNT else Settings.ACTION_SYNC_SETTINGS)
        .putExtra(Settings.EXTRA_ACCOUNT_TYPES,arrayOf("com.google"))
        .setPackage("com.android.settings")
}

@Composable internal fun GoogleAccounts(activity:Main, busy:Boolean, foreground:()->Boolean) {
    val start=activity.prefs().getLong("start",0)
    var request by remember(start) { mutableStateOf<JSONObject?>(null) }
    var checking by remember(start) { mutableStateOf(false) }
    var message by remember(start) { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    fun ready()=foreground() && activity.active() && activity.prefs().contains("policy") &&
        activity.prefs().getLong("start",0)==start
    var supported by remember(start) { mutableStateOf(false) }
    fun checkRequest(step:String?=null, share:List<String>?=null) {
        if(!ready() || checking || busy)return
        val id=request?.getString("id")
        val command=share?.let { JSONObject().put("shareAccounts",org.json.JSONArray(it)) } ?: step?.let { JSONObject().put("id",id).put("step",it) }
        checking=true
        scope.launch {
            try {
                val reply=withContext(Dispatchers.IO) {
                    activity.accountExchange(start,command)
                }
                if(!ready())return@launch
                supported=reply.optBoolean("accountSupport")
                request=reply.optJSONObject("accountSetup")
                val current=request
                message=when {
                    !supported -> "This server version does not support account requests."
                    share!=null -> if(reply.optBoolean("accountsShared"))"Snapshot shared with parents." else "Could not share snapshot."
                    current==null -> "No current account request."
                    else -> ""
                }
                if(step=="open"){
                    check(id!=null && current!=null && current.getString("id")==id &&
                        reply.optString("accountOpen")==id && current.getString("stage")=="opening")
                    val checks=activity.accountChecks()
                    check(!checks.getBoolean("restricted") && !checks.getBoolean("otherAdmin") && ready())
                    activity.startActivity(setupIntent(current.getString("action")))
                }
            }catch (_:Exception){
                message="Could not complete the request. Check Android settings and review the request in your family console."
            }finally{checking=false}
        }
    }
    Text("Google accounts",style=MaterialTheme.typography.titleLarge)
    val checks=remember(start) { runCatching { activity.accountChecks() }.getOrNull() }
    if(checks==null) Text("Android account policy could not be checked.")
    else {
        if(checks.getBoolean("restricted") || checks.getBoolean("otherAdmin"))
            Text("Another administrator or device restriction may block account changes.")
        if(checks.getBoolean("emmInstalled") || checks.getBoolean("androidPolicy"))
            Text("Management software is installed. Check the account’s organization policy before signing in.")
        if(checks.getBoolean("relay")) {
            val missing=mapOf("camera" to "QR camera","sms" to "SMS","images" to "photos",
                "notifications" to "notifications","location" to "location","precise" to "precise location")
                .filterKeys { !checks.getBoolean(it) }.values
            Text(if(missing.isEmpty())"Relay staging · Android permissions granted. Check sharing in Relay."
                else "Relay staging · Review "+missing.joinToString())
        }
    }
    Text("Sign in only on Android. Stop if asked to enroll in device management or create a work profile.")
    OutlinedButton(enabled=!checking && !busy,onClick={checkRequest()}) {
        Text(if(checking)"Checking…" else "Check account requests")
    }
    if(message.isNotEmpty())Text(message)
    request?.let { r ->
        val remove=r.getString("action")=="remove"
        Text((if(remove)"Review removal" else "Set up")+" · "+r.getString("kind"))
        Text(r.getString("email"))
        when(r.getString("stage")){
            "review" -> {
                if(remove)Text("Removal can erase synced data from this phone. Select only the requested account in Settings.")
                else Text("Use the address above in Google sign-in. Family Phone cannot choose it for you.")
                Button(enabled=!checking && !busy,onClick={checkRequest("open")}){
                    Text(if(remove)"Open Android account settings" else "Continue to Google sign-in")
                }
            }
            "opening" -> {
                Text("Check the account in Android Settings before reporting the result.")
                Button(enabled=!checking && !busy,onClick={checkRequest("confirmed")}) { Text("I verified the change") }
                TextButton(enabled=!checking && !busy,onClick={checkRequest("cancelled")}) { Text("Did not complete") }
            }
            else -> Text("Result sent to your family console")
        }
    }
    var visible by remember(start) { mutableStateOf<List<String>?>(null) }
    TextButton(onClick={
        visible=if(visible!=null)null else runCatching {
            AccountManager.get(activity).getAccountsByType("com.google").map { it.name }
        }.getOrDefault(emptyList())
    }) { Text(if(visible==null)"Show accounts visible to this app" else "Hide accounts") }
    visible?.let { names ->
        if(names.isEmpty())Text("None visible. Other accounts may exist in Settings.")
        names.forEach { Text(it) }
        if(supported && names.isNotEmpty() && names.size<=20) {
            Text("Share these addresses with device managers in your family console for 15 minutes. Backups may retain them.")
            OutlinedButton(enabled=!checking && !busy,onClick={checkRequest(share=names)}) {
                Text("Share visible addresses")
            }
        }
    }
}
