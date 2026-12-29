package org.kidsphone.agent

import org.kidsphone.isUnifiedApp
import org.kidsphone.launcherPackage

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType

internal fun pairingCode(status:String):String? =
    Regex("Confirm ([0-9a-f]{8})")
        .matchEntire(status)?.groupValues?.get(1)

internal fun Context.requiredPermissionsReady(): Boolean = phoneStateAccess()

internal fun Context.bootstrapDeviceOwnerGrants(): Int {
    if (!owner()) return 0
    runCatching {
        packageManager.setComponentEnabledSetting(
            ComponentName(launcherPackage(), "org.kidsphone.launcher.Home"),
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            android.content.pm.PackageManager.DONT_KILL_APP,
        )
    }
    val dpm = getSystemService(android.app.admin.DevicePolicyManager::class.java)
    val admin = ComponentName(this, Admin::class.java)
    val perms = buildList {
        add(android.Manifest.permission.READ_PHONE_STATE)
        add(android.Manifest.permission.CAMERA)
        add(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        add(android.Manifest.permission.ACCESS_FINE_LOCATION)
        add(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        add(android.Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33) add(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    var granted = 0
    for (perm in perms) {
        val ok = runCatching {
            dpm.setPermissionGrantState(
                admin,
                packageName,
                perm,
                android.app.admin.DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
            )
        }.getOrDefault(false)
        if (ok) granted++
    }
    return granted
}

internal fun Context.ensureKioskEnabled() {
    if (!owner() || !active() || prefs().getBoolean("managedKiosk", false)) return
    bootstrapDeviceOwnerGrants()
    runCatching { KioskSupervisor(this).configure(true) }
}

internal fun Context.enableFullProtection():String = synchronized(transportLock) {
    check(owner() && active() && prefs().contains("policy"))
    bootstrapDeviceOwnerGrants()
    val p=policy()
    val dns=p.optString("dns")
    val vpn=p.optString("vpn")
    var netFailed=false
    if(dns.isNotEmpty() || prefs().contains("networkChange")){
        val net=runCatching { NetworkPolicy(this).updateOrApply(dns,vpn) }.getOrNull()
        if(dns.isNotEmpty() && (net==null || !prefs().contains("networkChange"))) netFailed=true
    }
    val kioskResult=runCatching { KioskSupervisor(this).configure(true) }.getOrDefault("Kiosk setup incomplete.")
    val synced=runCatching { sync() }.getOrDefault("")
    val kioskOk=prefs().getBoolean("managedKiosk",false)
    when {
        kioskOk && !netFailed && synced.startsWith("Received policy") -> "All phone protections are active and synced."
        kioskOk && !netFailed -> "Phone protections are active."
        netFailed -> "Check Private DNS settings and try again."
        else -> kioskResult
    }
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
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7FAF9),
    surfaceContainer = Color(0xFFF2F6F5),
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE6EEEC),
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
            color=fg,style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.SemiBold,
            maxLines=1,softWrap=false)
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
    private var status by mutableStateOf("")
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
    private var deviceControls by mutableStateOf(false)
    override fun onResume() {
        super.onResume()
        foreground=true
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
            Text("Temporary apps are paused. Ask a parent to enable Alarms & reminders for Family Phone.")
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
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deviceControls = intent.getBooleanExtra("deviceControls", false)
        version++
    }
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        deviceControls = intent.getBooleanExtra("deviceControls", false)
        val isDebuggable = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val allowDebugShots = isDebuggable && (
            intent.getBooleanExtra("allowDebugScreenshots", false) ||
                java.io.File(cacheDir, ".debug_qa_shots").exists()
            )
        if (!allowDebugShots) {
            window.protectFamilyScreen()
        }
        val pref=prefs()
        pref.registerOnSharedPreferenceChangeListener(sessionListener)
        ensurePeriodicSync()
        setContent {
            val phonePermission=rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
            ){ version++ }
            var showLocationDisclosure by rememberSaveable { mutableStateOf(false) }
            val bgLocationPermission=rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
            ){ granted ->
                version++
                val hostCtx = this@Main
                if (granted || hostCtx.hasBackgroundLocationPermission()) {
                    status = "Family Map location enabled (Allow all the time)."
                    io.execute {
                        runCatching { hostCtx.captureAndQueueLocation(forceFresh = true) }
                        if (hostCtx.prefs().contains("policy")) runCatching { hostCtx.sync() }
                    }
                } else if (hostCtx.hasForegroundLocationPermission()) {
                    status = "Select 'Allow all the time' in Android Location settings so Family Map updates in Kids Mode."
                }
            }
            val fgLocationPermission=rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
            ){ grants ->
                version++
                val hostCtx = this@Main
                val fgOk = grants[android.Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                    grants[android.Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
                    hostCtx.hasForegroundLocationPermission()
                if (fgOk && !hostCtx.hasBackgroundLocationPermission()) {
                    bgLocationPermission.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                } else if (fgOk) {
                    io.execute {
                        runCatching { hostCtx.captureAndQueueLocation(forceFresh = true) }
                        if (hostCtx.prefs().contains("policy")) runCatching { hostCtx.sync() }
                    }
                }
            }
            val continueAfterLocationDisclosure = {
                showLocationDisclosure = false
                val hostCtx = this@Main
                if (!hostCtx.hasForegroundLocationPermission()) {
                    fgLocationPermission.launch(
                        arrayOf(
                            android.Manifest.permission.ACCESS_FINE_LOCATION,
                            android.Manifest.permission.ACCESS_COARSE_LOCATION,
                        )
                    )
                } else if (!hostCtx.hasBackgroundLocationPermission()) {
                    bgLocationPermission.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                }
            }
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
                if (showLocationDisclosure) {
                    AlertDialog(
                        onDismissRequest = { showLocationDisclosure = false },
                        title = { Text(org.kidsphone.BACKGROUND_LOCATION_DISCLOSURE_TITLE, fontWeight = FontWeight.Bold) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(org.kidsphone.BACKGROUND_LOCATION_DISCLOSURE_BODY)
                                Text(
                                    org.kidsphone.BACKGROUND_LOCATION_DISCLOSURE_NOTE,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        confirmButton = {
                            Button(onClick = continueAfterLocationDisclosure) {
                                Text("Continue", maxLines = 1, softWrap = false)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showLocationDisclosure = false }) {
                                Text("Not Now", maxLines = 1, softWrap = false)
                            }
                        },
                    )
                }
                Surface(modifier=Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
                Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement=Arrangement.spacedBy(14.dp)){
                    val paired=pref.contains("policy")
                    val connected=pref.contains("hosts")
                    val parent=active()
                    val deviceControlsOnly=deviceControls
                    var launchedConsole by rememberSaveable { mutableStateOf(false) }
                    LaunchedEffect(parent,paired){
                        if(!parent) {
                            launchedConsole=false
                        } else if(isUnifiedApp() && paired && !deviceControlsOnly && !launchedConsole) {
                            launchedConsole=true
                            val allowShots = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
                                intent.getBooleanExtra("allowDebugScreenshots", false)
                            startActivity(Intent().setClassName(packageName,"app.familyphone.ParentConsoleActivity")
                                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                .putExtra("childParentMode",true)
                                .putExtra("allowDebugScreenshots",allowShots))
                            finish()
                        }
                    }
                    val savedPassword=pref.getBoolean("recoveryPassword",false)
                    val kind=if(savedPassword)"password" else "PIN"
                    val kioskActive=pref.getBoolean("managedKiosk",false)
                    var permsReady by remember { mutableStateOf(false) }
                    var dnsReady by remember { mutableStateOf(false) }
                    LaunchedEffect(version,foreground,paired,parent){
                        if(owner() && parent && paired){
                            val (pReady,dReady)=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
                                val perms=requiredPermissionsReady()
                                val dns=policy().optString("dns").isEmpty() ||
                                    (pref.contains("networkChange") && runCatching { NetworkPolicy(this@Main).setupIntact() }.getOrDefault(false))
                                perms to dns
                            }
                            permsReady=pReady
                            dnsReady=dReady
                        }
                    }
                    val isUnifiedThisPhone = isUnifiedApp() && parent && paired
                    if (isUnifiedThisPhone) {
                        val isDeviceOwner = owner()
                        val kioskReadyHeader = isDeviceOwner && kioskActive && !pref.getBoolean("lockTaskLost", false)
                        val needsCoreHeader = !isDeviceOwner || !kioskReadyHeader || !permsReady || !dnsReady
                        Box(modifier = Modifier.fillMaxWidth()) {
                            TextButton(
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                modifier = Modifier.align(Alignment.CenterStart),
                                onClick = {
                                    if (deviceControlsOnly) {
                                        finish()
                                    } else {
                                        startActivity(
                                            Intent().setClassName(packageName, "app.familyphone.ParentConsoleActivity")
                                                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                                .putExtra("childParentMode", true),
                                        )
                                    }
                                },
                            ) {
                                Text("‹ Console", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                            }
                            Text(
                                "This Phone",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.align(Alignment.Center),
                            )
                            Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                                StatusPill(
                                    text = when {
                                        !isDeviceOwner -> "Kiosk Setup"
                                        needsCoreHeader -> "Setup Needed"
                                        else -> "Protected"
                                    },
                                    positive = isDeviceOwner && !needsCoreHeader,
                                    warning = !isDeviceOwner || needsCoreHeader,
                                )
                            }
                        }
                    } else if (isUnifiedApp()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "Family Phone",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                            )
                            val lockInterrupted = pref.getBoolean("lockTaskLost", false)
                            when {
                                parent -> StatusPill("Parent Mode", positive = true)
                                owner() && paired && kioskActive && !lockInterrupted -> StatusPill("Protected", positive = true)
                                paired && lockInterrupted -> StatusPill("Review Needed", positive = false, warning = true)
                                paired -> StatusPill("Setup Needed", positive = false, warning = true)
                                else -> StatusPill("Setup", positive = false)
                            }
                        }
                    } else {
                        Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                            Text(if (isUnifiedApp()) "Family Phone" else "Family Phone Agent",
                                style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                StatusPill(if(owner())"Device Owner" else "Ordinary install",positive=owner(),warning=!owner())
                                if(paired && !changing) StatusPill(if(parent)"Parent mode" else "Kids mode",positive=kioskActive || parent,warning=!parent && !kioskActive)
                                if(owner() && paired) StatusPill(if(kioskActive)"Locked kiosk ready" else "Protection off",positive=kioskActive,warning=!kioskActive)
                            }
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
                            Text("~2 minutes to set up · " + when(stepIndex) {
                                1 -> "Save a private PIN or password to unlock Parent Mode offline."
                                2 -> "Enter your recovery $kind and tap Unlock offline to pair this phone."
                                3 -> if (isUnifiedApp()) "Tap Sign in to pair this phone below, or scan a pairing QR."
                                    else "In your family console, open Family, choose a child, and tap Pair phone."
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
                        val hostCtx = this@Main
                        if ((setup || parent) && !hostCtx.hasBackgroundLocationPermission()) {
                            val fgAlready = hostCtx.hasForegroundLocationPermission()
                            AgentCard {
                                Text(
                                    "Family Map Location",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    if (fgAlready) "Tap below to upgrade location to 'Allow all the time' so parents can see this phone's live map and route home in Kids Mode."
                                    else "Allow location on this child phone so parents can see where they are on the Family Map and retrace routes home.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    enabled = !busy,
                                    shape = ActionShape,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = { showLocationDisclosure = true },
                                ) {
                                    Text(
                                        if (fgAlready) "Allow All-Time Location" else "Turn On Family Map Location",
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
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
                        if(status.isNotEmpty()) NoticeBanner(status)
                    }
                    KioskSupervisor(this@Main).warning()?.let { NoticeBanner(it,warning=true) }
                    if(pref.getBoolean("subscriptionEnded",false))
                        NoticeBanner("Subscription ended · kiosk restrictions have been released automatically.",warning=true)
                    if (isUnifiedThisPhone) {
                        val isDeviceOwner = owner()
                        val kioskReady=isDeviceOwner && kioskActive && !pref.getBoolean("lockTaskLost",false)
                        val exactReady=isDeviceOwner && KioskSupervisor(this@Main).exactAccess()
                        val needsCore=!isDeviceOwner || !kioskReady || !permsReady || !dnsReady
                        val lastSync=pref.getLong("lastPolicySyncAt",0)
                        val syncText=if(lastSync>0){
                            "Last synced "+java.text.DateFormat.getDateTimeInstance(
                                java.text.DateFormat.SHORT,java.text.DateFormat.SHORT
                            ).format(java.util.Date(lastSync))
                        } else "Waiting for first sync"
                        val activePolicyLabel=policy().optString("activePolicyName").ifBlank { "Everyday" }
                        val pairedChildName=pref.getString("childName","").orEmpty().trim()
                        var showPinEdit by rememberSaveable { mutableStateOf(false) }
                        var showAdvancedFooter by rememberSaveable { mutableStateOf(false) }
                        var confirmClearOwner by remember { mutableStateOf(false) }
                        var accountPromptDone by remember {
                            mutableStateOf(pref.getBoolean("googleAccountPromptDone", false))
                        }

                        if (!isDeviceOwner) {
                            val defaultHomePkg=runCatching {
                                packageManager.resolveActivity(
                                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
                                )?.activityInfo?.packageName
                            }.getOrNull()
                            val isDefaultHome=defaultHomePkg==launcherPackage()
                            val devEnabled=runCatching {
                                android.provider.Settings.Global.getInt(contentResolver,android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,0)==1
                            }.getOrDefault(false)
                            val usbDebugEnabled=runCatching {
                                android.provider.Settings.Global.getInt(contentResolver,android.provider.Settings.Global.ADB_ENABLED,0)==1
                            }.getOrDefault(false)

                            AgentCard(accent=true){
                                Text("Enable Durable Kiosk Lock",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                                Text(
                                    "One-time setup keeps apps, settings, and uninstalls locked.",
                                    style=MaterialTheme.typography.bodyMedium,
                                    color=MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                ChecklistRow(
                                    label=if(usbDebugEnabled) "USB Debugging enabled" else "1. Enable USB Debugging",
                                    done=usbDebugEnabled,
                                    active=!usbDebugEnabled,
                                )
                                if(!devEnabled){
                                    Text(
                                        "Tap Software information → Build number 7 times, then come back here.",
                                        style=MaterialTheme.typography.bodySmall,
                                        color=MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    OutlinedButton(
                                        shape=ActionShape,
                                        modifier=Modifier.fillMaxWidth(),
                                        onClick={
                                            val info=Intent(android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS)
                                            val fallback=Intent(android.provider.Settings.ACTION_SETTINGS)
                                            runCatching { startActivity(info) }.onFailure { runCatching { startActivity(fallback) } }
                                        },
                                    ){ Text("Open About Phone",maxLines=1,softWrap=false) }
                                } else if(!usbDebugEnabled){
                                    Text(
                                        "Turn on USB debugging in Developer options, then come back here.",
                                        style=MaterialTheme.typography.bodySmall,
                                        color=MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    OutlinedButton(
                                        shape=ActionShape,
                                        modifier=Modifier.fillMaxWidth(),
                                        onClick={
                                            val dev=Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                                            val fallback=Intent(android.provider.Settings.ACTION_SETTINGS)
                                            runCatching { startActivity(dev) }.onFailure { runCatching { startActivity(fallback) } }
                                        },
                                    ){ Text("Open Developer Options",maxLines=1,softWrap=false) }
                                }
                                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.35f))
                                ChecklistRow(
                                    label="2. Pause Google Account (60 sec)",
                                    done=false,
                                    active=usbDebugEnabled,
                                )
                                Text(
                                    "No apps or photos are deleted. You'll sign right back in as soon as Kiosk Lock activates.",
                                    style=MaterialTheme.typography.bodySmall,
                                    color=MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    shape=ActionShape,
                                    modifier=Modifier.fillMaxWidth(),
                                    onClick={
                                        pref.edit().putBoolean("googleAccountPromptDone", false).apply()
                                        accountPromptDone = false
                                        val accounts=Intent(android.provider.Settings.ACTION_SYNC_SETTINGS)
                                        val fallback=Intent(android.provider.Settings.ACTION_SETTINGS)
                                        runCatching { startActivity(accounts) }.onFailure { runCatching { startActivity(fallback) } }
                                    },
                                ){ Text("Open Account Settings",maxLines=1,softWrap=false) }
                                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.35f))
                                ChecklistRow(
                                    label="3. Plug into computer at familyphone.app/setup",
                                    done=false,
                                    active=usbDebugEnabled,
                                )
                                TextButton(
                                    contentPadding=PaddingValues(horizontal=4.dp,vertical=2.dp),
                                    onClick={
                                        val sms=Intent(Intent.ACTION_SENDTO,android.net.Uri.parse("smsto:")).apply {
                                            putExtra("sms_body","Open in Chrome or Edge on a computer with the child's phone plugged in via USB: https://familyphone.app/setup")
                                        }
                                        runCatching { startActivity(sms) }.onFailure {
                                            status="On a computer, open https://familyphone.app/setup in Chrome or Edge."
                                        }
                                    },
                                ){ Text("Text Setup Link to Myself",maxLines=1,softWrap=false) }
                                Button(
                                    enabled=!busy,
                                    shape=ActionShape,
                                    modifier=Modifier.fillMaxWidth().height(50.dp),
                                    onClick={
                                        if(busy)return@Button
                                        if(owner()){
                                            invalidatePin()
                                            busy=true
                                            io.execute {
                                                val result=runCatching { enableFullProtection() }.getOrDefault("Durable Kiosk Lock enabled.")
                                                val perms=runCatching { requiredPermissionsReady() }.getOrDefault(false)
                                                val dns=runCatching {
                                                    policy().optString("dns").isEmpty() ||
                                                        (pref.contains("networkChange") && NetworkPolicy(this@Main).setupIntact())
                                                }.getOrDefault(false)
                                                runOnUiThread {
                                                    status=result
                                                    permsReady=perms
                                                    dnsReady=dns
                                                    busy=false
                                                    version++
                                                }
                                            }
                                        } else {
                                            val usbNow=runCatching {
                                                android.provider.Settings.Global.getInt(contentResolver,android.provider.Settings.Global.ADB_ENABLED,0)==1
                                            }.getOrDefault(false)
                                            status=if(!usbNow){
                                                "Turn on USB Debugging in Step 1 first, then plug into a computer at familyphone.app/setup."
                                            } else {
                                                "Phone is ready! Plug into a computer, open familyphone.app/setup in Chrome or Edge on that computer, click Connect child's phone, then tap Check Kiosk Status again."
                                            }
                                            version++
                                        }
                                    },
                                ){ Text("Check Kiosk Status",fontWeight=FontWeight.SemiBold,maxLines=1,softWrap=false) }
                            }

                            AgentCard{
                                Text("Quick Controls",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                                Row(
                                    modifier=Modifier.fillMaxWidth(),
                                    verticalAlignment=Alignment.CenterVertically,
                                    horizontalArrangement=Arrangement.SpaceBetween,
                                ){
                                    Column(modifier=Modifier.weight(1f)){
                                        Text("Parent Unlock ${kind.replaceFirstChar { it.uppercase() }}",style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium)
                                        Text(if(savedPassword) "Password set" else "PIN set",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    TextButton(onClick={
                                        showPinEdit=!showPinEdit
                                        if(showPinEdit){ changing=true; usePassword=savedPassword; pin=""; replacement=""; confirm="" }
                                        else { changing=false; invalidatePin() }
                                    }){ Text(if(showPinEdit) "Cancel" else "Change ›") }
                                }
                                if(showPinEdit){
                                    val ready=!busy && pinRetrySeconds()==0L
                                    val valid=validRecovery(pin,savedPassword) && validRecovery(replacement,usePassword) && replacement==confirm
                                    val saveInline={ if(ready && valid){ submitPin(); showPinEdit=false } }
                                    RecoveryField("Current $kind",pin,savedPassword,ready,imeAction=ImeAction.Next){pin=it}
                                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                        for(option in listOf(false,true)){
                                            FilterChip(selected=option==usePassword,enabled=ready,onClick={
                                                pin="";confirm="";replacement="";usePassword=option
                                            },label={Text(if(option)"Password" else "PIN")})
                                        }
                                    }
                                    val label=if(usePassword)"password" else "PIN"
                                    RecoveryField("New $label",replacement,usePassword,ready,imeAction=ImeAction.Next){replacement=it}
                                    RecoveryField("Confirm $label",confirm,usePassword,ready,imeAction=ImeAction.Done,onSubmit=saveInline){confirm=it}
                                    Button(enabled=ready && valid,modifier=Modifier.fillMaxWidth(),onClick=saveInline){ Text("Save New $label") }
                                }
                                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.4f))
                                Row(
                                    modifier=Modifier.fillMaxWidth(),
                                    verticalAlignment=Alignment.CenterVertically,
                                    horizontalArrangement=Arrangement.SpaceBetween,
                                ){
                                    Column(modifier=Modifier.weight(1f)){
                                        Text("Basic Launcher Lock",style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium)
                                        Text(if(isDefaultHome) "Use without USB kiosk" else "Set Family Phone as Default Home",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    TextButton(onClick={
                                        if(!isDefaultHome){
                                            val homeSettings=Intent(android.provider.Settings.ACTION_HOME_SETTINGS)
                                            val fallback=Intent(android.provider.Settings.ACTION_SETTINGS)
                                            runCatching { startActivity(homeSettings) }.onFailure { runCatching { startActivity(fallback) } }
                                        } else {
                                            recordAuditEvent("parent_mode_ended", "returned to basic launcher")
                                            session(0)
                                            version++
                                            startActivity(Intent().setClassName(packageName,"org.kidsphone.launcher.Home")
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                                            finish()
                                        }
                                    }){ Text(if(isDefaultHome) "Lock ›" else "Set Home ›") }
                                }
                                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.4f))
                                Row(
                                    modifier=Modifier.fillMaxWidth(),
                                    verticalAlignment=Alignment.CenterVertically,
                                    horizontalArrangement=Arrangement.SpaceBetween,
                                ){
                                    Column(modifier=Modifier.weight(1f)){
                                        Text("Sync Policy Now",style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium)
                                        Text(syncText,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    OutlinedButton(enabled=!busy,onClick={ task { sync() } }){ Text("Sync") }
                                }
                            }
                        } else {
                        AgentCard(accent=true){
                            Column(
                                modifier=Modifier.fillMaxWidth(),
                                horizontalAlignment=Alignment.CenterHorizontally,
                                verticalArrangement=Arrangement.spacedBy(8.dp),
                            ){
                                Surface(
                                    shape=RoundedCornerShape(50),
                                    color=if(needsCore) Color(0xFFFEF3C7) else Color(0xFFDCFCE7),
                                    modifier=Modifier.size(56.dp),
                                ){
                                    Box(contentAlignment=Alignment.Center){
                                        Text(
                                            if(needsCore) "!" else "✓",
                                            fontSize=24.sp,
                                            fontWeight=FontWeight.Bold,
                                            color=if(needsCore) Color(0xFF92400E) else Color(0xFF065F46),
                                        )
                                    }
                                }
                                Text(
                                    when {
                                        needsCore -> "Finish Phone Protection"
                                        pairedChildName.isNotBlank() -> "${pairedChildName}'s Phone is Protected"
                                        else -> "This Phone is Protected"
                                    },
                                    style=MaterialTheme.typography.titleLarge,
                                    fontWeight=FontWeight.Bold,
                                    textAlign=androidx.compose.ui.text.style.TextAlign.Center,
                                )
                                Text(
                                    "$syncText · $activePolicyLabel policy",
                                    style=MaterialTheme.typography.bodySmall,
                                    color=MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign=androidx.compose.ui.text.style.TextAlign.Center,
                                )
                                if(!accountPromptDone){
                                    Surface(
                                        color=Color(0xFFE0F2F0),
                                        shape=RoundedCornerShape(12.dp),
                                        modifier=Modifier.fillMaxWidth(),
                                    ){
                                        Column(
                                            modifier=Modifier.padding(12.dp),
                                            horizontalAlignment=Alignment.CenterHorizontally,
                                            verticalArrangement=Arrangement.spacedBy(8.dp),
                                        ){
                                            Text(
                                                "Google account paused during setup?",
                                                style=MaterialTheme.typography.labelLarge,
                                                fontWeight=FontWeight.SemiBold,
                                                color=Color(0xFF004541),
                                                textAlign=androidx.compose.ui.text.style.TextAlign.Center,
                                            )
                                            OutlinedButton(
                                                shape=ActionShape,
                                                modifier=Modifier.fillMaxWidth(),
                                                onClick={
                                                    pref.edit().putBoolean("googleAccountPromptDone",true).apply()
                                                    accountPromptDone=true
                                                    val addGoogle=Intent(android.provider.Settings.ACTION_ADD_ACCOUNT)
                                                        .putExtra(android.provider.Settings.EXTRA_ACCOUNT_TYPES,arrayOf("com.google"))
                                                    val addAny=Intent(android.provider.Settings.ACTION_ADD_ACCOUNT)
                                                    val syncSet=Intent(android.provider.Settings.ACTION_SYNC_SETTINGS)
                                                    runCatching { startActivity(addGoogle) }
                                                        .recoverCatching { startActivity(addAny) }
                                                        .onFailure { runCatching { startActivity(syncSet) } }
                                                },
                                            ){ Text("Sign In to Google Account",maxLines=1,softWrap=false) }
                                            TextButton(
                                                contentPadding=PaddingValues(horizontal=8.dp,vertical=2.dp),
                                                onClick={
                                                    pref.edit().putBoolean("googleAccountPromptDone",true).apply()
                                                    accountPromptDone=true
                                                },
                                            ){ Text("Already signed in · Dismiss",style=MaterialTheme.typography.labelMedium,maxLines=1,softWrap=false) }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                if(needsCore){
                                    Button(
                                        enabled=!busy,
                                        shape=ActionShape,
                                        modifier=Modifier.fillMaxWidth().height(50.dp),
                                        onClick={
                                            if(busy)return@Button
                                            invalidatePin()
                                            busy=true
                                            val epoch=visibilityEpoch
                                            val sStart=prefs().getLong("start",0)
                                            io.execute {
                                                if(owner() && active()) runCatching { KioskSupervisor(this@Main).acknowledgeInterruption() }
                                                val result=runCatching { enableFullProtection() }.getOrDefault("Check setup and retry")
                                                val perms=runCatching { requiredPermissionsReady() }.getOrDefault(false)
                                                val dns=runCatching {
                                                    policy().optString("dns").isEmpty() ||
                                                        (pref.contains("networkChange") && NetworkPolicy(this@Main).setupIntact())
                                                }.getOrDefault(false)
                                                runOnUiThread {
                                                    confirmationStart=sStart
                                                    status=if(result.startsWith("Confirm ") && (epoch!=visibilityEpoch || !confirmationVisible()))
                                                        "Previous code hidden." else result
                                                    permsReady=perms
                                                    dnsReady=dns
                                                    busy=false
                                                    version++
                                                }
                                            }
                                        },
                                    ){ Text("Enable Full Protection",fontWeight=FontWeight.SemiBold) }
                                } else {
                                    Button(
                                        shape=ActionShape,
                                        modifier=Modifier.fillMaxWidth().height(50.dp),
                                        onClick={
                                            if(owner() && active()) runCatching { KioskSupervisor(this@Main).acknowledgeInterruption() }
                                            ensureKioskEnabled()
                                            recordAuditEvent("parent_mode_ended", "returned to kids mode")
                                            session(0)
                                            version++
                                            status="Locked in kids mode"
                                            KioskSupervisor(this@Main).reconcile(forceHome=true)
                                            io.execute {
                                                SystemClock.sleep(1000)
                                                runCatching { sync() }
                                            }
                                        },
                                    ){ Text("Lock Back into Kids Mode",fontWeight=FontWeight.SemiBold) }
                                }
                            }
                        }

                        AgentCard{
                            Text("Health Checklist",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                            Row(
                                modifier=Modifier.fillMaxWidth(),
                                verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.SpaceBetween,
                            ){
                                Text("Calls & Voicemail",style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium,modifier=Modifier.weight(1f).padding(end=12.dp))
                                if(permsReady){
                                    StatusPill("✓ Ready",positive=true)
                                } else {
                                    OutlinedButton(enabled=!busy,onClick={
                                        if(active()) phonePermission.launch(android.Manifest.permission.READ_PHONE_STATE)
                                    }){ Text("Allow",maxLines=1,softWrap=false) }
                                }
                            }
                            HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.4f))
                            val hostCtxForChecklist = this@Main
                            val hostLocState = hostCtxForChecklist.childLocationGrantState()
                            Row(
                                modifier=Modifier.fillMaxWidth(),
                                verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.SpaceBetween,
                            ){
                                Text("Family Map Location",style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium,modifier=Modifier.weight(1f).padding(end=12.dp))
                                if(hostLocState == "background"){
                                    StatusPill("✓ All the Time",positive=true)
                                } else {
                                    OutlinedButton(enabled=!busy,onClick={
                                        if(active()) showLocationDisclosure = true
                                    }){ Text(if(hostLocState == "foreground") "Allow All Time" else "Turn On",maxLines=1,softWrap=false) }
                                }
                            }
                            HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.4f))
                            Row(
                                modifier=Modifier.fillMaxWidth(),
                                verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.SpaceBetween,
                            ){
                                Text("Web Safety (DNS)",style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium,modifier=Modifier.weight(1f).padding(end=12.dp))
                                if(dnsReady){
                                    StatusPill("✓ Active",positive=true)
                                } else {
                                    OutlinedButton(enabled=!busy,onClick={
                                        val dns=policy().optString("dns")
                                        val vpn=policy().optString("vpn")
                                        if(dns.isNotEmpty()) task { NetworkPolicy(this@Main).apply(dns,vpn) }
                                    }){ Text("Turn On",maxLines=1,softWrap=false) }
                                }
                            }
                            HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.4f))
                            Row(
                                modifier=Modifier.fillMaxWidth(),
                                verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.SpaceBetween,
                            ){
                                Text("Kiosk & Alarms",style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium,modifier=Modifier.weight(1f).padding(end=12.dp))
                                if(kioskReady && exactReady){
                                    StatusPill("✓ Locked",positive=true)
                                } else if(!exactReady){
                                    OutlinedButton(enabled=!busy,onClick={
                                        runCatching {
                                            val target=requireNotNull(alarmSettings())
                                            check(active())
                                            startActivity(target)
                                        }.onFailure {
                                            status="Open Android Settings → Special app access → Alarms & reminders → Family Phone."
                                        }
                                    }){ Text("Allow Alarms",maxLines=1,softWrap=false) }
                                } else {
                                    OutlinedButton(enabled=!busy,onClick={
                                        if(owner() && active()) runCatching { KioskSupervisor(this@Main).acknowledgeInterruption() }
                                        ensureKioskEnabled()
                                        version++
                                    }){ Text("Lock",maxLines=1,softWrap=false) }
                                }
                            }
                        }

                        AgentCard{
                            Text("Controls",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                            Row(
                                modifier=Modifier.fillMaxWidth(),
                                verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.SpaceBetween,
                            ){
                                Column(modifier=Modifier.weight(1f).padding(end=8.dp)){
                                    Text("Parent Unlock ${kind.replaceFirstChar { it.uppercase() }}",style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium)
                                    Text(if(savedPassword) "Password set" else "PIN set",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick={
                                    showPinEdit=!showPinEdit
                                    if(showPinEdit){ changing=true; usePassword=savedPassword; pin=""; replacement=""; confirm="" }
                                    else { changing=false; invalidatePin() }
                                }){ Text(if(showPinEdit) "Cancel" else "Change ›",maxLines=1,softWrap=false) }
                            }
                            if(showPinEdit){
                                val ready=!busy && pinRetrySeconds()==0L
                                val valid=validRecovery(pin,savedPassword) && validRecovery(replacement,usePassword) && replacement==confirm
                                val saveInline={ if(ready && valid){ submitPin(); showPinEdit=false } }
                                RecoveryField("Current $kind",pin,savedPassword,ready,imeAction=ImeAction.Next){pin=it}
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    for(option in listOf(false,true)){
                                        FilterChip(selected=option==usePassword,enabled=ready,onClick={
                                            pin="";confirm="";replacement="";usePassword=option
                                        },label={Text(if(option)"Password" else "PIN",maxLines=1,softWrap=false)})
                                    }
                                }
                                val label=if(usePassword)"password" else "PIN"
                                RecoveryField("New $label",replacement,usePassword,ready,imeAction=ImeAction.Next){replacement=it}
                                RecoveryField("Confirm $label",confirm,usePassword,ready,imeAction=ImeAction.Done,onSubmit=saveInline){confirm=it}
                                Button(enabled=ready && valid,modifier=Modifier.fillMaxWidth(),onClick=saveInline){ Text("Save New $label",maxLines=1,softWrap=false) }
                            }
                            HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.4f))
                            Row(
                                modifier=Modifier.fillMaxWidth(),
                                verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.SpaceBetween,
                            ){
                                Column(modifier=Modifier.weight(1f).padding(end=8.dp)){
                                    Text("Sync Policy Now",style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium)
                                    Text(syncText,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                OutlinedButton(enabled=!busy,onClick={ task { sync() } }){ Text("Sync",maxLines=1,softWrap=false) }
                            }
                            HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.4f))
                            Row(
                                modifier=Modifier.fillMaxWidth(),
                                verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.SpaceBetween,
                            ){
                                Column(modifier=Modifier.weight(1f).padding(end=8.dp)){
                                    Text("Google & Device Accounts",style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium)
                                    Text("Add or manage signed-in accounts",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick={
                                    val addGoogle=Intent(android.provider.Settings.ACTION_ADD_ACCOUNT)
                                        .putExtra(android.provider.Settings.EXTRA_ACCOUNT_TYPES,arrayOf("com.google"))
                                    val syncSet=Intent(android.provider.Settings.ACTION_SYNC_SETTINGS)
                                    runCatching { startActivity(syncSet) }.onFailure { runCatching { startActivity(addGoogle) } }
                                }){ Text("Manage ›",maxLines=1,softWrap=false) }
                            }
                        }

                        Column(
                            modifier=Modifier.fillMaxWidth(),
                            horizontalAlignment=Alignment.CenterHorizontally,
                            verticalArrangement=Arrangement.spacedBy(2.dp),
                        ){
                            TextButton(onClick={ showAdvancedFooter=!showAdvancedFooter }){
                                Text(
                                    if(showAdvancedFooter) "Advanced & Unpair ⌃" else "Advanced & Unpair ⌄",
                                    color=MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines=1,
                                    softWrap=false,
                                )
                            }
                            Text(
                                "Repair connection, preview launcher, or remove protection",
                                style=MaterialTheme.typography.bodySmall,
                                color=MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign=androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                        if(showAdvancedFooter){
                            AgentCard{
                                OutlinedButton(
                                    shape=ActionShape,
                                    modifier=Modifier.fillMaxWidth(),
                                    onClick={
                                        startActivity(Intent().setClassName(packageName,"org.kidsphone.launcher.Home"))
                                    },
                                ){ Text("Preview Kids Home Unlocked") }
                                OutlinedButton(
                                    enabled=!busy,
                                    shape=ActionShape,
                                    modifier=Modifier.fillMaxWidth(),
                                    onClick={
                                        if(active()){
                                            repairSession=pref.getLong("start",0)
                                            repairScanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false))
                                        }
                                    },
                                ){ Text("Scan Repair or Switch Household QR") }
                                OutlinedButton(
                                    enabled=!busy,
                                    shape=ActionShape,
                                    modifier=Modifier.fillMaxWidth(),
                                    onClick={
                                        status=runCatching { KioskSupervisor(this@Main).configure(false) }.getOrDefault("Check kiosk configuration")
                                    },
                                ){ Text("Temporarily Release Kiosk") }
                                if(pref.contains("networkChange")){
                                    OutlinedButton(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth(),onClick={
                                        task { NetworkPolicy(this@Main).release() }
                                    }){ Text("Restore Original DNS / Network") }
                                }
                                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.4f))
                                if(!confirmClearOwner){
                                    TextButton(
                                        modifier=Modifier.fillMaxWidth(),
                                        onClick={ if(active() && owner()) confirmClearOwner=true },
                                    ){ Text("Remove Family Phone (Uninstall)",color=MaterialTheme.colorScheme.error) }
                                } else {
                                    Text(
                                        "This removes all kiosk and network restrictions so you can uninstall Family Phone.",
                                        style=MaterialTheme.typography.bodySmall,
                                        color=MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Button(
                                        enabled=!busy,
                                        modifier=Modifier.fillMaxWidth(),
                                        onClick={
                                            if(!active() || !owner()) return@Button
                                            confirmClearOwner=false
                                            recordAuditEvent("device_owner_removed", "manual parent removal", captureLocation = true)
                                            runCatching { NetworkPolicy(this@Main).release() }
                                            runCatching { KioskSupervisor(this@Main).configure(false) }
                                            runCatching {
                                                @Suppress("DEPRECATION")
                                                getSystemService(android.app.admin.DevicePolicyManager::class.java).clearDeviceOwnerApp(packageName)
                                            }.onSuccess {
                                                status="Protection removed. You can now uninstall Family Phone."
                                            }.onFailure {
                                                status="Could not remove protection automatically."
                                            }
                                            version++
                                        },
                                    ){ Text("Confirm Remove Protection") }
                                    TextButton(modifier=Modifier.fillMaxWidth(),onClick={ confirmClearOwner=false }){ Text("Cancel") }
                                }
                            }
                        }
                        }
                    } else {
                    if(isUnifiedApp() && parent && paired){
                        Button(
                            shape=ActionShape,
                            modifier=Modifier.fillMaxWidth().height(48.dp),
                            onClick={
                                if(deviceControlsOnly){
                                    finish()
                                }else{
                                    startActivity(Intent().setClassName(packageName,"app.familyphone.ParentConsoleActivity")
                                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                        .putExtra("childParentMode",true))
                                }
                            }
                        ){
                            Text(if(deviceControlsOnly) "← Back to Parent Console" else "Open Parent Console",fontWeight=FontWeight.SemiBold)
                        }
                    }
                    if(!parent && kioskActive && !phoneStateAccess())
                        NoticeBanner("Incoming calls may be hidden. Have a parent restore Phone access for Family Phone.",warning=true)
                    if(owner() && parent && paired){
                        AgentCard(accent=true){
                            val kioskReady=kioskActive && !pref.getBoolean("lockTaskLost",false)
                            val needsCore=!kioskReady || !permsReady || !dnsReady
                            val heading=if(needsCore) "Set up phone protection" else "Phone protection ready"
                            Text(heading,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                            if(needsCore){
                                Text("One tap turns on permissions, network filtering, and the locked Family Phone home screen.",
                                    style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Column(verticalArrangement=Arrangement.spacedBy(7.dp)) {
                                ChecklistRow("Incoming call protection (Phone permission)", done=permsReady, active=!permsReady)
                                ChecklistRow("Network filtering (Private DNS)", done=dnsReady, active=!dnsReady)
                                ChecklistRow("Locked Family Phone home screen", done=kioskReady, active=!kioskReady)
                            }
                            if(needsCore) {
                                Button(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth().height(48.dp),onClick={
                                    if(busy)return@Button
                                    invalidatePin()
                                    busy=true
                                    val epoch=visibilityEpoch
                                    val sStart=prefs().getLong("start",0)
                                    if(status.startsWith("Confirm "))status="Checking…"
                                    io.execute {
                                        val result=runCatching { enableFullProtection() }.getOrDefault("Check setup or input and retry")
                                        val perms=runCatching { requiredPermissionsReady() }.getOrDefault(false)
                                        val dns=runCatching {
                                            policy().optString("dns").isEmpty() ||
                                                (pref.contains("networkChange") && NetworkPolicy(this@Main).setupIntact())
                                        }.getOrDefault(false)
                                        runOnUiThread {
                                            confirmationStart=sStart
                                            status=if(result.startsWith("Confirm ") && (epoch!=visibilityEpoch || !confirmationVisible()))
                                                "Previous code hidden." else result
                                            permsReady=perms
                                            dnsReady=dns
                                            busy=false
                                            version++
                                        }
                                    }
                                }){Text("Enable full phone protection",fontWeight=FontWeight.SemiBold)}
                            } else {
                                NoticeBanner("All protections are active and synced. Tap Return to kids mode below to lock the phone for your child.")
                            }
                        }
                    }
                    if(!owner() && parent && paired){
                        val defaultHomePkg=runCatching {
                            packageManager.resolveActivity(
                                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
                            )?.activityInfo?.packageName
                        }.getOrNull()
                        val isDefaultHome=defaultHomePkg==launcherPackage()
                        val phonePermReady=phoneStateAccess()
                        val devEnabled=runCatching {
                            android.provider.Settings.Global.getInt(contentResolver,android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,0)==1
                        }.getOrDefault(false)
                        val usbDebugEnabled=runCatching {
                            android.provider.Settings.Global.getInt(contentResolver,android.provider.Settings.Global.ADB_ENABLED,0)==1
                        }.getOrDefault(false)
                        AgentCard(accent=true){
                            Text("Set up phone protection & kiosk mode",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                            Text("This phone is an ordinary install (not Device Owner), so Android prevents automatic kiosk lockdown and kids can still exit the launcher unless Device Owner is enabled.",
                                style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Column(verticalArrangement=Arrangement.spacedBy(7.dp)) {
                                ChecklistRow("Default Home app set to Family Phone", done=isDefaultHome, active=!isDefaultHome)
                                ChecklistRow("Incoming call protection (Phone permission)", done=phonePermReady, active=!phonePermReady)
                                ChecklistRow("USB debugging ready for 1-click setup", done=usbDebugEnabled, active=!usbDebugEnabled)
                                ChecklistRow("Durable Kiosk Lock (Device Owner)", done=false, active=usbDebugEnabled)
                            }
                            if(!isDefaultHome){
                                Button(shape=ActionShape,modifier=Modifier.fillMaxWidth().height(48.dp),onClick={
                                    val homeSettings=Intent(android.provider.Settings.ACTION_HOME_SETTINGS)
                                    val fallback=Intent(android.provider.Settings.ACTION_SETTINGS)
                                    runCatching { startActivity(homeSettings) }.onFailure { runCatching { startActivity(fallback) } }
                                }){Text("Set Family Phone as Default Home",fontWeight=FontWeight.SemiBold)}
                            }
                            if(!phonePermReady){
                                OutlinedButton(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth().height(44.dp),onClick={
                                    if(active())phonePermission.launch(android.Manifest.permission.READ_PHONE_STATE)
                                }){Text("Allow Phone access")}
                            }
                            val hostCtxForOrdinary = this@Main
                            val ordinaryLocOk = hostCtxForOrdinary.hasBackgroundLocationPermission()
                            if(!ordinaryLocOk){
                                OutlinedButton(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth().height(44.dp),onClick={
                                    if(active())showLocationDisclosure=true
                                }){Text("Turn On Family Map Location")}
                            }
                            HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.5f))
                            Text("How to enable Durable Kiosk Lock (Device Owner)",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                            if(!devEnabled){
                                Text("Step 1: Open About Phone, tap Software information if shown, then tap Build number 7 times and come back here.",
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton(shape=ActionShape,modifier=Modifier.fillMaxWidth().height(44.dp),onClick={
                                    val info=Intent(android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS)
                                    val fallback=Intent(android.provider.Settings.ACTION_SETTINGS)
                                    runCatching { startActivity(info) }.onFailure { runCatching { startActivity(fallback) } }
                                }){Text("Open About Phone (tap Build number 7×)")}
                            }else if(!usbDebugEnabled){
                                Text("Step 2: Developer Options is on! Open it below, toggle USB debugging ON, and come back here.",
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton(shape=ActionShape,modifier=Modifier.fillMaxWidth().height(44.dp),onClick={
                                    val dev=Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                                    val fallback=Intent(android.provider.Settings.ACTION_SETTINGS)
                                    runCatching { startActivity(dev) }.onFailure { runCatching { startActivity(fallback) } }
                                }){Text("Open Developer Options (enable USB debugging)")}
                            }else{
                                Text("✓ USB debugging is on! Plug into Chrome or Edge and open familyphone.app/setup to finish in 1 click (no factory reset, no commands). Family Phone automatically locks USB debugging back off in Kids Mode.",
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)
                            }
                            Text("• Freshly reset phone (no computer): Tap the Android Welcome screen 6 times and follow the Durable Kiosk QR guide at familyphone.app/setup.",
                                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(shape=ActionShape,modifier=Modifier.fillMaxWidth().height(44.dp),onClick={
                                val guide=Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://familyphone.app/setup"))
                                runCatching { startActivity(guide) }
                            }){Text("Open familyphone.app/setup")}
                            OutlinedButton(shape=ActionShape,modifier=Modifier.fillMaxWidth().height(44.dp),onClick={
                                val accounts=Intent(android.provider.Settings.ACTION_SYNC_SETTINGS)
                                val fallback=Intent(android.provider.Settings.ACTION_SETTINGS)
                                runCatching { startActivity(accounts) }.onFailure { runCatching { startActivity(fallback) } }
                            }){Text("Open Accounts settings")}
                        }
                    }
                    if(!active()){
                        AgentCard{
                        val retry=pinRetrySeconds()
                        val ready=!busy && retry==0L
                        if(retry>0 && !busy)Text("Try again in $retry seconds",color=MaterialTheme.colorScheme.error)
                        val currentPassword=if(setup)usePassword else savedPassword
                        val valid=validRecovery(pin,currentPassword) && when{
                            changing -> validRecovery(replacement,usePassword) && replacement==confirm
                            setup -> confirm==pin
                            else -> true
                        }
                        val submitAction={ if(ready && valid) submitPin() }
                        if(changing)Text("Change recovery access",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                        else if(!setup)Text("Parent unlock",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                        if(!setup) RecoveryField(
                            if(changing)"Current $kind" else "Recovery $kind",
                            pin,
                            savedPassword,
                            ready,
                            imeAction=if(changing) ImeAction.Next else ImeAction.Done,
                            onSubmit=if(changing) null else submitAction,
                        ){pin=it}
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
                                if(setup)pin else replacement,usePassword,ready,imeAction=ImeAction.Next){if(setup)pin=it else replacement=it}
                            RecoveryField("Confirm $label",confirm,usePassword,ready,imeAction=ImeAction.Done,onSubmit=submitAction){confirm=it}
                            val chosen=if(setup)pin else replacement
                            if(confirm.isNotEmpty() && chosen!=confirm)Text("The entries must match.",color=MaterialTheme.colorScheme.error)
                        }
                        Button(enabled=ready && valid,modifier=Modifier.fillMaxWidth(),onClick=submitAction){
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
                                if(isUnifiedApp()){
                                    Button(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth().height(48.dp),onClick={
                                        startActivity(Intent().setClassName(packageName,"app.familyphone.ParentConsoleActivity")
                                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                            .putExtra("childParentMode",true)
                                            .putExtra("open_tab",0))
                                    }){Text("Sign in to pair this phone (no QR needed)",fontWeight=FontWeight.SemiBold)}
                                }
                                OutlinedButton(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth().height(48.dp),onClick={
                                    pairingSession=pref.getLong("start",0)
                                    scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false))
                                }){Text("Scan pairing QR",fontWeight=FontWeight.SemiBold)}
                            }
                            if(owner() && !KioskSupervisor(this@Main).exactAccess()){
                                Surface(color=Color(0xFFFEF3C7),shape=RoundedCornerShape(10.dp),modifier=Modifier.fillMaxWidth()){
                                    Column(modifier=Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                        Text("Allow Alarms & reminders",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold,color=Color(0xFF78350F))
                                        Text("Keeps bedtime locks, schedule exceptions, and automatic return to Kids Mode right on time.",
                                            style=MaterialTheme.typography.bodySmall,color=Color(0xFF78350F))
                                        OutlinedButton(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth(),onClick={
                                            runCatching {
                                                val target=requireNotNull(alarmSettings())
                                                check(active())
                                                startActivity(target)
                                            }.onFailure {
                                                status="In Android Settings, open Special app access → Alarms & reminders and enable Family Phone."
                                            }
                                        }){Text("Enable Alarms & reminders")}
                                    }
                                }
                            }
                            if(paired){
                                Text("Lock phone for child",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                                Text("Ends Parent Mode, returns to the Family Phone home screen, and syncs status.",
                                    style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                Button(shape=ActionShape,modifier=Modifier.fillMaxWidth().height(48.dp),onClick={
                                    if(owner() && active()) runCatching { KioskSupervisor(this@Main).acknowledgeInterruption() }
                                    ensureKioskEnabled()
                                    recordAuditEvent("parent_mode_ended", "returned to kids mode")
                                    session(0)
                                    version++
                                    status="Locked in kids mode"
                                    KioskSupervisor(this@Main).reconcile(forceHome=true)
                                    io.execute {
                                        SystemClock.sleep(1000)
                                        runCatching { sync() }
                                    }
                                }) { Text("Return to kids mode",fontWeight=FontWeight.SemiBold) }
                            } else {
                                Button(shape=ActionShape,modifier=Modifier.fillMaxWidth().height(46.dp),onClick={
                                    ensureKioskEnabled()
                                    session(0);version++;status="Session ended"
                                }) { Text("Return to kids mode",fontWeight=FontWeight.SemiBold) }
                            }
                            val lastSync=pref.getLong("lastPolicySyncAt",0)
                            if(paired && lastSync>0){
                                val date=java.text.DateFormat.getDateTimeInstance(
                                    java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
                                Text("Last policy sync · "+date.format(java.util.Date(lastSync)),
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            val pairedPlanKind=pref.getString("planKind","").orEmpty()
                            val pairedPlanOwner=pref.getString("planOwner","").orEmpty()
                            if(paired && pairedPlanOwner.isNotBlank()){
                                Text(
                                    if(pairedPlanKind=="purchase") "Licensed plan · Subscription & billing managed by $pairedPlanOwner"
                                    else "Family trial · Managed by $pairedPlanOwner",
                                    style=MaterialTheme.typography.bodySmall,
                                    color=MaterialTheme.colorScheme.primary,
                                    fontWeight=FontWeight.Medium,
                                )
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
                            scheduleTarget()?.let { pause ->
                                val state=scheduleState()
                                if(!canTimeGrants()) {
                                    Text("Schedule exceptions are paused. Ask a parent to enable Alarms & reminders for Family Phone.")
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
                                val childLabel=pref.getString("childName","").orEmpty().trim()
                                val left=((pref.getLong("requestStart",0)+120000L-SystemClock.elapsedRealtime()).coerceAtLeast(0)+999)/1000
                                val targetLabel=if(childLabel.isNotBlank()) "${childLabel}’s phone" else "this phone"
                                Text("Approval requested for $targetLabel · ${left}s remaining",fontWeight=FontWeight.Medium)
                                Text("Have a parent hold this phone, approve the request in your family console, then tap Check approval here.")
                                Button(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth(),onClick={checkParentAccess(accessRequest)}){Text("Check approval",maxLines=1,softWrap=false)}
                            }
                            val lastSync=pref.getLong("lastPolicySyncAt",0)
                            if(lastSync>0){
                                val date=java.text.DateFormat.getDateTimeInstance(
                                    java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
                                Text("Last policy sync · "+date.format(java.util.Date(lastSync)),
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            val lockedPlanKind=pref.getString("planKind","").orEmpty()
                            val lockedPlanOwner=pref.getString("planOwner","").orEmpty()
                            if(lockedPlanOwner.isNotBlank()){
                                Text(
                                    if(lockedPlanKind=="purchase") "Licensed plan · Subscription & billing managed by $lockedPlanOwner"
                                    else "Family trial · Managed by $lockedPlanOwner",
                                    style=MaterialTheme.typography.bodySmall,
                                    color=MaterialTheme.colorScheme.primary,
                                    fontWeight=FontWeight.Medium,
                                )
                            }
                            if(code==null) OutlinedButton(enabled=!busy,shape=ActionShape,modifier=Modifier.fillMaxWidth(),onClick={
                                task { sync() }
                            }){Text("Sync now")}
                            }
                        }
                    }
                    if(active() && pref.contains("policy")) {
                        AgentCard{
                            InstalledAppsApprovalCard(this@Main, busy, version) { pkg, allow ->
                                task { sync(parentAppRule = pkg to if(allow) "allow" else "remove") }
                            }
                        }
                        var advancedExpanded by rememberSaveable { mutableStateOf(false) }
                        AgentCard{
                            OutlinedButton(
                                shape=ActionShape,
                                modifier=Modifier.fillMaxWidth().height(44.dp),
                                onClick={ advancedExpanded=!advancedExpanded }
                            ){ Text("Advanced parent tools") }
                            Text(
                                "Preview launcher, accounts, diagnostics, and household repair",
                                style=MaterialTheme.typography.bodySmall,
                                color=MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if(advancedExpanded){
                                HorizontalDivider(color=MaterialTheme.colorScheme.outline.copy(alpha=0.6f))
                                Text("Preview home screen unlocked",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                                Text("Open Family Phone without locking Parent Mode",
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton(
                                    shape=ActionShape,
                                    modifier=Modifier.fillMaxWidth().height(44.dp),
                                    onClick={
                                        val target=if(isUnifiedApp()) Intent().setClassName(packageName,"org.kidsphone.launcher.Home")
                                        else packageManager.getLaunchIntentForPackage(launcherPackage())
                                        target?.let{startActivity(it)}
                                    }
                                ){ Text("Preview Family Phone unlocked") }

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
                                    val appTitle=if(isUnifiedApp()) "Family Phone" else "Family Phone Agent"
                                    val exact=KioskSupervisor(this@Main).exactAccess()
                                    Text(if(exact) "Alarms & reminders · available" else
                                        "Android may delay automatic return if the agent stops. Allow Alarms & reminders for $appTitle before handoff.")
                                    if(!exact) OutlinedButton(enabled=!busy,onClick={
                                        runCatching {
                                            val target=requireNotNull(alarmSettings())
                                            check(active())
                                            startActivity(target)
                                        }.onFailure {
                                            status="In Android Settings, open Special app access, then Alarms & reminders and choose $appTitle."
                                        }
                                    }) { Text("Open Alarms & reminders") }
                                    val usesSchool=policy().optJSONObject("school")?.optString("zone").orEmpty().isNotEmpty()
                                    if(usesSchool) {
                                        Text("Location rules · Checks the last available location when needed. No location history is saved by Family Phone. Missing or uncertain location uses the normal schedule.")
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
                                        Button(enabled=!busy,onClick={task{NetworkPolicy(this@Main).apply(dns,vpn)}}){Text("Apply network settings")}
                                    }
                                    Text("Kids mode limits app installs, account and user changes, date and network settings, overlays and secure lock screen notifications. Verify the dialer, lock screen and recovery PIN before handoff.")
                                    val phoneAccess=phoneStateAccess()
                                    if(!phoneAccess){
                                        Text("Incoming calls can be hidden in kiosk mode. Allow Phone access so the Agent can open Android’s call screen when the phone rings. The Agent does not read caller numbers or answer calls.")
                                        OutlinedButton(enabled=!busy,onClick={
                                            if(active())phonePermission.launch(android.Manifest.permission.READ_PHONE_STATE)
                                        }) { Text("Allow Phone access") }
                                        Text("If no prompt appears, open Android Settings → Apps → $appTitle → Permissions → Phone.")
                                    } else Text("Phone permission granted. Test incoming calls before handoff.")
                                    Button(enabled=phoneAccess && !busy,onClick={
                                        if(!active() || !phoneStateAccess())return@Button
                                        status=runCatching { KioskSupervisor(this@Main).configure(true) }.getOrDefault("Setup incomplete. Check the dialer and launcher.")
                                    }){Text("Enable kiosk")}
                                    OutlinedButton(onClick={
                                        status=runCatching { KioskSupervisor(this@Main).configure(false) }.getOrDefault("Check kiosk configuration")
                                    }){Text("Release kiosk")}
                                    var confirmClearOwner by remember { mutableStateOf(false) }
                                    if(!confirmClearOwner){
                                        OutlinedButton(enabled=!busy,onClick={
                                            if(active() && owner()) confirmClearOwner=true
                                        }){Text("Remove device owner")}
                                    } else {
                                        Text("This releases all kiosk and network restrictions and lets this app be uninstalled.",
                                            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                        Button(enabled=!busy,onClick={
                                            if(!active() || !owner()) return@Button
                                            confirmClearOwner=false
                                            releaseAllDeviceOwnerProtections("manual parent removal")
                                            status=if(!owner()){
                                                "Device management removed. You can now uninstall this app."
                                            } else {
                                                "Could not remove device owner automatically."
                                            }
                                            version++
                                        }){Text("Confirm remove device owner")}
                                        TextButton(onClick={ confirmClearOwner=false }){Text("Cancel")}
                                    }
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
}


@Composable
private fun RecoveryField(
    label:String,
    value:String,
    password:Boolean,
    ready:Boolean,
    imeAction:ImeAction=ImeAction.Done,
    onSubmit:(()->Unit)?=null,
    update:(String)->Unit,
) {
    OutlinedTextField(value,{updated->
        if(password || updated.all { it in '0'..'9' })update(updated)
    },modifier=Modifier.fillMaxWidth(),enabled=ready,label={Text(label)},
        visualTransformation=PasswordVisualTransformation(),
        keyboardOptions=KeyboardOptions(
            keyboardType=if(password)KeyboardType.Password else KeyboardType.NumberPassword,
            autoCorrectEnabled=false,
            imeAction=imeAction,
        ),
        keyboardActions=KeyboardActions(
            onDone={ onSubmit?.invoke() },
            onGo={ onSubmit?.invoke() },
        ),
        singleLine=true)
}
