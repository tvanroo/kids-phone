package org.kidsphone.agent

import org.kidsphone.schoolAccess
import android.content.*
import android.os.*
import org.kidsphone.protectFamilyScreen
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.*
import java.util.concurrent.Executors
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType

internal fun pairingCode(status:String):String? =
    Regex("Confirm ([0-9a-f]{8})")
        .matchEntire(status)?.groupValues?.get(1)

internal fun Context.launcherSupportsSms(): Boolean =
    runCatching {
        packageManager.queryBroadcastReceivers(
            Intent("android.provider.Telephony.SMS_DELIVER").setPackage("org.kidsphone.launcher"), 0
        ).isNotEmpty()
    }.getOrDefault(false)

internal fun Context.launcherHoldsSmsRole(): Boolean {
    val report = org.json.JSONObject()
    reportSmsAccess(report)
    return report.optBoolean("sms", false)
}

internal fun Context.grantLauncherSmsPermissions() {
    if (!owner() || !launcherSupportsSms()) return
    val dpm = getSystemService(android.app.admin.DevicePolicyManager::class.java)
    val admin = ComponentName(this, Admin::class.java)
    val perms = listOf(
        android.Manifest.permission.READ_SMS,
        android.Manifest.permission.RECEIVE_SMS,
        android.Manifest.permission.SEND_SMS
    )
    for (perm in perms) {
        runCatching {
            dpm.setPermissionGrantState(
                admin, "org.kidsphone.launcher", perm,
                android.app.admin.DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
            )
        }
    }
}

internal fun Context.requiredPermissionsReady(): Boolean {
    if (!phoneStateAccess()) return false
    val pm = packageManager
    val launcher = "org.kidsphone.launcher"
    val base = listOf(
        android.Manifest.permission.READ_CONTACTS,
        android.Manifest.permission.READ_CALENDAR,
        android.Manifest.permission.WRITE_CALENDAR
    )
    val all = if (launcherSupportsSms()) {
        base + listOf(
            android.Manifest.permission.READ_SMS,
            android.Manifest.permission.RECEIVE_SMS,
            android.Manifest.permission.SEND_SMS
        )
    } else base
    return all.all {
        pm.checkPermission(it, launcher) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}

internal fun Context.enableFullProtection():String = synchronized(transportLock) {
    check(owner() && active() && prefs().contains("policy"))
    val dpm=getSystemService(android.app.admin.DevicePolicyManager::class.java)
    val admin=ComponentName(this,Admin::class.java)
    val steps=mutableListOf<String>()
    val perms=mutableListOf(
        packageName to android.Manifest.permission.READ_PHONE_STATE,
        "org.kidsphone.launcher" to android.Manifest.permission.READ_CONTACTS,
        "org.kidsphone.launcher" to android.Manifest.permission.READ_CALENDAR,
        "org.kidsphone.launcher" to android.Manifest.permission.WRITE_CALENDAR
    )
    if(launcherSupportsSms()){
        perms.add("org.kidsphone.launcher" to android.Manifest.permission.READ_SMS)
        perms.add("org.kidsphone.launcher" to android.Manifest.permission.RECEIVE_SMS)
        perms.add("org.kidsphone.launcher" to android.Manifest.permission.SEND_SMS)
    }
    var granted=0
    for((pkg,perm) in perms){
        val ok=runCatching {
            dpm.setPermissionGrantState(admin,pkg,perm,
                android.app.admin.DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        }.getOrDefault(false)
        if(ok) granted++
    }
    steps.add("Permissions: $granted/${perms.size} ready")
    val p=policy()
    val dns=p.optString("dns")
    val vpn=p.optString("vpn")
    if(dns.isNotEmpty() && !prefs().contains("networkChange")){
        val net=runCatching { NetworkPolicy(this).apply(dns,vpn) }.getOrDefault("Network setup skipped.")
        steps.add(net)
    }
    val kiosk=runCatching { KioskSupervisor(this).configure(true) }.getOrDefault("Kiosk setup incomplete.")
    steps.add(kiosk)
    val synced=runCatching { sync() }.getOrDefault("Sync pending.")
    if(synced.startsWith("Received policy")) steps.add("Synced status to family console.")
    steps.joinToString(" · ")
}

private val KidsPhoneColorScheme = lightColorScheme(
    primary = Color(0xFF004541),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2F0),
    onPrimaryContainer = Color(0xFF004541),
    secondary = Color(0xFF3E6561),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFBEE8E3),
    onSecondaryContainer = Color(0xFF1F4440),
    background = Color(0xFFF2F6F5),
    onBackground = Color(0xFF141D1C),
    surface = Color.White,
    onSurface = Color(0xFF141D1C),
    surfaceVariant = Color(0xFFEBF2F0),
    onSurfaceVariant = Color(0xFF475553),
    outline = Color(0xFFD0DBD8),
    error = Color(0xFFBA1A1A),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A)
)

private val ActionShape = RoundedCornerShape(8.dp)
private val CardShape = RoundedCornerShape(12.dp)

@Composable
private fun AgentCard(
    accent:Boolean=false,
    content:@Composable ColumnScope.()->Unit
) {
    Surface(
        modifier=Modifier.fillMaxWidth(),
        shape=CardShape,
        color=if(accent) Color(0xFFF6FBF9) else MaterialTheme.colorScheme.surface,
        border=BorderStroke(1.dp,if(accent) Color(0xFF115E59) else MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier=Modifier.padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp),
            content=content
        )
    }
}

@Composable
private fun ExpandableCard(
    title:String,
    subtitle:String,
    initiallyExpanded:Boolean=false,
    content:@Composable ColumnScope.()->Unit
) {
    var expanded by rememberSaveable(title) { mutableStateOf(initiallyExpanded) }
    Surface(
        modifier=Modifier.fillMaxWidth(),
        shape=CardShape,
        color=MaterialTheme.colorScheme.surface,
        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier=Modifier.fillMaxWidth()) {
            Row(
                modifier=Modifier.fillMaxWidth().clickable { expanded=!expanded }.padding(horizontal=16.dp,vertical=14.dp),
                verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.SpaceBetween
            ) {
                Column(modifier=Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Text(title,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurface)
                    Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(if(expanded) "▴" else "▾",style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(expanded) {
                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.6f))
                Column(
                    modifier=Modifier.padding(16.dp),
                    verticalArrangement=Arrangement.spacedBy(10.dp),
                    content=content
                )
            }
        }
    }
}

@Composable
private fun StatusPill(text:String, positive:Boolean=true, warning:Boolean=false) {
    val bg=when {
        warning -> Color(0xFFFEF3C7)
        positive -> Color(0xFFDCFCE7)
        else -> Color(0xFFE3ECE9)
    }
    val fg=when {
        warning -> Color(0xFF78350F)
        positive -> Color(0xFF14532D)
        else -> Color(0xFF475553)
    }
    Surface(shape=RoundedCornerShape(50),color=bg) {
        Text(text,modifier=Modifier.padding(horizontal=10.dp,vertical=4.dp),
            color=fg,style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.SemiBold)
    }
}

@Composable
private fun StepProgressBar(stepIndex:Int, total:Int=4) {
    Row(modifier=Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        for(i in 1..total) {
            Surface(
                modifier=Modifier.weight(1f).height(6.dp),
                shape=RoundedCornerShape(50),
                color=when {
                    i < stepIndex -> Color(0xFF15803D)
                    i == stepIndex -> MaterialTheme.colorScheme.primary
                    else -> Color(0xFFD0DBD8)
                }
            ) {}
        }
    }
}

@Composable
private fun ChecklistRow(label:String, done:Boolean, active:Boolean=false) {
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Surface(
            modifier=Modifier.size(20.dp),
            shape=RoundedCornerShape(50),
            color=when {
                done -> Color(0xFFDCFCE7)
                active -> MaterialTheme.colorScheme.primary
                else -> Color(0xFFE3ECE9)
            }
        ) {
            Box(contentAlignment=Alignment.Center) {
                Text(
                    if(done) "✓" else if(active) "•" else "",
                    color=when {
                        done -> Color(0xFF15803D)
                        active -> Color.White
                        else -> Color(0xFF475553)
                    },
                    fontSize=11.sp,
                    fontWeight=FontWeight.Bold
                )
            }
        }
        Text(
            label,
            style=MaterialTheme.typography.bodyMedium,
            fontWeight=if(active) FontWeight.SemiBold else FontWeight.Normal,
            color=if(active || done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun NoticeBanner(text:String, warning:Boolean=false) {
    Surface(
        modifier=Modifier.fillMaxWidth(),
        shape=RoundedCornerShape(10.dp),
        color=if(warning) Color(0xFFFEF3C7) else MaterialTheme.colorScheme.primaryContainer
    ) {
        Text(text,modifier=Modifier.padding(12.dp),
            color=if(warning) Color(0xFF78350F) else MaterialTheme.colorScheme.onPrimaryContainer,
            style=MaterialTheme.typography.bodyMedium)
    }
}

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
            val smsRoleLauncher=rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
            ){ task { sync() } }
            var pairingSession by rememberSaveable { mutableLongStateOf(-1L) }
            val scanner=rememberLauncherForActivityResult(ScanContract()){ result ->
                val start=pairingSession
                pairingSession=-1L
                scanned(result.contents,start)
            }
            var pendingReplaceQr by remember { mutableStateOf<String?>(null) }
            var repairSession by remember { mutableLongStateOf(-1L) }
            val repairScanner=rememberLauncherForActivityResult(ScanContract()){ result ->
                val start=repairSession
                repairSession=-1L
                result.contents?.let { raw ->
                    if(runCatching { parsePairingQr(raw) }.isSuccess) {
                        pendingReplaceQr=raw
                    } else task {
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
            MaterialTheme(colorScheme=KidsPhoneColorScheme){
                Surface(modifier=Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
                Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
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
                    val paired=pref.contains("policy")
                    val connected=pref.contains("hosts")
                    val parent=active()
                    val savedPassword=pref.getBoolean("recoveryPassword",false)
                    val kind=if(savedPassword)"password" else "PIN"
                    val kioskActive=pref.getBoolean("managedKiosk",false)
                    var smsSupported by remember { mutableStateOf(false) }
                    var smsReady by remember { mutableStateOf(false) }
                    var permsReady by remember { mutableStateOf(false) }
                    var dnsReady by remember { mutableStateOf(false) }
                    LaunchedEffect(version,foreground,paired,parent){
                        if(owner() && parent && paired){
                            val (sSupp,sReady,pReady,dReady)=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
                                val supported=launcherSupportsSms()
                                val holds=if(supported) launcherHoldsSmsRole() else true
                                val perms=requiredPermissionsReady()
                                val dns=policy().optString("dns").isEmpty() ||
                                    (pref.contains("networkChange") && runCatching { NetworkPolicy(this@Main).setupIntact() }.getOrDefault(false))
                                arrayOf(supported,holds,perms,dns)
                            }
                            smsSupported=sSupp
                            smsReady=sReady
                            permsReady=pReady
                            dnsReady=dReady
                        }
                    }
                    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Text("KIDS PHONE",style=MaterialTheme.typography.labelSmall,
                            color=MaterialTheme.colorScheme.primary,letterSpacing=1.5.sp,fontWeight=FontWeight.Bold)
                        Text("Kids Phone Agent",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            StatusPill(if(owner())"Device Owner" else "Ordinary install",positive=owner(),warning=!owner())
                            if(paired && !changing) StatusPill(if(parent)"Parent mode" else "Kids mode",positive=kioskActive || parent,warning=!parent && !kioskActive)
                            if(owner() && paired) StatusPill(if(kioskActive)"Locked kiosk ready" else "Protection off",positive=kioskActive,warning=!kioskActive)
                        }
                    }
                    pendingReplaceQr?.let { qr ->
                        AgentCard(accent=true){
                            Text("Replace existing pairing?",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                            Text("This phone is already paired. Replacing it disconnects the current family console and pairs with the scanned QR code.",
                                style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                Button(enabled=!busy,onClick={
                                    pendingReplaceQr=null
                                    val session=pref.getLong("start",0)
                                    task {
                                        synchronized(transportLock){
                                            check(active() && pref.getLong("start",0)==session)
                                            if(pref.getBoolean("managedKiosk",false)) runCatching { KioskSupervisor(this@Main).configure(false) }
                                            check(pref.edit().remove("hosts").remove("id").remove("proof").remove("policy").remove("studio").remove("boundary").commit())
                                            sync(qr)
                                        }
                                    }
                                }){Text("Replace pairing")}
                                OutlinedButton(onClick={pendingReplaceQr=null}){Text("Cancel")}
                            }
                        }
                    }
                    if(!paired && !changing){
                        val stepIndex=when {
                            setup -> 1
                            !parent -> 2
                            !connected -> 3
                            else -> 4
                        }
                        val step=when(stepIndex) {
                            1 -> "Step 1 of 4 · Set parent access"
                            2 -> "Step 2 of 4 · Unlock to pair"
                            3 -> "Step 3 of 4 · Scan pairing QR"
                            else -> "Step 4 of 4 · Confirm this phone"
                        }
                        AgentCard(accent=true){
                            StepProgressBar(stepIndex)
                            Text(step,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                            Text(when(stepIndex) {
                                1 -> "Save a private PIN or password. You will enter it once more to unlock the QR scanner."
                                2 -> "Enter your recovery $kind and tap Unlock offline to continue pairing."
                                3 -> "In your family console, open Your family, choose a child, and tap Pair test phone."
                                else -> if(code!=null)"Enter this code in your family console and select Confirm phone."
                                    else "If you already confirmed, keep this screen open. If you need a new code, tap Get replacement code."
                            },style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.5f))
                            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                ChecklistRow("Parent PIN or password saved", done=stepIndex>1, active=stepIndex==1)
                                ChecklistRow("Parent mode unlocked", done=stepIndex>2, active=stepIndex==2)
                                ChecklistRow("Scan pairing QR", done=stepIndex>3, active=stepIndex==3)
                                ChecklistRow("Confirm code in family console", done=false, active=stepIndex==4)
                            }
                        }
                    }
                    if(code!=null){
                        AgentCard(accent=true){
                            Text("Pairing code",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                            Text(code.chunked(4).joinToString(" "),
                                style=MaterialTheme.typography.displaySmall,
                                fontFamily=FontFamily.Monospace,fontWeight=FontWeight.Bold)
                            Text("Waiting for confirmation… Keep this screen open; setup finishes automatically.",
                                style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            var details by remember(code){mutableStateOf(false)}
                            TextButton(onClick={details=!details}){Text("Phone details")}
                            if(details)Text("Phone ID ending in "+pref.getString("id","")!!.takeLast(8),
                                style=MaterialTheme.typography.bodySmall,fontFamily=FontFamily.Monospace)
                        }
                    } else if(!status.startsWith("Confirm ") || confirmationVisible()) {
                        if(status.isNotEmpty() && status!="Test devices only") NoticeBanner(status)
                    }
                    KioskSupervisor(this@Main).warning()?.let { NoticeBanner(it,warning=true) }
                    if(!parent && kioskActive && !phoneStateAccess())
                        NoticeBanner("Incoming calls may be hidden. Have a parent restore Phone access for the Agent.",warning=true)
                    if(owner() && parent && paired){
                        AgentCard(accent=true){
                            val needsCore=!kioskActive || !permsReady || !dnsReady
                            val needsSmsRole=!needsCore && smsSupported && !smsReady
                            val heading=when {
                                needsCore -> "Set up phone protection"
                                needsSmsRole -> "One step left: Set default SMS app"
                                else -> "Phone protection ready"
                            }
                            Text(heading,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                            if(needsCore){
                                Text("One tap turns on permissions, network filtering, and the locked Kids Phone home screen.",
                                    style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            } else if(needsSmsRole){
                                Text("Android requires your confirmation to switch text messaging to Kids Phone so unapproved texts are filtered.",
                                    style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Column(verticalArrangement=Arrangement.spacedBy(7.dp)) {
                                ChecklistRow(
                                    if(smsSupported) "Call, Contact, Calendar & SMS permissions" else "Call, Contact & Calendar permissions",
                                    done=permsReady, active=!permsReady
                                )
                                ChecklistRow("Network filtering (Private DNS)", done=dnsReady, active=!dnsReady)
                                ChecklistRow("Locked Kids Phone home screen", done=kioskActive, active=!kioskActive)
                                if(smsSupported) ChecklistRow("Default SMS app for text filtering", done=smsReady, active=!smsReady)
                            }
                            when {
                                needsCore -> {
                                    Button(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth().height(48.dp),onClick={
                                        if(busy)return@Button
                                        invalidatePin()
                                        busy=true
                                        val epoch=visibilityEpoch
                                        val sStart=prefs().getLong("start",0)
                                        if(status.startsWith("Confirm "))status="Checking…"
                                        io.execute {
                                            val result=runCatching { enableFullProtection() }.getOrDefault("Check setup or input and retry")
                                            val supported=runCatching { launcherSupportsSms() }.getOrDefault(false)
                                            val holds=if(supported) runCatching { launcherHoldsSmsRole() }.getOrDefault(false) else true
                                            val perms=runCatching { requiredPermissionsReady() }.getOrDefault(false)
                                            val dns=runCatching {
                                                policy().optString("dns").isEmpty() ||
                                                    (pref.contains("networkChange") && NetworkPolicy(this@Main).setupIntact())
                                            }.getOrDefault(false)
                                            runOnUiThread {
                                                confirmationStart=sStart
                                                status=if(result.startsWith("Confirm ") && (epoch!=visibilityEpoch || !confirmationVisible()))
                                                    "Previous code hidden." else result
                                                smsSupported=supported
                                                smsReady=holds
                                                permsReady=perms
                                                dnsReady=dns
                                                busy=false
                                                version++
                                                if(supported && !holds && active()){
                                                    runCatching {
                                                        smsRoleLauncher.launch(
                                                            Intent().setComponent(ComponentName("org.kidsphone.launcher","org.kidsphone.launcher.SmsRolePrompt"))
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }){Text("Enable full phone protection",fontWeight=FontWeight.SemiBold)}
                                }
                                needsSmsRole -> {
                                    Button(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth().height(48.dp),onClick={
                                        if(busy)return@Button
                                        busy=true
                                        io.execute {
                                            runCatching { grantLauncherSmsPermissions() }
                                            runOnUiThread {
                                                busy=false
                                                version++
                                                if(active()){
                                                    runCatching {
                                                        smsRoleLauncher.launch(
                                                            Intent().setComponent(ComponentName("org.kidsphone.launcher","org.kidsphone.launcher.SmsRolePrompt"))
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }){Text("Set Kids Phone as default SMS app",fontWeight=FontWeight.SemiBold)}
                                }
                                else -> {
                                    NoticeBanner("All protections are active and synced. Tap Return to kids mode below to lock the phone for your child.")
                                }
                            }
                        }
                    }
                    if(!active()){
                        AgentCard{
                        val retry=pinRetrySeconds()
                        val ready=!busy && retry==0L
                        if(retry>0 && !busy)Text("Try again in $retry seconds",color=MaterialTheme.colorScheme.error)
                        val currentPassword=if(setup)usePassword else savedPassword
                        if(changing)Text("Change recovery access",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                        else if(!setup)Text("Parent unlock",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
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
                                else "Use 4–16 digits. A longer PIN is harder to guess. Avoid birthdays.",
                                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            RecoveryField(if(setup)"Set recovery $label" else "New $label",
                                if(setup)pin else replacement,usePassword,ready){if(setup)pin=it else replacement=it}
                            RecoveryField("Confirm $label",confirm,usePassword,ready){confirm=it}
                            val chosen=if(setup)pin else replacement
                            if(confirm.isNotEmpty() && chosen!=confirm)Text("The entries must match.",color=MaterialTheme.colorScheme.error)
                        }
                        val valid=validRecovery(pin,currentPassword) && when{
                            changing -> validRecovery(replacement,usePassword) && replacement==confirm
                            setup -> confirm==pin
                            else -> true
                        }
                        Button(enabled=ready && valid,modifier=Modifier.fillMaxWidth(),onClick={submitPin()}){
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
                        }
                    } else {
                        AgentCard{
                            if(!setup && !connected){
                                Button(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth().height(48.dp),onClick={
                                    pairingSession=pref.getLong("start",0)
                                    scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false))
                                }){Text("Scan pairing QR",fontWeight=FontWeight.SemiBold)}
                            }
                            if(paired){
                                Text("Lock phone for child",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                                Text("Ends Parent Mode, opens the locked Kids Phone home screen, and updates your web console.",
                                    style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                Button(shape=ActionShape,modifier=Modifier.fillMaxWidth().height(48.dp),onClick={
                                    session(0)
                                    version++
                                    status="Locked in kids mode"
                                    KioskSupervisor(this@Main).reconcile()
                                    if(pref.getBoolean("managedKiosk",false)){
                                        packageManager.getLaunchIntentForPackage("org.kidsphone.launcher")
                                            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            ?.let { runCatching { startActivity(it) } }
                                    }
                                    io.execute {
                                        SystemClock.sleep(800)
                                        runCatching { sync() }
                                    }
                                }) { Text("Return to kids mode",fontWeight=FontWeight.SemiBold) }
                            } else {
                                Button(shape=ActionShape,modifier=Modifier.fillMaxWidth().height(46.dp),onClick={ session(0);version++;status="Session ended" }) { Text("Return to kids mode",fontWeight=FontWeight.SemiBold) }
                            }
                            val lastSync=pref.getLong("lastPolicySyncAt",0)
                            if(paired && lastSync>0){
                                val date=java.text.DateFormat.getDateTimeInstance(
                                    java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
                                Text("Last policy sync · "+date.format(java.util.Date(lastSync)),
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if(pref.contains("hosts") && code==null && (paired || parent)) OutlinedButton(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth().height(42.dp),onClick={
                                task { if(paired)sync() else syncSetup(start,enrollment) }
                            }){Text("Sync now")}
                        }
                    }
                    if(pref.contains("hosts")){
                        if(active() && !pref.contains("policy")){
                            AgentCard{
                                Text("Waiting for console confirmation",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                                Text("A replacement invalidates the previous code. The original three-minute deadline and attempt limit still apply.",
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(enabled=!busy,shape=ActionShape,onClick={task{renewConfirmation()}}){Text("Get replacement code")}
                                    OutlinedButton(enabled=!busy,shape=ActionShape,onClick={task{restartPairing()}}){Text("Restart pairing")}
                                }
                            }
                        }
                        if(!active() && pref.contains("policy")){
                            AgentCard{
                            Text("Requests & help",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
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
                                    Button(enabled=!busy,shape=ActionShape,onClick={task{askForContact(state.number)}}) {
                                        Text("Check contact request")
                                    }
                                } else {
                                    Text("Ask a parent to text a number for up to "+rule.optInt("minutes")+" minutes today.")
                                    val country=pref.getString("contactCountry",null)
                                    val normalized=ContactNumberField(number,country) { number=it }
                                    Button(enabled=!busy && normalized!=null,shape=ActionShape,onClick={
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
                                    Button(enabled=!busy,shape=ActionShape,onClick={task{askForSchedule()}}) {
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
                            HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.5f))
                            Text("For parents",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.secondary)
                            val accessRequest=pendingRequest()
                            if(accessRequest==null) {
                                OutlinedButton(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth(),onClick={
                                    task{sync(request=beginRequest())}
                                }){Text("Request parent access")}
                            } else {
                                val suffix=pref.getString("id","").orEmpty().takeLast(6)
                                val left=pref.getLong("requestStart",0)+120000L-SystemClock.elapsedRealtime()
                                Text("Phone ending in $suffix · ${(left.coerceAtLeast(0)+999)/1000} seconds left")
                                Text("Have a parent hold this phone, approve the request in your family console, then tap Check approval here.")
                                Button(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth(),onClick={checkParentAccess(accessRequest)}){Text("Check approval")}
                            }
                            val lastSync=pref.getLong("lastPolicySyncAt",0)
                            if(lastSync>0){
                                val date=java.text.DateFormat.getDateTimeInstance(
                                    java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
                                Text("Last policy sync · "+date.format(java.util.Date(lastSync)),
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if(code==null) OutlinedButton(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth(),onClick={
                                task { sync() }
                            }){Text("Sync now")}
                            }
                        }
                    }
                    if(active() && pref.contains("policy")) {
                        var advancedExpanded by rememberSaveable { mutableStateOf(false) }
                        AgentCard{
                            OutlinedButton(
                                shape=ActionShape,
                                modifier=Modifier.fillMaxWidth().height(44.dp),
                                onClick={ advancedExpanded=!advancedExpanded }
                            ){ Text("Advanced parent tools") }
                            Text(
                                "Preview launcher, workspace apps, accounts, diagnostics, and household repair",
                                style=MaterialTheme.typography.bodySmall,
                                color=MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if(advancedExpanded){
                                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.6f))
                                Text("Preview home screen unlocked",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                                Text("Open Kids Phone without locking Parent Mode",
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton(
                                    shape=ActionShape,
                                    modifier=Modifier.fillMaxWidth().height(44.dp),
                                    onClick={ packageManager.getLaunchIntentForPackage("org.kidsphone.launcher")?.let{startActivity(it)} }
                                ){ Text("Preview Kids Phone unlocked") }

                                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.5f))
                                Text("Preinstalled phone apps",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                                Text("Temporarily open Contacts, Calendar, or Mail during Parent Mode",
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                ParentWorkspace(this@Main,busy)

                                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.5f))
                                Text("Google accounts & installed apps",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                                if(pref.contains("studio")){
                                    val report=studioReport()?.optJSONObject("apps")
                                    val pendingApps=report?.keys()?.asSequence()?.filter { report.optString(it) in setOf("requested","missing") }?.toList().orEmpty()
                                    if(pendingApps.isNotEmpty()){
                                        Text("Apps awaiting installation",style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold)
                                        for(pkg in pendingApps){
                                            OutlinedButton(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth(),onClick={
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
                                }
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

                                if(owner()){
                                    HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.5f))
                                    Text("Protection & network diagnostics",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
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
                                    val usesTextZone=zones!=null && (0 until zones.length()).any { zones.getJSONObject(it).optString("zone").orEmpty().isNotEmpty() }
                                    if(usesSchool || usesTextZone) {
                                        Text("Location rules · Checks the last available location when needed. No location history is saved by Kids Phone. Missing or uncertain location uses the normal schedule.")
                                        if(usesSchool && !pref.contains("boundary"))Text("No school boundary received. Check the zone in your family console and sync.")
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

                                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.5f))
                                Text("Switch household or repair connection",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                                Text("Scan a repair QR to restore connectivity, or a new pairing QR to switch households (asks for confirmation first).",
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth(),onClick={
                                    if(active()){
                                        repairSession=pref.getLong("start",0)
                                        repairScanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false))
                                    }
                                }){Text("Scan repair or pairing QR")}
                                var showRestore by remember { mutableStateOf(false) }
                                TextButton(onClick={ showRestore=!showRestore }){ Text("Backup restore recovery") }
                                if(showRestore){
                                    Text("After restoring a backup, use this code only in the owner’s recovery panel.",
                                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    OutlinedButton(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth(),onClick={task{requestRestoreCode()}}){Text("Get restore code")}
                                }
                            }
                        }
                    }
                }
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
