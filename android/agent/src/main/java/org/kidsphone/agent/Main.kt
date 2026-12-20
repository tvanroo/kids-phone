package org.kidsphone.agent

import android.app.admin.DevicePolicyManager
import android.app.job.*
import android.content.*
import android.os.*
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.*
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import java.security.MessageDigest
import java.util.concurrent.Executors

private fun derive(pin:String,salt:String):String {
    val spec=PBEKeySpec(pin.toCharArray(),salt.toByteArray(),600000,256)
    return try { android.util.Base64.encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(spec).encoded,android.util.Base64.NO_WRAP) } finally {spec.clearPassword()}
}

@Synchronized fun Context.verifyPin(pin:String,confirm:String):String {
    val p=prefs()
    require(pin.matches(Regex("[0-9]{8,16}")))
    if(!p.contains("verifier")){
        require(!p.contains("hosts") && pin==confirm)
        val salt=randomHex(16)
        check(p.edit().putString("salt",salt).putString("verifier",derive(pin,salt)).commit())
        return "Recovery PIN saved. Unlock to pair before handoff."
    }
    if(System.currentTimeMillis()<p.getLong("retry",0)) return "Try again later"
    val count=p.getInt("fails",0)+1
    check(p.edit().putInt("fails",count).putLong("retry",System.currentTimeMillis()+(1000L shl minOf(10,count))).commit())
    val hash=derive(pin,p.getString("salt","")!!)
    if(!MessageDigest.isEqual(hash.toByteArray(),p.getString("verifier","")!!.toByteArray())) return "Access denied"
    check(p.edit().remove("fails").remove("retry").commit())
    session(policy().optInt("offlineMinutes",15))
    return "Parent session active"
}

class Main:ComponentActivity(){
    private val io=Executors.newSingleThreadExecutor()
    private var status by mutableStateOf("Test devices only")
    private var busy by mutableStateOf(false)
    private var version by mutableIntStateOf(0)
    private fun configureKiosk(enable:Boolean):String {
        check(owner() && active())
        val launcher="org.kidsphone.launcher"
        val admin=ComponentName(this,Admin::class.java)
        val dpm=getSystemService(DevicePolicyManager::class.java)
        if(!enable) {
            dpm.clearPackagePersistentPreferredActivities(admin,launcher)
            dpm.setLockTaskPackages(admin,emptyArray())
            return "Test restrictions released. Check the default home app."
        }
        val dial=requireNotNull(getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage)
        val home=ComponentName(launcher,"$launcher.Home")
        check(packageManager.checkSignatures(packageName,launcher)==android.content.pm.PackageManager.SIGNATURE_MATCH)
        check(packageManager.getActivityInfo(home,0).enabled)
        val filter=IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        val apps=policy().optJSONObject("apps")
        val extra=apps?.keys()?.asSequence()?.filter { apps.optString(it)=="allow" }?.toList().orEmpty()
        val packages=(listOf(packageName,launcher,dial)+extra).distinct().toTypedArray()
        val old=dpm.getLockTaskPackages(admin)
        dpm.setLockTaskPackages(admin,packages)
        try {
            dpm.addPersistentPreferredActivity(admin,filter,home)
        } catch (failure:Exception) {
            dpm.setLockTaskPackages(admin,old)
            throw failure
        }
        return "Test allowlist applied"
    }

    private fun task(work:()->String){
        if(busy)return
        busy=true
        io.execute {
            val result=runCatching(work).getOrDefault("Check setup or input and retry")
            runOnUiThread {status=result;busy=false;version++}
        }
    }
    override fun onDestroy(){io.shutdown();super.onDestroy()}
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val pref=prefs()
        getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(72,ComponentName(this,SyncJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).setPeriodic(15*60*1000L).build())
        setContent {
            val scanner=rememberLauncherForActivityResult(ScanContract()){r->r.contents?.let { task { check(active()); sync(it) } }}
            var pin by remember { mutableStateOf("") }
            var confirm by remember { mutableStateOf("") }
            val setup=!pref.contains("verifier")
            LaunchedEffect(Unit){while(true){kotlinx.coroutines.delay(1000);version++}}
            version
            MaterialTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(26.dp),
                    verticalArrangement=Arrangement.spacedBy(14.dp)){
                    Text("Kids Phone",style=MaterialTheme.typography.headlineLarge)
                    Text(if(owner())"Device Owner · experimental" else "Ordinary install · limited protection")
                    Text(if(active()) "Parent mode" else "Kids mode")
                    Text(status)
                    if(!active()){
                        OutlinedTextField(pin,{pin=it},label={Text(if(setup)"Set recovery PIN (8–16 digits)" else "Recovery PIN")},visualTransformation=PasswordVisualTransformation(),singleLine=true)
                        if(setup) OutlinedTextField(confirm,{confirm=it},label={Text("Confirm PIN")},visualTransformation=PasswordVisualTransformation(),singleLine=true)
                        Button(enabled=!busy,onClick={
                            val a=pin;val c=confirm;pin="";confirm=""
                            task {verifyPin(a,c)}
                        }){Text(if(setup)"Save PIN" else "Unlock offline")}
                    } else Button(onClick={ session(0);version++;status="Session ended" }) { Text("Return to kids mode") }
                    if(!setup && active() && !pref.contains("hosts")){
                        Button(enabled=!busy,onClick={scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false))}){Text("Scan Home Assistant QR")}
                    }
                    if(pref.contains("hosts")){
                        Text("Phone · "+pref.getString("id","")!!.takeLast(8))
                        Button(enabled=!busy,onClick={task{sync()}}){Text("Sync now")}
                        if(!active() && pref.contains("policy")){
                            Button(enabled=!busy,onClick={
                                val id=pref.getString("request",null) ?: randomHex(16)
                                pref.edit().putString("request",id).commit()
                                task{sync(request=id)}
                            }){Text("Request parent access")}
                            pref.getString("request",null)?.let{id->
                                Button(enabled=!busy,onClick={task{sync(request=id)}}){Text("Check approval")}
                            }
                        }
                    }
                    if(owner() && active() && pref.contains("policy")){
                        val dns=policy().optString("dns")
                        val vpn=policy().optString("vpn")
                        if(pref.contains("networkChange")){
                            Button(enabled=!busy,onClick={task{NetworkPolicy(this@Main).release()}}){Text("Restore network settings")}
                        } else if(dns.isNotEmpty()){
                            Text("Strict DNS · "+dns)
                            Text(if(vpn.isEmpty()) "No managed VPN" else "Always-on VPN · "+vpn+" · lockdown")
                            Text("Blocks changes to DNS and VPN. May interrupt internet. Verify your recovery PIN first.")
                            Button(enabled=!busy,onClick={task{NetworkPolicy(this@Main).apply(dns,vpn)}}){Text("Apply test network settings")}
                        }
                        Button(onClick={
                            status=runCatching { configureKiosk(true) }.getOrDefault("Setup incomplete. Check the dialer and launcher.")
                        }){Text("Prepare test kiosk")}
                        OutlinedButton(onClick={
                            status=runCatching { configureKiosk(false) }.getOrDefault("Check test kiosk configuration")
                        }){Text("Release test kiosk")}
                    }
                    OutlinedButton(onClick={packageManager.getLaunchIntentForPackage("org.kidsphone.launcher")?.let{startActivity(it)}}){Text("Open launcher")}
                }
            }
        }
    }
}
