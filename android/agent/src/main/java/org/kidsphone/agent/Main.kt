package org.kidsphone.agent

import org.kidsphone.schoolAccess
import android.content.*
import android.os.*
import org.kidsphone.protectFamilyScreen
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.*
import java.util.concurrent.Executors
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType

internal fun pairingCode(status:String):String? =
    Regex("Confirm ([0-9a-f]{8})")
        .matchEntire(status)?.groupValues?.get(1)

class Main:ComponentActivity(){
    private val io=Executors.newSingleThreadExecutor()
    private var status by mutableStateOf("Test devices only")
    private var confirmationStart=-1L
    private fun confirmationVisible()=foreground && active() && confirmationStart==prefs().getLong("start",0)
    private val sessionListener=SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        if(key=="start" || key=="minutes" || key=="boot") {
            invalidatePin()
            if(status.startsWith("Confirm ") && !confirmationVisible())status="Unlock for a replacement code"
        }
    }
    private var foreground by mutableStateOf(false)
    private var visibilityEpoch by mutableLongStateOf(0L)
    internal var busy by mutableStateOf(false)
        private set
    internal var pin by mutableStateOf("")
    internal var confirm by mutableStateOf("")
    private var changing by mutableStateOf(false)
    private var usePassword by mutableStateOf(false)
    private var replacement by mutableStateOf("")
    private var version by mutableIntStateOf(0)
    override fun onResume() {
        super.onResume()
        foreground=true
        if(intent.getBooleanExtra("showContacts",false) && prefs().contains("policy") && !active()){
            ContactUpdates.screen(this,true)
            io.execute { runCatching { if(!active())sync() } }
        }
        io.execute { runCatching { reconcilePlatform() } }
        KioskSupervisor(this).reconcile()
    }

    private var pinEpoch=0L
    private fun invalidatePin(){
        pinEpoch++
        replacement=""
        changing=false
        pin=""
        confirm=""
    }
    override fun onWindowFocusChanged(hasFocus:Boolean){
        if(!hasFocus)invalidatePin()
        super.onWindowFocusChanged(hasFocus)
    }
    override fun onPause() {
        foreground=false
        if(intent.getBooleanExtra("showContacts",false)) ContactUpdates.screen(this,false)
        invalidatePin()
        visibilityEpoch++
        if(status.startsWith("Confirm "))status="Previous code hidden."
        super.onPause()
    }

    @Composable private fun InstallationRequests() {
        version
        val state=installState()
        if(state!=null) {
            Text(state.pkg)
            if(state.granted) {
                val left=(state.deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0)/1000
                if(installedApp(state.pkg)!=null) Text("Installed · A parent must separately allow use.")
                else Text("Approved · Give the phone to a parent to install. $left seconds left.")
            } else {
                Button(enabled=!busy,onClick={task{askForInstall(state.pkg)}}) {
                    Text("Check installation request")
                }
            }
            return
        }
        var choices by remember { mutableStateOf(emptyList<String>()) }
        LaunchedEffect(policy().optLong("revision")) {
            while(true) {
                choices=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    installChoices().sorted()
                }
                kotlinx.coroutines.delay(15000)
            }
        }
        if(choices.isEmpty())return
        var expanded by remember { mutableStateOf(false) }
        OutlinedButton(onClick={expanded=!expanded}) {
            Text(if(expanded)"Close installation choices" else "Ask to install an app")
        }
        if(expanded) {
            Text("A parent installs the app and decides separately whether you can use it.")
            choices.forEach { pkg ->
                Button(enabled=!busy,onClick={task{askForInstall(pkg)}}) { Text("Request installation of $pkg") }
            }
        }
    }

    @Composable private fun AppRequests() {
        version // Reload persisted grants and the countdown on each UI tick.
        val state=appState()
        var choices by remember { mutableStateOf(emptyList<Pair<String,String>>()) }
        LaunchedEffect(policy().optLong("revision"),state?.id,appPause()?.id) {
            choices=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                requestableApps().sorted().map { pkg ->
                    val name=runCatching { packageManager.getApplicationLabel(
                        packageManager.getApplicationInfo(pkg,0)).toString() }.getOrDefault(pkg)
                    pkg to name
                }
            }
        }
        if(choices.isNotEmpty() && !canTimeGrants()) {
            Text("Temporary apps are paused. Ask a parent to enable Alarms & reminders for Kids Phone Agent.")
            return
        }
        if(choices.isNotEmpty()) Text("Temporary apps · School hours still apply")
        for((pkg,name) in choices) {
            if(state!=null && state.pkg!=pkg)continue
            if(state?.granted==true) {
                val seconds=(state.deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0)/1000
                Text("$name approved · $seconds seconds left")
            } else Button(enabled=!busy,onClick={task{askForApp(pkg)}}) {
                Text(if(state==null)"Ask to use $name" else "Check request for $name")
            }
        }
    }

    private fun parentScreenReady()=foreground && !isFinishing && !isDestroyed && hasWindowFocus() &&
        getSystemService(PowerManager::class.java).isInteractive &&
        !getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked

    internal fun submitPin(){
        if(busy || !parentScreenReady() || active())return
        val entered=pin
        val repeated=confirm
        val next=if(changing)replacement else null
        val password=usePassword
        replacement=""
        pin=""
        confirm=""
        val epoch=pinEpoch
        busy=true
        status="Checking…"
        io.execute {
            val result=runCatching { preparePin(entered,repeated,password,next) }.getOrNull()
            runOnUiThread {
                status=when {
                    epoch!=pinEpoch || !parentScreenReady() -> "Check interrupted. Enter it again."
                    result==null -> "Could not check parent access. Keep the phone with a parent."
                    else -> runCatching { result.finish() }.getOrDefault("Check expired. Try again.")
                }
                if(next!=null)changing=false
                busy=false
                version++
            }
        }
    }

    internal fun checkParentAccess(request:String){
        if(busy || !parentScreenReady() || active() || pendingRequest()!=request)return
        invalidatePin()
        val epoch=pinEpoch
        busy=true
        status="Checking parent approval…"
        io.execute {
            val finish=runCatching { prepareParentAccess(request) }.getOrNull()
            runOnUiThread {
                status=when {
                    epoch!=pinEpoch || !parentScreenReady() -> "Check interrupted. Have a parent tap Check approval again."
                    finish==null -> "Could not verify approval. Keep the phone with a parent and try again."
                    else -> runCatching { finish() }.getOrDefault("Check expired. Try again.")
                }
                busy=false
                version++
            }
        }
    }

    internal fun scanned(raw:String?,start:Long)=task {
        synchronized(transportLock) {
            when {
                start<0 || !active() || prefs().getLong("start",0)!=start ->
                    "Parent session ended. Unlock and scan again."
                prefs().contains("hosts") -> "Pairing already started."
                raw==null -> "No code scanned. Check camera access and try again."
                else -> sync(raw)
            }
        }
    }

    private fun task(work:()->String){
        if(busy)return
        invalidatePin()
        busy=true
        val epoch=visibilityEpoch
        val start=prefs().getLong("start",0)
        if(status.startsWith("Confirm "))status="Checking…"
        io.execute {
            val result=runCatching(work).getOrDefault("Check setup or input and retry")
            runOnUiThread {
                confirmationStart=start
                status=if(result.startsWith("Confirm ") && (epoch!=visibilityEpoch || !confirmationVisible()))
                    "Previous code hidden." else result
                busy=false
                version++
            }
        }
    }
    override fun onDestroy(){
        prefs().unregisterOnSharedPreferenceChangeListener(sessionListener)
        io.shutdown()
        super.onDestroy()
    }
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        window.protectFamilyScreen()
        val pref=prefs()
        pref.registerOnSharedPreferenceChangeListener(sessionListener)
        ensurePeriodicSync()
        setContent {
            val phonePermission=rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
            ){ version++ }
            var pairingSession by rememberSaveable { mutableLongStateOf(-1L) }
            val scanner=rememberLauncherForActivityResult(ScanContract()){ result ->
                val start=pairingSession
                pairingSession=-1L
                scanned(result.contents,start)
            }
            var repairSession by remember { mutableLongStateOf(-1L) }
            val repairScanner=rememberLauncherForActivityResult(ScanContract()){ result ->
                val start=repairSession
                repairSession=-1L
                result.contents?.let { raw ->
                    task {
                        check(start>=0 && start==pref.getLong("start",0) && active())
                        repairCredential(raw)
                    }
                }
            }
            version
            val setup=!pref.contains("verifier")
            LaunchedEffect(Unit){
                while(true){
                    kotlinx.coroutines.delay(1000)
                    if(status.startsWith("Confirm ") && !confirmationVisible())status="Unlock for a replacement code"
                    version++
                }
            }
            if(status.startsWith("Confirm ")) {
                LaunchedEffect(confirmationStart) {
                    val end=confirmationStart+pref.getInt("minutes",0)*60000L
                    kotlinx.coroutines.delay((end-SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                    if(status.startsWith("Confirm ") && !confirmationVisible())
                        status="Unlock for a replacement code"
                }
            }
            val code=pairingCode(status)?.takeIf { confirmationVisible() }
            // Leaving setup hides the digits. Approval can still arrive while
            // the parent is away, so resume checks without requesting a new code.
            val enrollment=pref.getString("id",null)
            val start=pref.getLong("start",0)
            if(foreground && active() && enrollment!=null && pref.contains("hosts")){
                // Revealing or clearing a code must not restart the retry timer.
                LaunchedEffect(enrollment,start,visibilityEpoch){
                    if(pref.contains("policy"))return@LaunchedEffect
                    val epoch=visibilityEpoch
                    val until=SystemClock.elapsedRealtime()+180_000L
                    fun waiting()=foreground && epoch==visibilityEpoch && active() &&
                        start==pref.getLong("start",0) && enrollment==pref.getString("id",null)
                    while(waiting()){
                        kotlinx.coroutines.delay(2500)
                        if(!waiting())break
                        if(busy)continue
                        if(pref.contains("policy")){
                            status="Phone connected. Settings received."
                            break
                        }
                        if(SystemClock.elapsedRealtime()>=until){
                            status="Still waiting. Check your connection and tap Sync now. If the code expired, restart pairing."
                            break
                        }
                        val previous=status
                        val response=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
                            runCatching { syncSetup(start,enrollment) }.getOrNull()
                        }
                        if(!waiting())break
                        if(busy || previous!=status)continue
                        if(pref.contains("policy")){
                            status="Phone connected. Settings received."
                            break
                        }
                        if(response?.startsWith("Pairing rejected")==true){
                            status="Code expired or rejected. Restart pairing and scan a new QR code."
                            break
                        }
                        if(pairingCode(status)==null)status=if(response?.startsWith("Waiting for confirmation")==true)
                            "Waiting for approval." else "Connection interrupted. Retrying automatically."
                    }
                }
            }
            version
            MaterialTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(26.dp),
                    verticalArrangement=Arrangement.spacedBy(14.dp)){
                    if(intent.getBooleanExtra("showContacts",false) && pref.contains("policy") && !active()){
                        val current=policy()
                        val access=if(current.has("textPlan"))runCatching { textAccess(current) }.getOrDefault(org.json.JSONObject()) else null
                        AddressBook(access,pref.getString("contactCountry",null),visibleDirectory(current),pref.getString("outgoingContact",null),busy,
                            onBack={ finish() }, onSync={ task { sync() } }, onSave={ contact ->
                                task {
                                    synchronized(transportLock) {
                                        check(!active() && !pref.contains("outgoingContact"))
                                        check(pref.edit().putString("outgoingContact",contact.toString()).commit())
                                        sync()
                                    }
                                }
                            },onCancel={task {
                                synchronized(transportLock) { check(pref.edit().remove("outgoingContact").commit()) }
                                "Local draft removed"
                            }})
                        return@Column
                    }
                    Text("Kids Phone",style=MaterialTheme.typography.headlineLarge)
                    Text(if(owner())"Device Owner · experimental" else "Ordinary install · limited protection")
                    val paired=pref.contains("policy")
                    val connected=pref.contains("hosts")
                    val parent=active()
                    val savedPassword=pref.getBoolean("recoveryPassword",false)
                    val kind=if(savedPassword)"password" else "PIN"
                    if(!paired && !changing){
                        val step=when {
                            setup -> "1 of 4 · Set parent access"
                            !parent -> "2 of 4 · Unlock to pair"
                            !connected -> "3 of 4 · Scan the QR code"
                            else -> "4 of 4 · Confirm this phone"
                        }
                        Text(step,style=MaterialTheme.typography.titleLarge)
                        Text(when {
                            setup -> "Save a private PIN or password. Enter it once more to unlock the QR scanner."
                            !parent -> "Enter your recovery $kind and tap Unlock offline to continue pairing."
                            !connected -> "In Home Assistant, open Kids Phone, choose the child and tap Pair phone."
                            code!=null -> "Enter this code in Home Assistant and select Confirm phone."
                            else -> "If you already confirmed, keep this screen open. If you need a new code, tap Get replacement code."
                        })
                    } else if(!changing)Text(if(parent) "Parent mode" else "Kids mode")
                    if(code!=null){
                        Card(Modifier.fillMaxWidth()){
                            Column(Modifier.padding(16.dp)){
                                Text("Pairing code",style=MaterialTheme.typography.titleMedium)
                                Text(code.chunked(4).joinToString(" "),style=MaterialTheme.typography.headlineLarge)
                                Text("Waiting for Home Assistant…")
                            }
                        }
                        Text("Keep this screen open. Setup finishes automatically.")
                        var details by remember(code){mutableStateOf(false)}
                        TextButton(onClick={details=!details}){Text("Phone details")}
                        if(details)Text("Phone ID ending in "+pref.getString("id","")!!.takeLast(8))
                    } else if(!status.startsWith("Confirm ") || confirmationVisible())Text(status)
                    KioskSupervisor(this@Main).warning()?.let { Text(it) }
                    if(!parent && pref.getBoolean("managedKiosk",false) && !phoneStateAccess())
                        Text("Incoming calls may be hidden. Have a parent restore Phone access for the Agent.")
                    if(!active()){
                        val retry=pinRetrySeconds()
                        val ready=!busy && retry==0L
                        if(retry>0 && !busy)Text("Try again in $retry seconds")
                        val currentPassword=if(setup)usePassword else savedPassword
                        if(changing)Text("Change recovery access",style=MaterialTheme.typography.titleLarge)
                        if(!setup) RecoveryField(if(changing)"Current $kind" else "Recovery $kind",pin,savedPassword,ready){pin=it}
                        if(setup || changing){
                            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                for(option in listOf(false,true)){
                                    FilterChip(selected=option==usePassword,enabled=ready,onClick={
                                        pin="";confirm="";replacement="";usePassword=option
                                    },label={Text(if(option)"Password" else "PIN")})
                                }
                            }
                            val label=if(usePassword)"password" else "PIN"
                            Text(if(usePassword)"Use 4–64 characters with at least one letter. Longer passwords are stronger."
                                else "Use 4–16 digits. A longer PIN is harder to guess. Avoid birthdays.")
                            RecoveryField(if(setup)"Set recovery $label" else "New $label",
                                if(setup)pin else replacement,usePassword,ready){if(setup)pin=it else replacement=it}
                            RecoveryField("Confirm $label",confirm,usePassword,ready){confirm=it}
                            val chosen=if(setup)pin else replacement
                            if(confirm.isNotEmpty() && chosen!=confirm)Text("The entries must match.")
                        }
                        val valid=validRecovery(pin,currentPassword) && when{
                            changing -> validRecovery(replacement,usePassword) && replacement==confirm
                            setup -> confirm==pin
                            else -> true
                        }
                        Button(enabled=ready && valid,onClick={submitPin()}){
                            Text(when {
                                changing -> "Save change"
                                !setup -> "Unlock offline"
                                usePassword -> "Save password"
                                else -> "Save PIN"
                            })
                        }
                        if(!setup) TextButton(enabled=ready,onClick={
                            val begin=!changing
                            invalidatePin()
                            usePassword=savedPassword
                            changing=begin
                        }){Text(if(changing)"Cancel change" else "Change PIN or password")}
                    } else {
                        if(!setup && !connected){
                            Button(enabled=!busy,onClick={
                                pairingSession=pref.getLong("start",0)
                                scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false))
                            }){Text("Scan Home Assistant QR")}
                        }
                        if(paired)ParentWorkspace(this@Main,busy)
                        Button(onClick={ session(0);version++;status="Session ended" }) { Text("Return to kids mode") }
                    }
                    if(pref.contains("hosts")){
                        if(active() && !pref.contains("policy")){
                            Text("A replacement invalidates the previous code. The original three-minute deadline and attempt limit still apply.")
                            OutlinedButton(enabled=!busy,onClick={task{renewConfirmation()}}){Text("Get replacement code")}
                            OutlinedButton(enabled=!busy,onClick={task{restartPairing()}}){Text("Restart pairing")}
                        }
                        val lastSync=pref.getLong("lastPolicySyncAt",0)
                        if(paired && lastSync>0){
                            val date=java.text.DateFormat.getDateTimeInstance(
                                java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
                            Text("Last policy sync · "+date.format(java.util.Date(lastSync)))
                        }
                        if(code==null && (paired || parent))Button(enabled=!busy,onClick={
                            task { if(paired)sync() else syncSetup(start,enrollment) }
                        }){Text("Sync now")}
                        if(active() && pref.contains("studio")){
                            val report=studioReport()?.optJSONObject("apps")
                            if(report!=null)for(pkg in report.keys()){
                                if(report.optString(pkg) !in setOf("requested","missing"))continue
                                OutlinedButton(enabled=!busy,onClick={
                                    if(active() && studioReport()?.optJSONObject("apps")?.optString(pkg) in setOf("requested","missing")){
                                        runCatching {
                                            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                                                android.net.Uri.parse("market://details?id="+android.net.Uri.encode(pkg)))
                                                .setPackage("com.android.vending"))
                                        }.onFailure { status="Google Play unavailable. Check the app in parent setup." }
                                    }
                                }){Text("Open in Google Play · "+pkg)}
                            }
                        }
                        if(active() && pref.contains("policy")){
                            Text("If the phone credential stays unavailable after unlocking Android and retrying sync, scan the owner’s repair QR for this phone. Confirm the code in Home Assistant, then sync again.")
                            OutlinedButton(enabled=!busy,onClick={
                                if(active()){
                                    repairSession=pref.getLong("start",0)
                                    repairScanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false))
                                }
                            }){Text("Scan repair QR")}
                            Text("After restoring a Home Assistant backup, use this code only in the owner’s recovery panel.")
                            OutlinedButton(enabled=!busy,onClick={task{requestRestoreCode()}}){Text("Get restore code")}
                        }
                        if(!active() && pref.contains("policy")){
                            if(policy().installRule()!=null) InstallationRequests()
                            if(policy().appRule()!=null) AppRequests()
                            policy().contactRule()?.let { rule ->
                                val state=contactState()
                                var number by remember(state?.id) { mutableStateOf("") }
                                if(state?.granted==true) {
                                    val seconds=(state.deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0)/1000
                                    Text("Texting "+state.number+" · $seconds seconds left")
                                } else if(state!=null) {
                                    Text("Requested texting with "+state.number)
                                    Button(enabled=!busy,onClick={task{askForContact(state.number)}}) {
                                        Text("Check contact request")
                                    }
                                } else {
                                    Text("Ask a parent to text a number for up to "+rule.optInt("minutes")+" minutes today.")
                                    val country=pref.getString("contactCountry",null)
                                    val normalized=ContactNumberField(number,country) { number=it }
                                    Button(enabled=!busy && normalized!=null,onClick={
                                        val requested=normalized ?: return@Button
                                        task{askForContact(requested)}
                                    }){Text("Ask to text this number")}
                                }
                            }
                            scheduleTarget()?.let { pause ->
                                val state=scheduleState()
                                if(!canTimeGrants()) {
                                    Text("Schedule exceptions are paused. Ask a parent to enable Alarms & reminders for Kids Phone Agent.")
                                    return@let
                                }
                                Text(pause.label+" · School rules still apply")
                                if(state?.granted==true) {
                                    val seconds=(state.deadline-android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)/1000
                                    Text("Schedule exception · $seconds seconds left")
                                } else if(state==null) {
                                    Button(enabled=!busy,onClick={task{askForSchedule()}}) {
                                        Text("Ask for a schedule exception")
                                    }
                                } else {
                                    Text("Waiting for a parent. This screen checks automatically.")
                                    if(foreground)LaunchedEffect(state.id,visibilityEpoch){
                                        val epoch=visibilityEpoch
                                        var delayMs=4000L
                                        while(foreground && epoch==visibilityEpoch){
                                            kotlinx.coroutines.delay(delayMs)
                                            if(busy || !foreground || epoch!=visibilityEpoch || active())continue
                                            val current=scheduleState()
                                            if(current?.id!=state.id || current.granted)break
                                            val before=status
                                            // Only retry the original ID. Never start a new request
                                            // when the pause ends or a policy change invalidates it.
                                            val result=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
                                                runCatching { sync(schedule=state.id) }.getOrNull()
                                            }
                                            if(!foreground || epoch!=visibilityEpoch || active())break
                                            if(!busy && before==status && result!=null)status=result
                                            delayMs=(delayMs*2).coerceAtMost(30000L)
                                            version++
                                        }
                                    }
                                }
                            }
                            val accessRequest=pendingRequest()
                            if(accessRequest==null) {
                                Button(enabled=!busy,onClick={
                                    task{sync(request=beginRequest())}
                                }){Text("Request parent access")}
                            } else {
                                val suffix=pref.getString("id","").orEmpty().takeLast(6)
                                val left=pref.getLong("requestStart",0)+120000L-SystemClock.elapsedRealtime()
                                Text("Phone ending in $suffix · ${(left.coerceAtLeast(0)+999)/1000} seconds left")
                                Text("Have a parent hold this phone, approve the request in the family console or Home Assistant, then tap Check approval here.")
                                Button(enabled=!busy,onClick={checkParentAccess(accessRequest)}){Text("Check approval")}
                            }
                        }
                    }
                    if(active() && pref.contains("policy")) {
                        GoogleAccounts(this@Main,busy) { foreground }
                        ParentApps(this@Main,busy,version)
                        PlatformUpdate(this@Main,busy,version) { grant,start,agent,launcher->
                            task {
                                runCatching {
                                    check(active() && platformApproval()==grant && pref.getLong("start",-1)==start)
                                    require(agent.scheme=="content" && launcher.scheme=="content" && agent!=launcher)
                                    requireNotNull(contentResolver.openInputStream(agent)).use { a->
                                        requireNotNull(contentResolver.openInputStream(launcher)).use { l->
                                            installPlatform(a,l,grant,start)
                                        }
                                    }
                                    "Update submitted. Check both versions after sync."
                                }.getOrElse { it.installFailure("Update not confirmed. Check both files, parent access, approval and connection.") }
                            }
                        }
                        ApprovedInstall(this@Main,busy,version) { grant,start,uri->
                            task {
                                runCatching {
                                    check(active() && uri.scheme=="content" && apkApproval()==grant)
                                    requireNotNull(contentResolver.openInputStream(uri)).use { installApproved(it,grant,start) }
                                    "Submitted to Android. Check installation status."
                                }.getOrElse { it.installFailure("Could not install. Check the file, approval, connection and parent session.") }
                            }
                        }
                    }
                    if(owner() && active() && pref.contains("policy")){
                        val exact=KioskSupervisor(this@Main).exactAccess()
                        Text(if(exact) "Alarms & reminders · available" else
                            "Android may delay automatic return if the agent stops. Allow Alarms & reminders for Kids Phone Agent before handoff.")
                        if(!exact) OutlinedButton(enabled=!busy,onClick={
                            runCatching {
                                val target=requireNotNull(alarmSettings())
                                check(active())
                                startActivity(target)
                            }.onFailure {
                                status="In Android Settings, open Special app access, then Alarms & reminders and choose Kids Phone Agent."
                            }
                        }) { Text("Open Alarms & reminders") }
                        val usesSchool=policy().optJSONObject("school")?.optString("zone").orEmpty().isNotEmpty()
                        val zones=policy().optJSONObject("textPlan")?.optJSONArray("rules")
                        val usesTextZone=zones!=null && (0 until zones.length()).any { zones.getJSONObject(it).optString("zone").isNotEmpty() }
                        if(usesSchool || usesTextZone) {
                            Text("Location rules · Checks the last available location when needed. No location history is saved by Kids Phone. Missing or uncertain location uses the normal schedule.")
                            if(usesSchool && !pref.contains("boundary"))Text("No school boundary received. Check the zone in Home Assistant and sync.")
                            if(!schoolAccess(background=true)){
                                Text("For checks outside the launcher, open Permissions, choose Location, enable precise location and allow all the time. Give the launcher precise access while in use separately.")
                                OutlinedButton(onClick={
                                    runCatching {
                                        check(active())
                                        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            android.net.Uri.parse("package:"+packageName)))
                                    }.onFailure { status="Open the agent's app permissions in Android settings." }
                                }){Text("Open agent location settings")}
                            }else Text("Agent location permission granted. This does not confirm a recent location.")
                        }
                        val dns=policy().optString("dns")
                        val vpn=policy().optString("vpn")
                        if(pref.contains("networkChange")){
                            if(!NetworkPolicy(this@Main).setupIntact())
                                Text("Network setup needs attention. Check that your VPN app is installed and enabled. Restore settings before switching providers.")
                            Button(enabled=!busy,onClick={task{NetworkPolicy(this@Main).release()}}){Text("Restore network settings")}
                        } else if(dns.isNotEmpty()){
                            Text("Strict DNS · "+dns)
                            Text(if(vpn.isEmpty()) "No managed VPN" else "Always-on VPN · "+vpn+" · lockdown")
                            Text("Blocks changes to DNS and VPN. May interrupt internet. Verify your recovery PIN first.")
                            Button(enabled=!busy,onClick={task{NetworkPolicy(this@Main).apply(dns,vpn)}}){Text("Apply test network settings")}
                        }
                        Text("Kids mode limits app installs, account and user changes, date and network settings, overlays and secure lock screen notifications. Verify the dialer, lock screen and recovery PIN before handoff.")
                        val phoneAccess=phoneStateAccess()
                        if(!phoneAccess){
                            Text("Incoming calls can be hidden in kiosk mode. Allow Phone access so the Agent can open Android’s call screen when the phone rings. The Agent does not read caller numbers or answer calls.")
                            OutlinedButton(enabled=!busy,onClick={
                                if(active())phonePermission.launch(android.Manifest.permission.READ_PHONE_STATE)
                            }) { Text("Allow Phone access") }
                            Text("If no prompt appears, open Android Settings → Apps → Kids Phone Agent → Permissions → Phone.")
                        } else Text("Phone permission granted. Test incoming calls before handoff.")
                        Button(enabled=phoneAccess && !busy,onClick={
                            if(!active() || !phoneStateAccess())return@Button
                            status=runCatching { KioskSupervisor(this@Main).configure(true) }.getOrDefault("Setup incomplete. Check the dialer and launcher.")
                        }){Text("Prepare test kiosk")}
                        OutlinedButton(onClick={
                            status=runCatching { KioskSupervisor(this@Main).configure(false) }.getOrDefault("Check test kiosk configuration")
                        }){Text("Release test kiosk")}
                    }
                    if(paired)OutlinedButton(onClick={packageManager.getLaunchIntentForPackage("org.kidsphone.launcher")?.let{startActivity(it)}}){Text("Open launcher")}
                }
            }
        }
    }
}


@Composable
private fun RecoveryField(label:String,value:String,password:Boolean,ready:Boolean,update:(String)->Unit) {
    OutlinedTextField(value,{updated->
        if(password || updated.all { it in '0'..'9' })update(updated)
    },modifier=Modifier.fillMaxWidth(),enabled=ready,label={Text(label)},
        visualTransformation=PasswordVisualTransformation(),
        keyboardOptions=KeyboardOptions(keyboardType=if(password)KeyboardType.Password else KeyboardType.NumberPassword),
        singleLine=true)
}
