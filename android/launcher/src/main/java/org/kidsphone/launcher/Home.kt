package org.kidsphone.launcher

import org.kidsphone.ContactNumber
import android.app.admin.DevicePolicyManager
import org.kidsphone.parentOnly
import org.kidsphone.permitsApp
import org.kidsphone.schedulePause
import org.kidsphone.nextScheduleCheckMillis
import java.time.ZonedDateTime
import android.app.role.RoleManager
import android.content.*
import org.kidsphone.availableApps
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.ContactsContract
import org.kidsphone.protectFamilyScreen
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

class Home:ComponentActivity(){
    internal var wallpaper by mutableIntStateOf(0)
    internal var dark by mutableStateOf(false)
    private var page by mutableStateOf("Home")
    private var state by mutableStateOf(Snapshot())
    private var lines by mutableStateOf(emptyList<ViewRow>())
    private var providerChange by mutableIntStateOf(0)
    private fun canRead(view:String)=checkSelfPermission("android.permission.READ_"+view.uppercase())==0
    private fun permittedShortcut(current:Snapshot,pkg:String):Boolean {
        if(!current.settings.permitsApp(pkg))return false
        if(current.parent)return true
        return runCatching {
            val manager=getSystemService(DevicePolicyManager::class.java)
            !packageManager.isPackageSuspended(pkg) &&
                (!current.owner || (manager.isLockTaskPermitted(packageName) && manager.isLockTaskPermitted(pkg) &&
                getSystemService(android.app.ActivityManager::class.java).lockTaskModeState ==
                    android.app.ActivityManager.LOCK_TASK_MODE_LOCKED)) && !parentOnly(pkg)
        }.getOrDefault(false)
    }

    private var viewGeneration by mutableIntStateOf(0)
    private var draftLine by mutableStateOf<Int?>(null)
    private fun availableLine()=if(hasSendPermission())selectedSmsLine() else null
    private fun closeView() {
        draftLine=null
        page="Home"
        lines=emptyList()
        viewGeneration++
    }
    private var smsCapable by mutableStateOf(false)
    private var nextSmsCheck=0L

    private fun refreshSmsCapability(unlocked:Boolean) {
        // Direct-boot Home can outlive the locked user. Inbox is only resolvable
        // after unlock. Staging builds can deliberately omit the receiver.
        if(!unlocked){
            smsCapable=false
            nextSmsCheck=0L
            return
        }
        val now=android.os.SystemClock.elapsedRealtime()
        if(now<nextSmsCheck)return
        smsCapable=runCatching {
            getSystemService(RoleManager::class.java).isRoleAvailable(RoleManager.ROLE_SMS) &&
                packageManager.getReceiverInfo(ComponentName(this,Inbox::class.java),0).enabled
        }.getOrDefault(false)
        nextSmsCheck=now+10000L
    }

    private var appearanceLoaded=false
    private fun refresh(){
        val unlocked=getSystemService(android.os.UserManager::class.java).isUserUnlocked
        refreshSmsCapability(unlocked)
        // Home can start before the first unlock and stay alive across it.
        // Keep default colors until credential-protected storage is available.
        if(unlocked && !appearanceLoaded){
            val appearance=getSharedPreferences("appearance",MODE_PRIVATE)
            wallpaper=appearance.getInt("wallpaper",0)
            dark=appearance.getBoolean("dark",false)
            appearanceLoaded=true
        }
        val next=if(unlocked) snapshot(foreground=hasWindowFocus() &&
            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
            getSystemService(android.os.PowerManager::class.java).isInteractive &&
            !getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) else Snapshot()
        if(next.settings.optString("currentPeriod")!=state.settings.optString("currentPeriod") ||
            next.settings.optLong("revision")!=state.settings.optLong("revision") ||
            next.parent!=state.parent || next.periods.toString()!=state.periods.toString() ||
            ((page=="Contacts" || page=="Calendar") && (!canRead(page) || !state.sameWorkspace(next,page))) ||
            (page=="Messages" && (!smsCapable || !hasSmsRole() || !next.sameMessageAccess(state) || !next.texting.read ||
                (next.texting.send && draftLine!=availableLine())))){
            closeView()
        }
        state=next
        val allowed=getSystemService(DevicePolicyManager::class.java).isLockTaskPermitted(packageName)
        val locked=getSystemService(android.app.ActivityManager::class.java).lockTaskModeState ==
            android.app.ActivityManager.LOCK_TASK_MODE_LOCKED
        if(allowed && !state.parent && !locked && hasWindowFocus() && unlocked &&
            !getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked){
            // Boot and direct HOME launches may arrive before the owner agent.
            // Make the isolated fallback task the root of the locked stack.
            runCatching {
                startActivity(Intent(this,KioskBase::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    android.app.ActivityOptions.makeBasic().setLockTaskEnabled(true).toBundle())
            }.onFailure { runCatching { startLockTask() } }
        }else if(locked && state.parent && hasWindowFocus()){
            runCatching {
                val base=ComponentName(this,KioskBase::class.java)
                val tasks=getSystemService(android.app.ActivityManager::class.java).appTasks
                if(tasks.any { it.taskInfo?.baseActivity==base })
                    startActivity(Intent(KioskBase.RELEASE).setComponent(base).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                else stopLockTask()
            }
        }
    }
    override fun onResume(){super.onResume();refresh()}
    private var homeFocused by mutableStateOf(false)
    override fun onWindowFocusChanged(hasFocus:Boolean) {
        super.onWindowFocusChanged(hasFocus)
        homeFocused=hasFocus
        // Direct-boot Home may already be resumed behind the secure keyguard.
        // Re-read policy on focus instead of waiting for the periodic refresh.
        if(hasFocus && !isFinishing && !isDestroyed &&
            getSystemService(android.app.ActivityManager::class.java).lockTaskModeState ==
                android.app.ActivityManager.LOCK_TASK_MODE_NONE &&
            getSystemService(DevicePolicyManager::class.java).isLockTaskPermitted(packageName)) {
            refresh()
        }
    }
    override fun onPause(){
        if(page=="Messages" || page=="Calendar" || page=="Contacts")closeView()
        super.onPause()
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        // A new HOME or SENDTO launch must not resurface a prior conversation.
        closeView()
        refresh()
    }
    override fun onStop(){closeView();super.onStop()}
    private fun readView(name:String,expected:Snapshot):List<ViewRow> {
        if(name=="Messages")return messages(expected)
        return when(name) {
            "Contacts" -> contactRows(expected)
            "Calendar" -> if(expected.sameWorkspace(snapshot(),name))
                calendarRows(if(expected.parent)null else expected.settings.optJSONObject("calendarRules"))
                else emptyList()
            else -> emptyList()
        }.map { ViewRow(it) }
    }
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        window.protectFamilyScreen()
        val roles=getSystemService(RoleManager::class.java)
        // Side-by-side test builds deliberately omit some role handlers.
        val homeCapable=roles.isRoleAvailable(RoleManager.ROLE_HOME) &&
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setPackage(packageName),0).any { it.activityInfo.name==Home::class.java.name }
        setContent {
            val role=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){refresh()}
            val permissions=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){refresh()}
            var notice by remember(state.parent,state.texting,state.settings.optLong("revision")) {mutableStateOf("")}
            LaunchedEffect(state.parentDeadline) {
                val end=state.parentDeadline
                if(end>0) {
                    delay((end-android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0))
                    if(state.parentDeadline==end) {
                        closeView()
                        refresh()
                    }
                }
            }
            var clock by remember{mutableStateOf("")}
            var today by remember{mutableStateOf("")}
            LaunchedEffect(Unit){
                while(true){
                    refresh()
                    clock=LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm a"))
                    today=LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, MMM d"))
                    delay(1000)
                }
            }
            val scope=rememberCoroutineScope()
            // A local period change can replace the assigned apps without a sync.
            val policyRevision=state.settings.optLong("revision")
            val period=state.settings.optString("currentPeriod")
            var available by remember(state.parent,policyRevision,period,homeFocused,page) {
                mutableStateOf(emptySet<String>())
            }
            var pause by remember(state.parent,policyRevision,period,homeFocused,page) { mutableStateOf<String?>(null) }
            LaunchedEffect(state.parent,policyRevision,period,homeFocused,state.settings.optString("localApp"),state.settings.optString("localPause"),page) {
                while(page=="Home" && homeFocused && !state.parent) {
                    val checkedAt=ZonedDateTime.now()
                    if(hasWindowFocus()) {
                        val (apps,reason)=withContext(Dispatchers.IO) {
                            val current=snapshot()
                            val now=checkedAt
                            runCatching {
                                val message=when {
                                    current.parent || current.settings.optJSONObject("apps")?.let { apps -> apps.keys().asSequence().none { current.settings.permitsApp(it) } }!=false -> null
                                    schoolApplies(current,now) -> "School time"
                                    else -> current.settings.schedulePause(now)
                                }
                                (if(message==null && !current.parent)current.settings.availableApps(now,false) else emptySet()) to message
                            }.getOrDefault(emptySet<String>() to null)
                        }
                        available=apps
                        pause=reason
                    }
                    // Refresh at local opening and closing times even while offline.
                    val wait=runCatching {
                        nextScheduleCheckMillis(state.settings,checkedAt) -
                            java.time.Duration.between(checkedAt,ZonedDateTime.now()).toMillis()
                    }.getOrDefault(10000L)
                    delay(wait.coerceIn(100L,10000L))
                }
            }
            // Handler resolution can involve many package-manager calls. Keep it out of
            // the clock recomposition. A tap always checks the current state again.
            var visible by remember(state.parent,state.owner,policyRevision,period,homeFocused,page) {
                mutableStateOf(emptySet<String>())
            }
            LaunchedEffect(state.parent,state.owner,policyRevision,period,homeFocused,page) {
                while(page=="Home" && homeFocused) {
                    if(hasWindowFocus()){
                        val current=state
                        visible=withContext(Dispatchers.IO){
                            current.settings.optJSONObject("apps")?.keys()?.asSequence()
                                ?.filter { permittedShortcut(current,it) }?.toSet().orEmpty()
                        }
                    }
                    delay(2500)
                }
            }
            val title=page
            BackHandler(title!="Home"){closeView()}
            DisposableEffect(title) {
                val uri=when(title) {
                    "Contacts" -> ContactsContract.AUTHORITY_URI
                    "Calendar" -> CalendarContract.CONTENT_URI
                    else -> null
                }
                val observer=object:android.database.ContentObserver(android.os.Handler(mainLooper)) {
                    override fun onChange(selfChange:Boolean) {
                        if(page==title) {
                            lines=emptyList()
                            providerChange++
                        }
                    }
                }
                val registered=uri!=null && runCatching {
                    contentResolver.registerContentObserver(uri,true,observer)
                }.isSuccess
                onDispose { if(registered)contentResolver.unregisterContentObserver(observer) }
            }
            LaunchedEffect(title,state.parent,providerChange,viewGeneration){
                while(title!="Home" && title==page){
                    val generation=viewGeneration
                    val request=providerChange
                    val expected=state
                    val result=withContext(Dispatchers.IO){runCatching{readView(title,expected)}.getOrElse{listOf(ViewRow("Access required in parent setup"))}}
                    refresh()
                    if(generation==viewGeneration && page==title && request==providerChange && (title!="Messages" || expected.sameMessageAccess(state)))lines=result
                    delay(if(title=="Messages")2000 else 30000)
                }
            }
            val lightScheme = lightColorScheme(
                primary = Color(0xFF004541),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFE0F2F0),
                onPrimaryContainer = Color(0xFF004541),
                secondary = Color(0xFF3E6561),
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
            val darkScheme = darkColorScheme(
                primary = Color(0xFF8FD3CC),
                onPrimary = Color(0xFF003734),
                primaryContainer = Color(0xFF115E59),
                onPrimaryContainer = Color(0xFFE0F2F0),
                background = Color(0xFF0C1514),
                onBackground = Color(0xFFDAE5E2),
                surface = Color(0xFF141D1C),
                onSurface = Color(0xFFDAE5E2),
                surfaceVariant = Color(0xFF182120),
                onSurfaceVariant = Color(0xFFBEC9C7),
                outline = Color(0xFF3F4947)
            )
            MaterialTheme(colorScheme=if(dark) darkScheme else lightScheme){
                Surface(modifier=Modifier.fillMaxSize(),color=when(wallpaper){
                    1 -> if(dark)Color(0xff172c45) else Color(0xffe5f2ff)
                    2 -> if(dark)Color(0xff3a2139) else Color(0xffffe8fa)
                    else -> MaterialTheme.colorScheme.background
                }){
                    val scroll=rememberScrollState()
                    Column(Modifier.systemBarsPadding().verticalScroll(scroll).padding(20.dp), verticalArrangement=Arrangement.spacedBy(14.dp)){
                        Row(
                            modifier=Modifier.fillMaxWidth(),
                            verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.SpaceBetween
                        ) {
                            Surface(
                                shape=RoundedCornerShape(50),
                                color=if(state.parent) Color(0xFFFEF3C7) else MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    if(state.parent)"PARENT MODE" else "KIDS PHONE",
                                    modifier=Modifier.padding(horizontal=12.dp,vertical=5.dp),
                                    color=if(state.parent) Color(0xFF78350F) else MaterialTheme.colorScheme.onPrimaryContainer,
                                    style=MaterialTheme.typography.labelMedium,
                                    fontWeight=FontWeight.Bold,
                                    letterSpacing=1.2.sp
                                )
                            }
                            if(title=="Home") {
                                OutlinedButton(
                                    shape=RoundedCornerShape(50),
                                    contentPadding=PaddingValues(horizontal=12.dp,vertical=4.dp),
                                    onClick={runCatching{startActivity(agentIntent()
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))}.onFailure{notice="Install Kids Phone Agent to manage this phone"}}
                                ){Text("Parent access",style=MaterialTheme.typography.labelLarge)}
                            }
                        }
                        if(title=="Home") {
                            Column(verticalArrangement=Arrangement.spacedBy(2.dp),modifier=Modifier.padding(vertical=4.dp)) {
                                Text(clock,fontSize=44.sp,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onBackground,letterSpacing=(-1).sp)
                                if(today.isNotEmpty()) Text(today,style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            Row(
                                modifier=Modifier.fillMaxWidth(),
                                verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    title,
                                    modifier=Modifier.weight(1f),
                                    style=MaterialTheme.typography.headlineMedium,
                                    fontWeight=FontWeight.Bold,
                                    color=MaterialTheme.colorScheme.onBackground
                                )
                                OutlinedButton(
                                    onClick={closeView()},
                                    shape=RoundedCornerShape(8.dp),
                                    border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),
                                    contentPadding=PaddingValues(horizontal=14.dp,vertical=8.dp)
                                ){Text("Back home")}
                            }
                        }
                        if(title=="Home"){
                            if(!state.parent && state.workspaceAllowed("Calendar") && canRead("Calendar"))
                                state.settings.optJSONObject("calendarRules")?.let { AgendaReminder(it) }
                            if(state.settings.has("boundary")) Text("School rules use this phone’s location when available",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            if(state.incomingCallsHidden){
                                Surface(color=MaterialTheme.colorScheme.errorContainer,shape=RoundedCornerShape(12.dp)){
                                    Text("Incoming calls may be hidden. Tell a parent.",Modifier.fillMaxWidth()
                                        .padding(12.dp).semantics { liveRegion=LiveRegionMode.Polite },
                                        color=MaterialTheme.colorScheme.onErrorContainer)
                                }
                            }
                            val coreActions=buildList {
                                add("Phone")
                                if(smsCapable && state.texting.read) add("Messages")
                                if(state.workspaceAllowed("Contacts")) add("Contacts")
                                if(state.workspaceAllowed("Calendar")) add("Calendar")
                            }
                            Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                                coreActions.chunked(2).forEach { pair ->
                                    Row(modifier=Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                                        pair.forEach { item ->
                                            val isPhone = item=="Phone"
                                            val openItem:()->Unit = {
                                                if(isPhone) {
                                                    openPhone()
                                                } else {
                                                    notice=""
                                                    val granted=when(item){
                                                        "Messages"->hasSmsRole()
                                                        else->canRead(item)
                                                    }
                                                    if(item!="Messages" && !state.sameWorkspace(snapshot(),item))refresh()
                                                    else if(item=="Contacts" && !state.parent && state.settings.optBoolean("localDirectory")){
                                                        runCatching { startActivity(agentIntent()
                                                            .putExtra("showContacts",true)) }.onFailure { notice="Contacts unavailable" }
                                                    }else if(item=="Messages" && !state.sameMessageAccess(snapshot()))refresh()
                                                    else if(granted){
                                                        draftLine=if(item=="Messages" && state.texting.send)availableLine() else null
                                                        page=item
                                                    }
                                                    else if(!state.parent || !snapshot().parent)notice="Ask a parent to finish setup"
                                                    else if(item=="Messages")role.launch(roles.createRequestRoleIntent(RoleManager.ROLE_SMS))
                                                    else permissions.launch(arrayOf("android.permission.READ_"+item.uppercase()))
                                                }
                                            }
                                            if(isPhone) {
                                                Button(
                                                    onClick=openItem,
                                                    shape=RoundedCornerShape(14.dp),
                                                    modifier=Modifier.weight(1f).height(76.dp)
                                                ) { Text(item,fontSize=19.sp,fontWeight=FontWeight.SemiBold) }
                                            } else {
                                                Surface(
                                                    onClick=openItem,
                                                    shape=RoundedCornerShape(14.dp),
                                                    color=MaterialTheme.colorScheme.surface,
                                                    border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),
                                                    modifier=Modifier.weight(1f).height(76.dp)
                                                ) {
                                                    Box(contentAlignment=Alignment.Center,modifier=Modifier.fillMaxSize().padding(12.dp)) {
                                                        Text(item,fontSize=18.sp,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurface)
                                                    }
                                                }
                                            }
                                        }
                                        if(pair.size==1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                            if(!state.parent) pause?.let {
                                Surface(shape=RoundedCornerShape(10.dp),color=Color(0xFFFEF3C7)) {
                                    Text("Optional apps paused · $it",modifier=Modifier.fillMaxWidth().padding(12.dp),color=Color(0xFF78350F),style=MaterialTheme.typography.bodyMedium)
                                }
                            }
                            if(!state.parent && state.settings.has("localPause")){
                                val target=state.settings.getString("localPause")
                                val left=state.settings.optLong("localPauseDeadline")-android.os.SystemClock.elapsedRealtime()
                                val label=if(target=="*") "Optional apps" else runCatching {
                                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(target,0)).toString()
                                }.getOrDefault(target)
                                if(left>0) Text("$label paused by family automation · "+((left+59999)/60000)+" min left")
                            }
                            if(!state.parent)ChildTools(state.settings)
                            if(state.parent && checkSelfPermission(android.Manifest.permission.WRITE_CALENDAR)!=0)
                                TextButton(onClick={if(snapshot().parent)permissions.launch(arrayOf(android.Manifest.permission.READ_CALENDAR,android.Manifest.permission.WRITE_CALENDAR))}){Text("Enable calendar writing")}
                            val permittedApps=visible.filter { state.settings.permitsApp(it) && packageManager.getLaunchIntentForPackage(it)!=null }.sorted()
                            if(permittedApps.isNotEmpty()) {
                                Text("APPROVED APPS",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,letterSpacing=1.2.sp,fontWeight=FontWeight.Bold)
                                Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                    permittedApps.chunked(2).forEach { rowApps ->
                                        Row(modifier=Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                            rowApps.forEach { pkg ->
                                                val app=packageManager.getLaunchIntentForPackage(pkg)
                                                val enabled=state.parent || pkg in available
                                                val detail=if(enabled)"" else " · Paused"
                                                if(app!=null) OutlinedButton(
                                                    enabled=enabled,
                                                    shape=RoundedCornerShape(12.dp),
                                                    modifier=Modifier.weight(1f).heightIn(min=52.dp),
                                                    onClick={
                                                        scope.launch {
                                                            val before=snapshot()
                                                            val allowed=withContext(Dispatchers.IO){
                                                                before.parent || runCatching {
                                                                    val now=ZonedDateTime.now()
                                                                    pkg in before.settings.availableApps(now,schoolApplies(before,now))
                                                                }.getOrDefault(false)
                                                            }
                                                            val current=snapshot()
                                                            if(allowed && hasWindowFocus() && current.parent==before.parent &&
                                                                current.settings.toString()==before.settings.toString() &&
                                                                current.owner==before.owner && permittedShortcut(current,pkg) &&
                                                                app.component?.packageName==pkg){
                                                                runCatching{startActivity(app)}.onFailure{notice="App unavailable"}
                                                            }else notice="App paused"
                                                        }
                                                    }
                                                ){Text((app.resolveActivityInfo(packageManager,0)?.loadLabel(packageManager)?.toString()?:pkg)+detail)}
                                            }
                                            if(rowApps.size==1) Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                            if(state.parent && state.settings.has("boundary") &&
                                checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)!=0)
                                TextButton(onClick={
                                    if(snapshot().parent)permissions.launch(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                        android.Manifest.permission.ACCESS_FINE_LOCATION))
                                }){Text("Enable local school zone check")}
                            if(state.parent && !smsCapable)Text("SMS is unavailable on this build or device.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            if(state.parent && homeCapable && !roles.isRoleHeld(RoleManager.ROLE_HOME))TextButton(onClick={role.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))}){Text("Set home app")}
                            if(notice.isNotEmpty()) Text(notice,color=MaterialTheme.colorScheme.error)
                        }else{
                            if(title=="Calendar" && !state.parent)key(viewGeneration,providerChange){
                                state.settings.optJSONObject("calendarRules")?.let { EventComposer(it) }
                            }
                            if(title=="Messages" && state.texting.read && !state.texting.send) {
                                Surface(
                                    shape=RoundedCornerShape(50),
                                    color=MaterialTheme.colorScheme.surfaceVariant,
                                    border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline)
                                ) {
                                    Text(
                                        "Read only · Approved numbers",
                                        modifier=Modifier.padding(horizontal=12.dp,vertical=6.dp),
                                        style=MaterialTheme.typography.labelMedium,
                                        fontWeight=FontWeight.SemiBold,
                                        color=MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            var reply:((String)->Unit)?=null
                            val composer=title=="Messages" && state.texting.send
                            val line=draftLine
                            if(composer && !hasSendPermission()){
                                Surface(
                                    shape=RoundedCornerShape(12.dp),
                                    color=if(dark) Color(0xFF3E2D12) else Color(0xFFFEF3C7),
                                    modifier=Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        "Read only · Ask a parent to check SMS permissions",
                                        modifier=Modifier.padding(14.dp),
                                        style=MaterialTheme.typography.bodyMedium,
                                        color=if(dark) Color(0xFFFDE68A) else Color(0xFF78350F)
                                    )
                                }
                            }else if(composer && line==null){
                                Surface(
                                    shape=RoundedCornerShape(12.dp),
                                    color=if(dark) Color(0xFF3E2D12) else Color(0xFFFEF3C7),
                                    modifier=Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        "Read only · Ask a parent to choose a default SIM for texts",
                                        modifier=Modifier.padding(14.dp),
                                        style=MaterialTheme.typography.bodyMedium,
                                        color=if(dark) Color(0xFFFDE68A) else Color(0xFF78350F)
                                    )
                                }
                            }else if(composer && line!=null){
                                val generation=viewGeneration
                                val draft=remember(generation) {state}
                                var address by remember(generation) {mutableStateOf("")}
                                var body by remember(generation) {mutableStateOf("")}
                                if(!draft.parent && body.isEmpty())reply={number->
                                    val current=snapshot()
                                    if(page=="Messages" && generation==viewGeneration && hasWindowFocus() &&
                                        hasSmsRole() && availableLine()==line && draft.sameMessageAccess(current) && current.allows(number)){
                                        address=number
                                        notice=""
                                        scope.launch { scroll.scrollTo(0) }
                                    }else closeView()
                                }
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
                                        val contacts=draft.settings.optJSONObject("localNames")
                                        if(!draft.parent && contacts!=null){
                                            val choices=remember(generation){
                                                contacts.keys().asSequence().filter { draft.allows(it) }
                                                    .sortedBy { contacts.getString(it).lowercase() }.toList()
                                            }
                                            if(choices.isNotEmpty()) Box {
                                                var expanded by remember(generation){mutableStateOf(false)}
                                                OutlinedButton(
                                                    onClick={expanded=true},
                                                    shape=RoundedCornerShape(8.dp),
                                                    border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline)
                                                ) { Text("Choose contact") }
                                                DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){
                                                    choices.forEach { n ->
                                                        DropdownMenuItem(text={Text(contacts.getString(n)+" · "+n)},
                                                            onClick={address=n;expanded=false})
                                                    }
                                                }
                                            }
                                        }
                                        val destination=remember(address,draft.homeCountry){
                                            ContactNumber.normalize(address,draft.homeCountry)
                                        }
                                        OutlinedTextField(
                                            address,
                                            {if(it.length<=32)address=it},
                                            modifier=Modifier.fillMaxWidth(),
                                            singleLine=true,
                                            keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(
                                                keyboardType=androidx.compose.ui.text.input.KeyboardType.Phone),
                                            label={Text("Phone number")},
                                            supportingText={
                                                Text(when {
                                                    destination!=null && !draft.allows(destination) -> "You can’t text this number right now"
                                                    destination!=null -> "To "+ContactNumber.display(destination)
                                                    address.isBlank() || draft.homeCountry==null -> ContactNumber.hint(draft.homeCountry)
                                                    else -> "Check the number and area code"
                                                })
                                            }
                                        )
                                        OutlinedTextField(
                                            body,
                                            {body=it},
                                            modifier=Modifier.fillMaxWidth(),
                                            label={Text("Text message")}
                                        )
                                        Button(
                                            enabled=destination!=null && draft.allows(destination) && body.isNotBlank() && body.length<=1000,
                                            shape=RoundedCornerShape(8.dp),
                                            modifier=Modifier.fillMaxWidth().height(46.dp),
                                            onClick={runCatching{
                                                check(page=="Messages" && generation==viewGeneration && hasWindowFocus())
                                                send(address,body,draft,line)
                                            }.onSuccess{body="";notice="Submitted"}.onFailure{notice="Unable to send. Check the approved number."}}
                                        ){Text("Send",fontWeight=FontWeight.SemiBold)}
                                        if(notice.isNotEmpty()) Text(
                                            notice,
                                            style=MaterialTheme.typography.bodySmall,
                                            color=if(notice=="Submitted") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                            if(lines.isEmpty()) {
                                Surface(
                                    modifier=Modifier.fillMaxWidth(),
                                    shape=RoundedCornerShape(12.dp),
                                    color=MaterialTheme.colorScheme.surfaceVariant,
                                    border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline)
                                ) {
                                    Text(
                                        "Nothing to show",
                                        modifier=Modifier.padding(horizontal=16.dp,vertical=20.dp),
                                        style=MaterialTheme.typography.bodyMedium,
                                        color=MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                                lines.forEach { entry ->
                                    Surface(
                                        modifier=Modifier.fillMaxWidth(),
                                        shape=RoundedCornerShape(12.dp),
                                        color=MaterialTheme.colorScheme.surface,
                                        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline)
                                    ) {
                                        Row(
                                            modifier=Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=12.dp),
                                            verticalAlignment=Alignment.CenterVertically,
                                            horizontalArrangement=Arrangement.spacedBy(10.dp)
                                        ){
                                            Text(
                                                entry.text,
                                                modifier=Modifier.weight(1f),
                                                style=MaterialTheme.typography.bodyMedium,
                                                color=MaterialTheme.colorScheme.onSurface
                                            )
                                            val target=entry.replyTo
                                            val choose=reply
                                            if(target!=null && choose!=null) {
                                                OutlinedButton(
                                                    onClick={choose(target)},
                                                    shape=RoundedCornerShape(8.dp),
                                                    border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline),
                                                    contentPadding=PaddingValues(horizontal=12.dp,vertical=6.dp)
                                                ){Text("Reply",style=MaterialTheme.typography.labelLarge)}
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
}
