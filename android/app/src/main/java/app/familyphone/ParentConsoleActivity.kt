package app.familyphone

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import org.kidsphone.agent.KioskGuards
import org.kidsphone.agent.KioskSupervisor
import org.kidsphone.agent.NetworkPolicy
import org.kidsphone.agent.active
import org.kidsphone.agent.captureAndQueueLocation
import org.kidsphone.agent.ensureKioskEnabled
import org.kidsphone.agent.hasBackgroundLocationPermission
import org.kidsphone.agent.hasForegroundLocationPermission
import org.kidsphone.agent.owner
import org.kidsphone.agent.pairingCode
import org.kidsphone.agent.policy as agentPolicy
import org.kidsphone.agent.prefs as agentPrefs
import org.kidsphone.agent.saveRecoverySecretInParentMode as agentSaveRecoverySecret
import org.kidsphone.agent.session as agentSession
import org.kidsphone.agent.sync as agentSync
import org.kidsphone.agent.validRecovery as agentValidRecovery
import org.kidsphone.protectFamilyScreen
import java.util.concurrent.Executors

class ParentConsoleActivity : ComponentActivity() {
    companion object {
        const val EXTRA_CHILD_PARENT_MODE = "childParentMode"
        const val EXTRA_DEVICE_CONTROLS = "deviceControls"
    }

    private val io = Executors.newSingleThreadExecutor()
    private val childParentMode by lazy { intent.getBooleanExtra(EXTRA_CHILD_PARENT_MODE, false) }
    private lateinit var api: ParentApi
    private lateinit var billing: PlayBillingManager

    private var signedIn by mutableStateOf(false)
    private var stateJson by mutableStateOf<JSONObject?>(null)
    private var busy by mutableStateOf(false)
    private var banner by mutableStateOf("")
    private var selectedTab by mutableIntStateOf(0)
    private var mapFocusChild by mutableStateOf<String?>(null)
    private var detailChild by mutableStateOf<String?>(null)
    private var phoneHealthChild by mutableStateOf<String?>(null)
    private var editingPolicyTarget by mutableStateOf<Pair<String, WeeklyPolicyModel?>?>(null)
    private var pendingInviteCode by mutableStateOf<String?>(null)
    private var pendingInvitePhone by mutableStateOf("")
    private var pendingInviteEmail by mutableStateOf("")
    private var promptPinBeforeLock by mutableStateOf(false)
    private var billingStatus by mutableStateOf("")
    private var billingReady by mutableStateOf(false)
    private var nowSec by mutableLongStateOf(System.currentTimeMillis() / 1000L)
    private var showChildLocationDisclosure by mutableStateOf(false)
    private var childLocationTick by mutableIntStateOf(0)

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* optional grant */ }

    private val localPhoneStatePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        if (childParentMode) {
            io.execute { runCatching { agentSync() }; refreshState(silent = true) }
        }
    }

    private val childBackgroundLocationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        childLocationTick++
        if (childParentMode) {
            val hostCtx = this
            if (granted || hostCtx.hasBackgroundLocationPermission()) {
                banner = "Family Map location enabled (Allow all the time)."
                io.execute {
                    runCatching { hostCtx.captureAndQueueLocation(forceFresh = true) }
                    runCatching { agentSync() }
                    refreshState(silent = true)
                }
            } else if (hostCtx.hasForegroundLocationPermission()) {
                banner = "Select 'Allow all the time' in Android Location settings so Family Map updates in Kids Mode."
            }
        }
    }

    private val childForegroundLocationPermission = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        childLocationTick++
        if (childParentMode) {
            val hostCtx = this
            val fgOk = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
                hostCtx.hasForegroundLocationPermission()
            if (fgOk && !hostCtx.hasBackgroundLocationPermission()) {
                childBackgroundLocationPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            } else if (fgOk) {
                io.execute {
                    runCatching { hostCtx.captureAndQueueLocation(forceFresh = true) }
                    runCatching { agentSync() }
                    refreshState(silent = true)
                }
            }
        }
    }

    private fun launchChildLocationGrantAfterDisclosure() {
        showChildLocationDisclosure = false
        if (!childParentMode) return
        if (!hasForegroundLocationPermission()) {
            childForegroundLocationPermission.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        } else if (!hasBackgroundLocationPermission()) {
            childBackgroundLocationPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val allowDebugShots = isDebuggable && (
            intent.getBooleanExtra("allowDebugScreenshots", false) ||
                java.io.File(cacheDir, ".debug_qa_shots").exists()
            )
        if (childParentMode) {
            if (!allowDebugShots) window.protectFamilyScreen()
            if (!isChildParentSessionActive()) {
                exitChildParentMode(lockNow = false)
                return
            }
            io.execute {
                runCatching { KioskGuards(this@ParentConsoleActivity).ensureParentModeUnrestricted() }
            }
        }
        api = ParentApi(this)
        signedIn = ParentPrefs.session(this) != null
        selectedTab = intent.getIntExtra(ParentNotifications.EXTRA_TAB, 0).coerceIn(0, 3)
        if (selectedTab == ParentNotifications.TAB_MAP) {
            mapFocusChild = intent.getStringExtra(ParentNotifications.EXTRA_FOCUS_CHILD)?.takeIf { it.isNotBlank() }
        }
        ParentNotifications.ensureChannel(this)
        ParentNotifications.ensureSchoolAlertChannel(this)

        billing = PlayBillingManager(
            ctx = this,
            onStatus = { msg -> runOnUiThread { banner = msg; billingStatus = msg } },
            onVerifiedPurchase = { token, basePlanId ->
                if (!signedIn || stateJson == null) return@PlayBillingManager
                runAsync {
                    val res = api.call(
                        "verifyPlaySubscription",
                        stateJson,
                        JSONObject()
                            .put("purchaseToken", token)
                            .put("productId", PLAY_SUBSCRIPTION_PRODUCT_ID)
                            .put("basePlanId", basePlanId),
                    )
                    applyState(res, "Subscription active for your whole family.")
                }
            },
        )
        billing.connect { ready, msg ->
            runOnUiThread {
                billingReady = ready
                billingStatus = msg
            }
        }

        if (signedIn) {
            requestNotifPermission()
            ParentNotifications.schedulePolling(this)
            refreshState()
        }

        setContent {
            MaterialTheme(colorScheme = FamilyPhoneColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    var childRemainingSec by remember { mutableLongStateOf(remainingChildSessionSeconds()) }
                    LaunchedEffect(childParentMode) {
                        while (childParentMode) {
                            if (!isChildParentSessionActive()) {
                                exitChildParentMode(lockNow = false)
                                break
                            }
                            childRemainingSec = remainingChildSessionSeconds()
                            delay(1000L)
                        }
                    }
                    if (!signedIn) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            if (childParentMode) {
                                ChildParentModeBar(
                                    remainingSec = childRemainingSec,
                                    pairedChildName = agentPrefs().getString("childName", null)?.takeIf { it.isNotBlank() },
                                    onOfflineTools = {
                                        startActivity(
                                            Intent().setClassName(packageName, "org.kidsphone.agent.Main")
                                                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                                .putExtra(EXTRA_DEVICE_CONTROLS, true)
                                                .putExtra("allowDebugScreenshots", allowDebugShots),
                                        )
                                    },
                                    onLockKidsMode = { requestLockKidsMode() },
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .then(if (!childParentMode) Modifier.statusBarsPadding() else Modifier)
                                    .navigationBarsPadding(),
                            ) {
                                AuthScreen(
                                    busy = busy,
                                    banner = banner,
                                    isChildPhone = childParentMode,
                                    isChildPaired = childParentMode && agentPrefs().contains("policy"),
                                    defaultToSignIn = true,
                                    onLogin = { user, pass ->
                                        runAsync {
                                            val res = api.login(user, pass)
                                            applyState(res, "")
                                            onSignedIn()
                                        }
                                    },
                                    onRegister = { user, pass, email, phone ->
                                        runAsync {
                                            val res = api.register(user, pass, email, phone)
                                            applyState(res, "14-day free trial started.")
                                            onSignedIn()
                                        }
                                    },
                                    onJoin = { user, pass, inviteCode ->
                                        runAsync {
                                            val res = api.join(user, pass, inviteCode)
                                            applyState(res, "Joined family household.")
                                            onSignedIn()
                                        }
                                    },
                                    onForgot = { id ->
                                        runAsync {
                                            api.requestRecovery(id)
                                            runOnUiThread {
                                                banner = "If an account email is on file, a reset link has been sent."
                                            }
                                        }
                                    },
                                    onSwitchToChild = {
                                        ParentPrefs.setRole(this@ParentConsoleActivity, "child")
                                        setChildHomeEnabled(this@ParentConsoleActivity, true)
                                        startActivity(Intent().setClassName(packageName, "org.kidsphone.agent.Main"))
                                        finish()
                                    },
                                )
                            }
                        }
                    } else {
                        LaunchedEffect(signedIn) {
                            while (signedIn) {
                                delay(15_000L)
                                nowSec = System.currentTimeMillis() / 1000L
                                if (!busy && editingPolicyTarget == null) refreshState(silent = true)
                            }
                        }
                        LaunchedEffect(stateJson) {
                            while (true) {
                                delay(1000L)
                                nowSec = System.currentTimeMillis() / 1000L
                            }
                        }
                        ConsoleScaffold(childRemainingSec = childRemainingSec)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (childParentMode) {
            childLocationTick++
            if (!isChildParentSessionActive()) {
                exitChildParentMode(lockNow = false)
            } else {
                val hostCtx = this
                io.execute {
                    runCatching { KioskGuards(hostCtx).ensureParentModeUnrestricted() }
                    if (agentPrefs().contains("policy") && hostCtx.hasForegroundLocationPermission()) {
                        if (runCatching { hostCtx.captureAndQueueLocation(forceFresh = false) }.getOrDefault(false)) {
                            runCatching { agentSync() }
                            refreshState(silent = true)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val tab = intent.getIntExtra(ParentNotifications.EXTRA_TAB, -1)
        if (tab in 0..3) {
            editingPolicyTarget = null
            phoneHealthChild = null
            detailChild = null
            selectedTab = tab
            if (tab == ParentNotifications.TAB_MAP) {
                mapFocusChild = intent.getStringExtra(ParentNotifications.EXTRA_FOCUS_CHILD)?.takeIf { it.isNotBlank() }
                if (signedIn) refreshState(silent = true)
            }
        }
    }

    override fun onDestroy() {
        billing.destroy()
        io.shutdownNow()
        super.onDestroy()
    }

    private fun isChildParentSessionActive(): Boolean = runCatching { active() }.getOrDefault(false)

    private fun remainingChildSessionSeconds(): Long {
        val p = agentPrefs()
        val endMs = p.getLong("start", 0L) + p.getInt("minutes", 0) * 60_000L
        return ((endMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L) + 999L) / 1000L
    }

    private fun requestLockKidsMode() {
        if (childParentMode && agentPrefs().contains("policy") && !agentPrefs().contains("verifier")) {
            promptPinBeforeLock = true
            return
        }
        exitChildParentMode(lockNow = true)
    }

    private fun exitChildParentMode(lockNow: Boolean) {
        if (lockNow) {
            if (runCatching { owner() && active() }.getOrDefault(false)) {
                runCatching { KioskSupervisor(this).acknowledgeInterruption() }
            }
            runCatching { ensureKioskEnabled() }
            runCatching { agentSession(0) }
            runCatching { KioskSupervisor(this).reconcile(forceHome = true) }
            Thread {
                SystemClock.sleep(1000)
                runCatching { agentSync() }
            }.start()
        }
        finishAffinity()
    }

    @Composable
    private fun ChildParentModeBar(
        remainingSec: Long,
        pairedChildName: String? = null,
        onOfflineTools: (() -> Unit)? = null,
        onLockKidsMode: () -> Unit,
    ) {
        val mins = remainingSec / 60L
        val secs = remainingSec % 60L
        Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (!pairedChildName.isNullOrBlank()) "Parent Mode · $pairedChildName’s phone" else "Parent Mode",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${mins}:${secs.toString().padStart(2, '0')} remaining",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (onOfflineTools != null) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                        modifier = Modifier.clickable(onClick = onOfflineTools),
                    ) {
                        Text(
                            "Offline Setup",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Button(
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    onClick = onLockKidsMode,
                ) { Text("Lock Kids Mode", maxLines = 1, softWrap = false) }
            }
        }
    }

    private fun requestNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun onSignedIn() {
        runOnUiThread {
            signedIn = ParentPrefs.session(this) != null
            if (signedIn) {
                requestNotifPermission()
                ParentNotifications.schedulePolling(this)
            }
        }
    }

    private fun applyState(res: JSONObject, okMessage: String) {
        if (res.optBoolean("signedOut", false)) {
            ParentNotifications.cancelPolling(this)
            runOnUiThread {
                signedIn = false
                stateJson = null
                banner = "Please sign in again."
            }
            return
        }
        ParentNotifications.notifyNewRequests(this, res)
        ParentNotifications.notifySchoolAlerts(this, res)
        val invite = res.optString("invitation", "").takeIf { it.isNotBlank() }
        val invMeta = res.optJSONObject("inviteMeta")
        runOnUiThread {
            stateJson = res
            if (invite != null) {
                pendingInviteCode = invite
                pendingInvitePhone = invMeta.cleanStr("phone")
                pendingInviteEmail = invMeta.cleanStr("email")
            }
            if (okMessage.isNotBlank()) banner = okMessage
        }
    }

    private fun refreshState(silent: Boolean = false) {
        io.execute {
            if (childParentMode && agentPrefs().contains("policy")) {
                runCatching { agentSync() }
            }
            runCatching { api.read() }
                .onSuccess { applyState(it, "") }
                .onFailure {
                    if (!silent) {
                        runOnUiThread { banner = it.message ?: "Could not reach familyphone.app." }
                    }
                }
        }
    }

    private fun dismissAlert(alertId: String) {
        runAsync {
            val res = api.dismissSchoolAlert(alertId, stateJson)
            applyState(res, "School alert dismissed.")
        }
    }

    private fun runAsync(work: () -> Unit) {
        if (busy) return
        busy = true
        io.execute {
            try {
                work()
            } catch (ex: Exception) {
                runOnUiThread { banner = ex.message ?: "Action failed. Check your connection and try again." }
            } finally {
                runOnUiThread { busy = false }
            }
        }
    }

    @Composable
    private fun ConsoleStatusPill(text: String, kind: String) {
        val (bg, fg) = when (kind) {
            "ok" -> Color(0xFFDCFCE7) to Color(0xFF14532D)
            "warn" -> Color(0xFFFEF3C7) to Color(0xFF78350F)
            else -> Color(0xFFE3ECE9) to Color(0xFF52615E)
        }
        Surface(color = bg, shape = RoundedCornerShape(999.dp)) {
            Text(
                text,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = fg,
                maxLines = 1,
                softWrap = false,
            )
        }
    }

    @Composable
    private fun ConsoleScaffold(childRemainingSec: Long = 0L) {
        val state = stateJson
        val pendingCount = remember(state) {
            if (state == null) 0 else ParentApi.parsePendingRequests(state).size
        }

        val pairedThisPhoneChild = remember(state, childParentMode) {
            if (!childParentMode) null
            else {
                val localId = agentPrefs().getString("id", null)
                val fromState = if (localId != null) {
                    state?.optJSONObject("phones")?.optJSONObject(localId)?.optString("child")
                } else null
                fromState?.takeIf { it.isNotBlank() }
                    ?: agentPrefs().getString("childName", null)?.takeIf { it.isNotBlank() }
            }
        }

        BackHandler(enabled = editingPolicyTarget != null || phoneHealthChild != null || detailChild != null) {
            when {
                editingPolicyTarget != null -> editingPolicyTarget = null
                phoneHealthChild != null -> phoneHealthChild = null
                else -> detailChild = null
            }
        }

        Scaffold(
            topBar = {
                if (childParentMode) {
                    ChildParentModeBar(
                        remainingSec = childRemainingSec,
                        pairedChildName = pairedThisPhoneChild,
                        onOfflineTools = null,
                        onLockKidsMode = { requestLockKidsMode() },
                    )
                }
            },
            bottomBar = {
                if (editingPolicyTarget == null && phoneHealthChild == null) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        val kidsSelected = selectedTab == 0
                        NavigationBarItem(
                            selected = kidsSelected,
                            onClick = { editingPolicyTarget = null; phoneHealthChild = null; detailChild = null; selectedTab = 0 },
                            icon = {
                                NavShieldIcon(
                                    tint = if (kidsSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            label = { Text("Kids", maxLines = 1, softWrap = false) },
                        )
                        val mapSelected = selectedTab == 1
                        NavigationBarItem(
                            selected = mapSelected,
                            onClick = { editingPolicyTarget = null; phoneHealthChild = null; detailChild = null; selectedTab = 1 },
                            icon = {
                                NavMapPinIcon(
                                    tint = if (mapSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            label = { Text("Map", maxLines = 1, softWrap = false) },
                        )
                        val reqSelected = selectedTab == 2
                        NavigationBarItem(
                            selected = reqSelected,
                            onClick = { editingPolicyTarget = null; phoneHealthChild = null; detailChild = null; selectedTab = 2 },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (pendingCount > 0) {
                                            Badge(containerColor = Color(0xFFDC2626), contentColor = Color.White) {
                                                Text(pendingCount.toString(), fontSize = 10.sp)
                                            }
                                        }
                                    },
                                ) {
                                    NavInboxIcon(
                                        tint = if (reqSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                            label = { Text("Requests", maxLines = 1, softWrap = false) },
                        )
                        val setSelected = selectedTab == 3
                        NavigationBarItem(
                            selected = setSelected,
                            onClick = { editingPolicyTarget = null; phoneHealthChild = null; detailChild = null; selectedTab = 3 },
                            icon = {
                                NavSlidersIcon(
                                    tint = if (setSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            label = { Text("Settings", maxLines = 1, softWrap = false) },
                        )
                    }
                }
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .then(if (!childParentMode) Modifier.statusBarsPadding() else Modifier),
            ) {
                if (banner.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(banner, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { banner = "" }) { Text("Dismiss", maxLines = 1, softWrap = false) }
                        }
                    }
                }
                if (showChildLocationDisclosure) {
                    AlertDialog(
                        onDismissRequest = { showChildLocationDisclosure = false },
                        title = {
                            Text(
                                org.kidsphone.BACKGROUND_LOCATION_DISCLOSURE_TITLE,
                                fontWeight = FontWeight.Bold,
                            )
                        },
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
                            Button(onClick = { launchChildLocationGrantAfterDisclosure() }) {
                                Text("Continue", maxLines = 1, softWrap = false)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showChildLocationDisclosure = false }) {
                                Text("Not Now", maxLines = 1, softWrap = false)
                            }
                        },
                    )
                }
                val hostCtxForBanner = this@ParentConsoleActivity
                val needsChildBgLoc = remember(childLocationTick, childParentMode, state) {
                    childParentMode && agentPrefs().contains("policy") && !hostCtxForBanner.hasBackgroundLocationPermission()
                }
                if (needsChildBgLoc && (selectedTab == 0 || selectedTab == 1)) {
                    val fgGranted = remember(childLocationTick) { hostCtxForBanner.hasForegroundLocationPermission() }
                    Surface(
                        color = Color(0xFFE0F2F0),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Family Map Location",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF004541),
                                )
                                Text(
                                    if (fgGranted) "Tap Allow All Time so routes update while Kids Mode runs."
                                    else "Turn on location for this child phone so it appears on the Family Map.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF14532D),
                                )
                            }
                            Button(
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                onClick = { showChildLocationDisclosure = true },
                            ) {
                                Text(
                                    if (fgGranted) "Allow All Time" else "Turn On",
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
                val serverIconDigests = remember(state) { ParentApi.parseIconDigests(state) }
                val activeSchoolAlerts = remember(state) {
                    if (state == null) emptyList() else ParentApi.parseSchoolAlerts(state, activeOnly = true)
                }
                val schoolZonesMap = remember(state) { ParentApi.parseAllSchoolZones(state) }
                CompositionLocalProvider(LocalServerIconDigests provides serverIconDigests) {
                    when (selectedTab) {
                        0 -> FamilyTab(state)
                        1 -> NativeFamilyMapTab(
                            state = state,
                            busy = busy,
                            canEdit = state?.optBoolean("available", false) == true && state.optString("role") != "viewer",
                            initialFocusChild = mapFocusChild,
                            activeAlerts = activeSchoolAlerts,
                            schoolZones = schoolZonesMap,
                            onDismissAlert = { id -> dismissAlert(id) },
                            onConsumeFocusChild = { mapFocusChild = null },
                            onFetchHistory = { hrs ->
                                api.call("locationHistory", state, JSONObject().put("hours", hrs))
                            },
                            onLocateNow = { targetChild ->
                                runAsync {
                                    val extra = JSONObject()
                                    if (!targetChild.isNullOrBlank()) extra.put("child", targetChild)
                                    val res = api.call("locateNow", state, extra)
                                    if (childParentMode) {
                                        val hostCtx = this@ParentConsoleActivity
                                        runCatching { hostCtx.captureAndQueueLocation(forceFresh = true) }
                                        runCatching { agentSync() }
                                    }
                                    val refreshed = if (childParentMode) runCatching { api.read() }.getOrDefault(res) else res
                                    applyState(
                                        refreshed,
                                        if (childParentMode) "Updated GPS location from this phone." else "Live GPS check-in requested.",
                                    )
                                }
                            },
                        )
                        2 -> RequestsTab(state)
                        else -> SettingsTab(state)
                    }
                }
            }
        }
    }

    @Composable
    private fun RequestsTab(state: JSONObject?) {
        val items = remember(state) { if (state == null) emptyList() else ParentApi.parsePendingRequests(state) }
        val catalog = remember(state) { if (state == null) emptyMap() else ParentApi.parseCatalog(state) }
        val deviceLabels = remember(state) { if (state == null) emptyMap() else ParentApi.parseDeviceLabels(state) }
        var unlockTarget by remember { mutableStateOf<PendingRequestItem?>(null) }
        var unlockPhrase by remember { mutableStateOf("") }

        val auditLabels = remember {
            mapOf(
                "offline_unlock_success" to "Parent Mode unlocked (Offline PIN)",
                "offline_unlock_failed" to "Failed Parent PIN attempt",
                "online_unlock_approved" to "Parent Mode approved remotely",
                "recovery_pin_updated" to "Parent Unlock PIN updated",
                "kiosk_released" to "Kiosk lock released",
                "kiosk_interrupted" to "Kiosk lock interrupted",
                "device_owner_removed" to "Device Owner protection removed",
                "network_restored" to "Managed DNS settings restored",
                "subscription_released" to "Kiosk auto-released (plan ended)",
                "parent_mode_ended" to "Locked back into Kids Mode",
                "app_quarantined" to "New Play Store download quarantined",
                "quarantine_approved" to "Quarantined app approved",
                "quarantine_uninstall" to "Quarantined app removed",
                "school_alert_dismissed" to "School alert dismissed",
            )
        }

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Requests & Activity",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(enabled = !busy, onClick = { refreshState() }) { Text("Refresh", maxLines = 1, softWrap = false) }
            }

            Text(
                if (items.isNotEmpty()) "Needs Your Approval (${items.size})" else "Needs Your Approval",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (items.isEmpty()) {
                InfoCard(
                    title = "All caught up",
                    body = "New Play Store downloads, extra-time requests, and Parent Mode requests arrive right here.",
                )
            } else {
                items.forEach { item ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    formatRequestTitle(item, catalog),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                if (item.kind == "quarantine") {
                                    ConsoleStatusPill("Quarantined", "warn")
                                }
                            }
                            Text(
                                formatRequestSubtitle(item, nowSec, deviceLabels),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !busy,
                                    onClick = {
                                        if (item.kind == "unlock") {
                                            unlockTarget = item
                                            unlockPhrase = ""
                                        } else {
                                            decideRequest(state, item, approve = true)
                                        }
                                    },
                                ) { Text(if (item.kind == "quarantine") "Approve App" else "Approve", maxLines = 1, softWrap = false) }
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = { decideRequest(state, item, approve = false) },
                                ) { Text(if (item.kind == "quarantine") "Uninstall" else "Decline", maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                "Security & Unlock Log",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val auditArr = state?.optJSONArray("auditLog")
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (auditArr == null || auditArr.length() == 0) {
                        Text(
                            "No Parent Mode unlocks or security events recorded yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        val startIdx = (auditArr.length() - 12).coerceAtLeast(0)
                        for (i in auditArr.length() - 1 downTo startIdx) {
                            val ev = auditArr.optJSONObject(i) ?: continue
                            val evKey = ev.optString("event")
                            val title = auditLabels[evKey] ?: evKey.replace('_', ' ').replaceFirstChar { it.uppercase() }
                            val childLabel = ev.optString("child")
                            val devId = ev.optString("device")
                            val friendlyPhone = deviceLabels[devId]
                                ?: if (childLabel.isNotBlank()) "$childLabel’s Phone" else "Paired Phone"
                            val atSec = ev.optLong("at", 0L)
                            val whenText = if (atSec > 0L) {
                                java.text.DateFormat.getDateTimeInstance(
                                    java.text.DateFormat.SHORT,
                                    java.text.DateFormat.SHORT,
                                ).format(java.util.Date(atSec * 1000L))
                            } else ""
                            val loc = if (ev.has("lat") && ev.has("lon")) {
                                " · %.3f,\u00A0%.3f".format(
                                    java.util.Locale.US,
                                    ev.optDouble("lat"),
                                    ev.optDouble("lon"),
                                )
                            } else ""
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "$friendlyPhone · $whenText$loc",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (i > startIdx) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                        }
                    }
                }
            }
        }

        unlockTarget?.let { target ->
            val submitUnlock: () -> Unit = {
                if (!busy && unlockPhrase.length >= 8) {
                    val phrase = unlockPhrase
                    unlockTarget = null
                    unlockPhrase = ""
                    runAsync {
                        val extra = JSONObject()
                            .put("request", target.id)
                            .put("child", target.child)
                            .put("device", target.device)
                            .put("until", target.until)
                            .put("minutes", (target.minutes ?: 15).coerceAtLeast(1))
                            .put("approve", true)
                            .put("phrase", phrase)
                        applyState(api.call("parentAccess", state, extra), "Parent Mode approved.")
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { unlockTarget = null },
                title = { Text("Confirm Parent Mode") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Enter your passphrase to approve Parent Mode for ${target.child}.")
                        OutlinedTextField(
                            value = unlockPhrase,
                            onValueChange = { unlockPhrase = it },
                            label = { Text("Passphrase") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { submitUnlock() }),
                            singleLine = true,
                        )
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !busy && unlockPhrase.length >= 8,
                        onClick = submitUnlock,
                    ) { Text("Approve") }
                },
                dismissButton = {
                    TextButton(onClick = { unlockTarget = null }) { Text("Cancel") }
                },
            )
        }
    }

    private fun decideRequest(state: JSONObject?, item: PendingRequestItem, approve: Boolean) {
        runAsync {
            if (item.kind == "quarantine") {
                val pkg = item.pkg ?: return@runAsync
                val extra = JSONObject()
                    .put("child", item.child)
                    .put("device", item.device)
                    .put("package", pkg)
                    .put("decision", if (approve) "approve" else "uninstall")
                applyState(
                    api.call("quarantineDecision", state, extra),
                    if (approve) "Approved ${item.label ?: pkg}." else "Uninstall queued for ${item.label ?: pkg}.",
                )
                return@runAsync
            }
            val extra = JSONObject()
                .put("request", item.id)
                .put("child", item.child)
                .put("device", item.device)
                .put("until", item.until)
                .put("approve", approve)
            item.revision?.let { extra.put("revision", it) }
            val op = when (item.kind) {
                "unlock" -> "parentAccess"
                "schedule" -> {
                    item.scope?.let { extra.put("scope", it) }
                    if (approve) extra.put("minutes", (item.minutes ?: 15).coerceAtLeast(1))
                    "scheduleDecision"
                }
                else -> {
                    extra.put("kind", item.kind)
                    if (approve && item.minutes != null) extra.put("minutes", item.minutes)
                    "requestDecision"
                }
            }
            applyState(api.call(op, state, extra), if (approve) "Approved." else "Declined.")
        }
    }

    private fun pairThisPhone(state: JSONObject, child: String) {
        runAsync {
            check(isChildParentSessionActive()) { "Parent session expired — unlock again." }
            val prefs = agentPrefs()
            if (prefs.contains("hosts")) {
                if (prefs.getBoolean("managedKiosk", false)) {
                    runCatching { KioskSupervisor(this).configure(false) }
                }
                prefs.edit()
                    .remove("hosts").remove("id").remove("proof")
                    .remove("policy").remove("studio").remove("boundary")
                    .commit()
            }
            val pairRes = api.call("pair", state, JSONObject().put("child", child))
            val payload = pairRes.optJSONObject("action")?.optString("payload", "").orEmpty()
            check(payload.isNotBlank()) { "Could not prepare pairing ticket. Please try again." }
            val syncRes = agentSync(qr = payload)
            val code = pairingCode(syncRes)
            val deviceId = prefs.getString("id", "").orEmpty()
            check(!code.isNullOrBlank() && deviceId.isNotBlank()) {
                syncRes.ifBlank { "Pairing could not be started on this phone." }
            }
            val confirmRes = api.call(
                "confirm",
                pairRes,
                JSONObject().put("device", deviceId).put("confirmation", code),
            )
            runCatching { agentSync() }
            setChildHomeEnabled(this, true)
            applyState(confirmRes, "This phone is now paired to $child.")
        }
    }

    private fun parseInstalledMapForChild(state: JSONObject?, child: String): Map<String, String> {
        val obj = state?.optJSONObject("installedApps")?.optJSONObject(child) ?: return emptyMap()
        val out = linkedMapOf<String, String>()
        for (k in obj.keys()) out[k] = obj.optString(k, k)
        return out
    }

    @Composable
    private fun FamilyTab(state: JSONObject?) {
        var showAddChild by remember { mutableStateOf(false) }
        var newChildName by remember { mutableStateOf("") }
        var newChildProfile by remember { mutableStateOf("Older Kids") }
        var previewChild by remember { mutableStateOf<String?>(null) }
        var previewPolicyId by remember { mutableStateOf<String?>(null) }
        var editChildTarget by remember { mutableStateOf<String?>(null) }
        var dnsChildTarget by remember { mutableStateOf<String?>(null) }
        var replaceTargetChild by remember { mutableStateOf<String?>(null) }
        val thisDeviceId = remember(stateJson, childParentMode) {
            if (childParentMode) agentPrefs().getString("id", null) else null
        }

        val is24h = state?.optString("timeFormat", "12h") == "24h"
        val isOwner = state?.optString("role", "owner") == "owner"
        val canEdit = state?.optBoolean("available", false) == true && state.optString("role") != "viewer"
        val childrenObj = state?.optJSONObject("children")
        val childNames = remember(state) { childrenObj?.keys()?.asSequence()?.toList().orEmpty().sorted() }
        val phonesObj = state?.optJSONObject("phones")
        val rulesObj = state?.optJSONObject("rules")
        val deviceLabels = remember(state) { if (state == null) emptyMap() else ParentApi.parseDeviceLabels(state) }
        val pendingItems = remember(state) { if (state == null) emptyList() else ParentApi.parsePendingRequests(state) }
        val catalog = remember(state) { if (state == null) emptyMap() else ParentApi.parseCatalog(state) }
        val profilesList = remember(state) {
            val arr = state?.optJSONArray("profiles")
            if (arr != null && arr.length() > 0) {
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            } else {
                listOf("Young Kids", "Older Kids", "Teens")
            }
        }

        // Keep detailChild / phoneHealthChild valid if deleted/renamed
        LaunchedEffect(childNames, detailChild, phoneHealthChild) {
            if (detailChild != null && detailChild !in childNames) {
                detailChild = null
                editingPolicyTarget = null
            }
            if (phoneHealthChild != null && phoneHealthChild !in childNames) {
                phoneHealthChild = null
            }
        }

        fun childPillStatus(child: String): Pair<String, String> {
            val childPhones = buildList {
                phonesObj?.keys()?.forEach { id ->
                    val row = phonesObj.optJSONObject(id) ?: return@forEach
                    if (row.optString("child") == child) add(id to row)
                }
            }
            val dns = rulesObj?.optJSONObject(child)?.optString("dns").orEmpty()
            return when {
                childPhones.isEmpty() -> "Pair Phone" to "muted"
                childPhones.any { !it.second.optBoolean("confirmed") } -> "Confirm Code" to "warn"
                childPhones.any { it.second.optString("status") == "Parent mode" } -> "Parent Mode" to "warn"
                childPhones.any {
                    it.second.optString("status").lowercase().contains("locked kiosk") &&
                        (dns.isEmpty() || it.second.optString("network") == "matched")
                } -> "Protected" to "ok"
                else -> "Setup Needed" to "warn"
            }
        }

        // Unified Full-Screen Phone Health & Controls (combines "This Phone" + "Phone Health"!)
        val activeHealthChild = phoneHealthChild
        val activePolicyEdit = editingPolicyTarget
        if (activePolicyEdit != null && state != null) {
            val targetChild = activePolicyEdit.first
            val existingPol = activePolicyEdit.second
            val allPolicies = remember(state, targetChild) { parseWeeklyPolicies(state, targetChild) }
            val installedMap = remember(state, targetChild) { parseInstalledMapForChild(state, targetChild) }
            val currentZone = remember(state, targetChild) { ParentApi.parseSchoolZone(state, targetChild) }
            val latestChildLoc = remember(state, targetChild) { parseLatestLocations(state)[targetChild] }
            NativePolicyEditorScreen(
                child = targetChild,
                existing = existingPol,
                is24h = is24h,
                busy = busy,
                installedMap = installedMap,
                catalog = catalog,
                otherChildren = childNames.filter { it != targetChild },
                schoolZone = currentZone,
                latestChildLocation = latestChildLoc,
                onCancel = { editingPolicyTarget = null },
                onSave = { updated, alsoSiblings, pendingZone ->
                    val nextList = if (existingPol == null) {
                        allPolicies + updated
                    } else {
                        allPolicies.map { if (it.id == existingPol.id) updated else it }
                    }
                    runAsync {
                        val extra = JSONObject()
                            .put("child", targetChild)
                            .put("policies", serializeWeeklyPolicies(nextList))
                        if (alsoSiblings.isNotEmpty()) {
                            extra.put("alsoApplyTo", JSONArray(alsoSiblings))
                            extra.put("editedPolicyId", updated.id)
                        }
                        var res = api.call("saveWeeklyPolicies", state, extra)
                        if (pendingZone != null) {
                            val zonePayload = JSONObject()
                                .put("child", targetChild)
                                .put("enabled", pendingZone.enabled)
                                .put("label", pendingZone.label)
                                .put("lat", pendingZone.lat)
                                .put("lon", pendingZone.lon)
                                .put("radiusMeters", pendingZone.radiusMeters)
                                .put("graceMinutes", pendingZone.graceMinutes)
                            res = api.call("setSchoolZone", res, zonePayload)
                        }
                        runOnUiThread { editingPolicyTarget = null }
                        if (childParentMode) runCatching { agentSync() }
                        val sibMsg = if (alsoSiblings.isEmpty()) "" else " (+ ${alsoSiblings.joinToString(", ")})"
                        applyState(res, "Saved ${updated.name}$sibMsg.")
                    }
                },
                onDelete = if (existingPol != null && !existingPol.isDefault) {
                    { alsoSiblings ->
                        val nextList = allPolicies.filter { it.id != existingPol.id }
                        runAsync {
                            val extra = JSONObject()
                                .put("child", targetChild)
                                .put("policies", serializeWeeklyPolicies(nextList))
                            if (alsoSiblings.isNotEmpty()) {
                                extra.put("alsoApplyTo", JSONArray(alsoSiblings))
                                extra.put("deletedPolicyName", existingPol.name)
                            }
                            val res = api.call("saveWeeklyPolicies", state, extra)
                            runOnUiThread { editingPolicyTarget = null }
                            if (childParentMode) runCatching { agentSync() }
                            applyState(res, "Deleted ${existingPol.name}.")
                        }
                    }
                } else null,
            )
            return
        }

        // Unified Full-Screen Phone Health & Controls (combines "This Phone" + "Phone Health")
        if (activeHealthChild != null && state != null && activeHealthChild in childNames) {
            val childPhones = buildList {
                phonesObj?.keys()?.forEach { id ->
                    val row = phonesObj.optJSONObject(id) ?: return@forEach
                    if (row.optString("child") == activeHealthChild) add(id to row)
                }
            }
            val (pillText, pillKind) = childPillStatus(activeHealthChild)
            val childRule = rulesObj?.optJSONObject(activeHealthChild)
            val dns = childRule?.optString("dns").orEmpty()
            val vpn = childRule?.optString("vpn").orEmpty()
            val dnsDesc = when (dns) {
                "", "family.cloudflare-dns.com" -> "Cloudflare Families (Malware & adult blocked)"
                "security.cloudflare-dns.com" -> "Cloudflare Security (Malware blocked)"
                "one.one.one.one" -> "Standard DNS (No content filter)"
                else -> "Custom DNS · $dns"
            } + if (vpn.isNotBlank()) " · VPN" else ""
            val actionObj = state.optJSONObject("action")
            val actionQr = if (actionObj?.optString("child") == activeHealthChild) actionObj.optString("qr", "") else ""
            val qrExpiresAt = actionObj?.optLong("expiresAt", 0L) ?: 0L
            val qrBitmap = remember(actionQr) { decodeDataUriBitmap(actionQr) }

            NativePhoneHealthScreen(
                child = activeHealthChild,
                pillText = pillText,
                pillKind = pillKind,
                busy = busy,
                isOwner = isOwner,
                canEdit = canEdit,
                isChildParentMode = childParentMode,
                localDeviceId = thisDeviceId,
                childPhones = childPhones,
                deviceLabels = deviceLabels,
                dnsSummary = dnsDesc,
                qrBitmap = qrBitmap,
                qrSecondsLeft = (qrExpiresAt - nowSec).coerceAtLeast(0L),
                onBack = { phoneHealthChild = null },
                onConfirmCode = { devId, digits ->
                    runAsync {
                        applyState(
                            api.call("confirm", state, JSONObject().put("device", devId).put("confirmation", digits)),
                            "Phone paired.",
                        )
                    }
                },
                onPairThisPhone = {
                    if (agentPrefs().contains("hosts")) {
                        replaceTargetChild = activeHealthChild
                    } else {
                        pairThisPhone(state, activeHealthChild)
                    }
                },
                onShowPairingQr = {
                    runAsync {
                        applyState(api.call("pair", state, JSONObject().put("child", activeHealthChild)), "Pairing QR ready.")
                    }
                },
                onOpenDnsSettings = { dnsChildTarget = activeHealthChild },
                onOpenHomePreview = {
                    previewPolicyId = null
                    previewChild = activeHealthChild
                },
                onRequestLocalPhonePerm = {
                    localPhoneStatePermission.launch(Manifest.permission.READ_PHONE_STATE)
                },
                onRequestLocalLocationPerm = {
                    if (childParentMode) showChildLocationDisclosure = true
                },
                localLocationTick = childLocationTick,
                onLocalStatusUpdated = { msg ->
                    runOnUiThread { banner = msg }
                    io.execute {
                        runCatching { agentSync() }
                        refreshState(silent = true)
                    }
                },
                onLockThisPhoneNow = { requestLockKidsMode() },
                onRefreshAndSync = { isLocal ->
                    runAsync {
                        if (isLocal) runCatching { agentSync() }
                        applyState(api.read(), if (isLocal) "Synced this phone." else "Refreshed phone status.")
                    }
                },
                onRemoteCommand = { devId, cmd, extraFields ->
                    runAsync {
                        val payload = JSONObject()
                            .put("child", activeHealthChild)
                            .put("device", devId)
                            .put("command", cmd)
                        for (k in extraFields.keys()) payload.put(k, extraFields.get(k))
                        val res = api.call("deviceCommand", state, payload)
                        val isLocal = childParentMode && devId == thisDeviceId
                        if (isLocal) {
                            runCatching { agentSync() }
                            val refreshed = runCatching { api.read() }.getOrDefault(res)
                            val okMsg = when (cmd) {
                                "set_recovery_pin" -> "Updated Parent Unlock PIN on this phone."
                                "lock_kids_mode" -> "Protection enabled on this phone."
                                else -> "Applied on this phone."
                            }
                            applyState(refreshed, okMsg)
                        } else {
                            val okMsg = when (cmd) {
                                "set_recovery_pin" -> "New Parent Unlock PIN saved (applies on phone’s next check-in)."
                                "unlock_parent_mode" -> "15-minute Parent Mode unlock queued for phone."
                                "lock_kids_mode" -> "Lock into Kids Mode queued for phone."
                                "release_kiosk" -> "Kiosk pause queued for phone."
                                "remove_device_owner" -> "Protection removal queued for phone."
                                else -> "Command sent."
                            }
                            applyState(res, okMsg)
                        }
                    }
                },
                onDisconnectDevice = { devId ->
                    runAsync {
                        applyState(api.call("revoke", state, JSONObject().put("device", devId)), "Disconnected phone.")
                    }
                },
            )
        } else if (detailChild != null && state != null && detailChild in childNames) {
            val activeDetailChild = detailChild!!
            val profile = childrenObj?.optJSONObject(activeDetailChild)?.optString("profile").orEmpty()
            val (pillText, pillKind) = childPillStatus(activeDetailChild)
            val policies = remember(state, activeDetailChild) { parseWeeklyPolicies(state, activeDetailChild) }
            val installedMap = remember(state, activeDetailChild) { parseInstalledMapForChild(state, activeDetailChild) }
            val childRule = rulesObj?.optJSONObject(activeDetailChild)
            val playQuarantine = (childRule?.optString("playStoreMode", "quarantine") ?: "quarantine") == "quarantine"
            val dns = childRule?.optString("dns").orEmpty()
            val vpn = childRule?.optString("vpn").orEmpty()
            val dnsDesc = when (dns) {
                "", "family.cloudflare-dns.com" -> "Cloudflare Families (Malware & adult blocked)"
                "security.cloudflare-dns.com" -> "Cloudflare Security (Malware blocked)"
                "one.one.one.one" -> "No DNS content filter"
                else -> "Custom DNS · $dns"
            } + if (vpn.isNotBlank()) " · VPN" else ""

            val siblings = remember(childNames, activeDetailChild) { childNames.filter { it != activeDetailChild } }
            val (sharedTitle, sharedBody) = remember(state, activeDetailChild, siblings) {
                if (siblings.isEmpty()) {
                    "" to ""
                } else {
                    fun childFingerprint(c: String): Triple<String, Set<String>, String> {
                        val pols = parseWeeklyPolicies(state, c)
                        val schedSig = pols.sortedBy { it.name.lowercase() }.joinToString("|") { p ->
                            val winSig = p.windows.joinToString(";") { w ->
                                "${w.days.sorted().joinToString(",")}:${w.start}-${w.end}"
                            }
                            "${p.name.lowercase()}:${p.isDefault}:$winSig"
                        }
                        val defaultApps = (pols.firstOrNull { it.isDefault } ?: pols.firstOrNull())?.apps.orEmpty().toSet()
                        val r = rulesObj?.optJSONObject(c)
                        val safetySig = "${r?.optString("dns").orEmpty()}|${r?.optString("vpn").orEmpty()}|${r?.optString("playStoreMode", "quarantine")}"
                        return Triple(schedSig, defaultApps, safetySig)
                    }
                    val mine = childFingerprint(activeDetailChild)
                    val matching = mutableListOf<String>()
                    val differing = mutableListOf<String>()
                    for (sib in siblings) {
                        val theirs = childFingerprint(sib)
                        val diffs = mutableListOf<String>()
                        if (mine.first != theirs.first) diffs += "schedule"
                        if (mine.second != theirs.second) diffs += "apps"
                        if (mine.third != theirs.third) diffs += "web safety"
                        if (diffs.isEmpty()) matching += sib else differing += "$sib (${diffs.joinToString(", ")})"
                    }
                    if (differing.isEmpty()) {
                        "Shared Family Settings" to "Matches ${matching.joinToString(", ")}. Edits here apply only to $activeDetailChild unless you copy them."
                    } else {
                        "Individual Child Settings" to "Customized for $activeDetailChild · differs from ${differing.joinToString("; ")}."
                    }
                }
            }

            NativeChildDetailScreen(
                child = activeDetailChild,
                profile = profile,
                pillText = pillText,
                pillKind = pillKind,
                is24h = is24h,
                busy = busy,
                canEdit = canEdit,
                policies = policies,
                installedMap = installedMap,
                catalog = catalog,
                playStoreQuarantine = playQuarantine,
                dnsSummary = dnsDesc,
                schoolZone = remember(state, activeDetailChild) { ParentApi.parseSchoolZone(state, activeDetailChild) },
                otherChildren = siblings,
                sharedSummaryTitle = sharedTitle,
                sharedSummaryBody = sharedBody,
                onCopySettingsToSiblings = if (canEdit && siblings.isNotEmpty()) {
                    { targets, incPolicies, incApps, incSafety ->
                        runAsync {
                            val extra = JSONObject()
                                .put("sourceChild", activeDetailChild)
                                .put("targetChildren", JSONArray(targets))
                                .put("includePolicies", incPolicies)
                                .put("includeApps", incApps)
                                .put("includeSafety", incSafety)
                            val res = api.call("copyChildSettings", state, extra)
                            if (childParentMode) runCatching { agentSync() }
                            applyState(res, "Copied $activeDetailChild’s settings to ${targets.joinToString(", ")}.")
                        }
                    }
                } else null,
                onBack = { detailChild = null },
                onOpenPhoneHealth = { phoneHealthChild = activeDetailChild },
                onOpenEditChild = { editChildTarget = activeDetailChild },
                onOpenPolicyEditor = { pol -> editingPolicyTarget = activeDetailChild to pol },
                onTogglePlayStore = { enabled ->
                    runAsync {
                        val changes = JSONObject().put("playStoreMode", if (enabled) "quarantine" else "blocked")
                        val res = api.call("rules", state, JSONObject().put("child", activeDetailChild).put("changes", changes))
                        if (childParentMode) runCatching { agentSync() }
                        applyState(res, if (enabled) "Play Store Auto-Quarantine enabled." else "Play Store blocked in Kids Mode.")
                    }
                },
                onOpenDnsSettings = { dnsChildTarget = activeDetailChild },
                onOpenHomePreview = {
                    previewPolicyId = null
                    previewChild = activeDetailChild
                },
            )
        } else {
            // Kids Overview (Screen 2 Right)
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "Family Phone",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (canEdit) {
                        Button(
                            enabled = !busy && state != null,
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            onClick = { newChildName = ""; showAddChild = true },
                        ) {
                            Text("+ Add Child", maxLines = 1, softWrap = false)
                        }
                    }
                }

                if (childParentMode && thisDeviceId == null && childNames.isNotEmpty() && isOwner) {
                    Surface(
                        color = Color(0xFFE0F2F0),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "This phone isn’t linked yet — tap Pair Phone on a child below to pair it in one tap.",
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF004541),
                        )
                    }
                }

                val overviewAlerts = remember(state) {
                    if (state == null) emptyList() else ParentApi.parseSchoolAlerts(state, activeOnly = true)
                }
                if (overviewAlerts.isNotEmpty()) {
                    overviewAlerts.forEach { alert ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xFFFFFBEB),
                            border = BorderStroke(1.5.dp, Color(0xFFD97706)),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    formatSchoolAlertTitle(alert),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF78350F),
                                )
                                Text(
                                    formatSchoolAlertSubtitle(alert),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF92400E),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        shape = RoundedCornerShape(999.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB45309)),
                                        onClick = {
                                            editingPolicyTarget = null
                                            phoneHealthChild = null
                                            detailChild = null
                                            mapFocusChild = alert.child
                                            selectedTab = ParentNotifications.TAB_MAP
                                        },
                                    ) { Text("Open Live Map", maxLines = 1, softWrap = false) }
                                    if (canEdit) {
                                        OutlinedButton(
                                            enabled = !busy,
                                            shape = RoundedCornerShape(999.dp),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                            border = BorderStroke(1.dp, Color(0xFFD97706)),
                                            onClick = { dismissAlert(alert.id) },
                                        ) { Text("Dismiss", color = Color(0xFF92400E), maxLines = 1, softWrap = false) }
                                    }
                                }
                            }
                        }
                    }
                }

                if (childNames.isEmpty()) {
                    InfoCard(
                        title = "Add your first child",
                        body = if (childParentMode) "Tap + Add Child above to create a starter profile with safe apps and bedtime schedule, then pair this phone in one tap."
                        else "Tap + Add Child above to create a starter profile with safe apps and bedtime schedule.",
                    )
                } else {
                    childNames.forEach { child ->
                        val profile = childrenObj?.optJSONObject(child)?.optString("profile").orEmpty()
                        val childPhones = buildList {
                            phonesObj?.keys()?.forEach { id ->
                                val row = phonesObj.optJSONObject(id) ?: return@forEach
                                if (row.optString("child") == child) add(id to row)
                            }
                        }
                        val dns = rulesObj?.optJSONObject(child)?.optString("dns").orEmpty()
                        val dnsLabel = when (dns) {
                            "", "family.cloudflare-dns.com" -> "Strict DNS"
                            "security.cloudflare-dns.com" -> "Malware DNS"
                            "one.one.one.one" -> "Standard"
                            else -> "Custom DNS"
                        }
                        val (pillText, pillKind) = childPillStatus(child)

                        val policies = parseWeeklyPolicies(state, child)
                        val defaultPol = policies.firstOrNull { it.isDefault } ?: policies.firstOrNull()
                        val bedtimePol = policies.firstOrNull {
                            it.id == "bedtime" || it.name.contains("bedtime", ignoreCase = true)
                        }
                        val bedtimeStart = bedtimePol?.windows?.firstOrNull()?.start
                            ?: rulesObj?.optJSONObject(child)?.optString("end", "20:30").orEmpty().ifBlank { "20:30" }

                        val installedMap = parseInstalledMapForChild(state, child)
                        val approvedApps = resolveVisiblePolicyApps(
                            installedMap = installedMap,
                            catalog = catalog,
                            rawPkgs = defaultPol?.apps.orEmpty(),
                        )

                        val isThisChildDevice = childParentMode && thisDeviceId != null && childPhones.any { it.first == thisDeviceId }
                        val childPending = pendingItems.filter { it.child == child }
                        val childQuarantined = childPending.count { it.kind == "quarantine" }

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        ) {
                            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                // Header Row
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Surface(
                                        modifier = Modifier.size(40.dp),
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                child.take(1).uppercase(),
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "$child · $profile",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (isThisChildDevice) {
                                            Text(
                                                "This phone",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                    ConsoleStatusPill(pillText, pillKind)
                                }

                                // Approved Apps Preview Box with Real App Icons when locally installed
                                Surface(
                                    color = Color(0xFFEFF4F2),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            previewPolicyId = null
                                            previewChild = child
                                        },
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (approvedApps.isNotEmpty()) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                val previewFour = approvedApps.take(4)
                                                previewFour.forEach { (pkg, appName) ->
                                                    Column(
                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                        modifier = Modifier.weight(1f),
                                                    ) {
                                                        AppGlyphIcon(pkg = pkg, label = appName, size = 40.dp)
                                                        Spacer(Modifier.height(4.dp))
                                                        Text(
                                                            appName,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            textAlign = TextAlign.Center,
                                                        )
                                                    }
                                                }
                                                repeat((4 - previewFour.size).coerceAtLeast(0)) {
                                                    Spacer(Modifier.weight(1f))
                                                }
                                            }
                                        }
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                            Text(
                                                "${approvedApps.size} Approved Apps · Preview ›",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                        }
                                    }
                                }

                                // Conditional Quarantine / Request Alert Banner
                                if (childPending.isNotEmpty()) {
                                    Surface(
                                        color = Color(0xFFFEF3C7),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                if (childQuarantined > 0) {
                                                    "$childQuarantined new Play Store download${if (childQuarantined > 1) "s" else ""} waiting"
                                                } else {
                                                    "${childPending.size} request${if (childPending.size > 1) "s" else ""} waiting"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFF78350F),
                                                modifier = Modifier.weight(1f),
                                            )
                                            Button(
                                                shape = RoundedCornerShape(999.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                onClick = { selectedTab = ParentNotifications.TAB_REQUESTS },
                                            ) { Text("Review", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false) }
                                        }
                                    }
                                }

                                // 2 Side-by-Side Quick Tiles
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Surface(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color(0xFFFAFCFB),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text("Bedtime", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(
                                                formatPolicyClockUi(bedtimeStart, is24h),
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                        }
                                    }
                                    Surface(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color(0xFFFAFCFB),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text("Web Safety", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(
                                                dnsLabel,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                        }
                                    }
                                }

                                // 2 Clean Bottom Buttons
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    OutlinedButton(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                        onClick = { detailChild = child },
                                    ) { Text("Policies & Apps", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                                    if (childPhones.isEmpty()) {
                                        Button(
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                            onClick = { phoneHealthChild = child },
                                        ) { Text("Pair Phone", maxLines = 1, softWrap = false) }
                                    } else {
                                        OutlinedButton(
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                            onClick = { phoneHealthChild = child },
                                        ) { Text("Phone Health", maxLines = 1, softWrap = false) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Native Home Screen Preview Dialog with Policy Switcher Chips
        previewChild?.let { targetChild ->
            val policies = parseWeeklyPolicies(state, targetChild)
            val chosenPol = policies.firstOrNull { it.id == previewPolicyId }
                ?: policies.firstOrNull { it.isDefault }
                ?: policies.firstOrNull()
            val installedMap = parseInstalledMapForChild(state, targetChild)
            val apps = resolveVisiblePolicyApps(
                installedMap = installedMap,
                catalog = catalog,
                rawPkgs = chosenPol?.apps.orEmpty(),
            )

            AlertDialog(
                onDismissRequest = { previewChild = null },
                title = { Text("$targetChild’s Home Screen") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (policies.size > 1) {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                policies.forEach { p ->
                                    val selected = p.id == chosenPol?.id
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (selected) MaterialTheme.colorScheme.primary else Color(0xFFEFF4F2),
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        ),
                                        modifier = Modifier.clickable { previewPolicyId = p.id },
                                    ) {
                                        Text(
                                            p.name,
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            "${chosenPol?.name ?: "Everyday"} · ${apps.size} visible apps",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        apps.chunked(3).forEach { rowApps ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowApps.forEach { (pkg, title) ->
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        AppGlyphIcon(pkg = pkg, label = title, size = 38.dp)
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            title,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                                repeat(3 - rowApps.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                },
                confirmButton = {
                    if (canEdit && chosenPol != null) {
                        Button(onClick = {
                            val targetPol = chosenPol
                            previewChild = null
                            detailChild = targetChild
                            editingPolicyTarget = targetChild to targetPol
                        }) { Text("Edit Policy", maxLines = 1, softWrap = false) }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { previewChild = null }) { Text("Close") }
                },
            )
        }

        // Native Edit Child Dialog
        editChildTarget?.let { targetChild ->
            val card = state?.optJSONObject("familyCards")?.optJSONObject("child:$targetChild")
            val curProfile = childrenObj?.optJSONObject(targetChild)?.optString("profile", "Older Kids") ?: "Older Kids"
            NativeEditChildDialog(
                child = targetChild,
                initialProfile = curProfile,
                profiles = profilesList,
                initialNumber = card.cleanStr("number"),
                initialEmail = card.cleanStr("email"),
                initialAddress = card.cleanStr("address"),
                isOwner = isOwner,
                busy = busy,
                onDismiss = { editChildTarget = null },
                onSave = { newName, nextProfile, num, mail, addr ->
                    editChildTarget = null
                    runAsync {
                        val extra = JSONObject()
                            .put("child", targetChild)
                            .put("name", newName)
                            .put("profile", nextProfile)
                            .put("number", num)
                            .put("email", mail)
                            .put("address", addr)
                        val res = api.call("editChild", state, extra)
                        runOnUiThread {
                            if (detailChild == targetChild) detailChild = newName
                        }
                        applyState(res, "Updated $newName.")
                    }
                },
                onDeleteChild = {
                    editChildTarget = null
                    runAsync {
                        val res = api.call("deleteChild", state, JSONObject().put("child", targetChild))
                        runOnUiThread {
                            if (detailChild == targetChild) detailChild = null
                        }
                        applyState(res, "Removed $targetChild.")
                    }
                },
            )
        }

        // Native Web & DNS Safety Dialog
        dnsChildTarget?.let { targetChild ->
            val childRule = rulesObj?.optJSONObject(targetChild)
            val overrides = childrenObj?.optJSONObject(targetChild)?.optJSONObject("overrides")
            NativeDnsSafetyDialog(
                child = targetChild,
                currentDns = childRule?.optString("dns").orEmpty(),
                hasOverride = overrides?.has("dns") == true,
                currentVpn = childRule?.optString("vpn").orEmpty(),
                busy = busy,
                onDismiss = { dnsChildTarget = null },
                onSave = { inherit, dns, vpn ->
                    dnsChildTarget = null
                    runAsync {
                        val extra = JSONObject().put("child", targetChild)
                        if (inherit) {
                            extra.put("inherit", true)
                        } else {
                            extra.put("dns", dns).put("vpn", vpn)
                        }
                        val res = api.call("network", state, extra)
                        if (childParentMode) {
                            runCatching { agentSync() }
                            val pol = runCatching { agentPolicy() }.getOrNull()
                            val nextDns = pol?.optString("dns").orEmpty()
                            if (owner()) {
                                runCatching {
                                    NetworkPolicy(this@ParentConsoleActivity).updateOrApply(
                                        nextDns,
                                        pol?.optString("vpn").orEmpty(),
                                    )
                                }
                                runCatching { agentSync() }
                            }
                        }
                        applyState(res, "Updated Web Safety for $targetChild.")
                    }
                },
            )
        }

        if (promptPinBeforeLock) {
            var pin1 by remember { mutableStateOf("") }
            var pin2 by remember { mutableStateOf("") }
            val pinValid = agentValidRecovery(pin1, false) && pin1 == pin2
            val saveAndLock = {
                if (!busy && pinValid) {
                    val chosen = pin1
                    promptPinBeforeLock = false
                    runAsync {
                        check(agentSaveRecoverySecret(chosen, false)) { "Could not save offline PIN. Please try again." }
                        runOnUiThread { exitChildParentMode(lockNow = true) }
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { promptPinBeforeLock = false },
                title = { Text("Set Offline Backup PIN") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Before locking Kids Mode, save a 4–16 digit backup PIN so you can always unlock this phone offline (even without Wi-Fi or cell service).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = pin1,
                            onValueChange = { pin1 = it },
                            label = { Text("Backup PIN (4–16 digits)") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.NumberPassword,
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Next,
                            ),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = pin2,
                            onValueChange = { pin2 = it },
                            label = { Text("Confirm backup PIN") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.NumberPassword,
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { saveAndLock() }),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    Button(enabled = !busy && pinValid, onClick = saveAndLock) {
                        Text("Save & Lock", maxLines = 1, softWrap = false)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { promptPinBeforeLock = false }) { Text("Cancel") }
                },
            )
        }

        replaceTargetChild?.let { targetChild ->
            AlertDialog(
                onDismissRequest = { replaceTargetChild = null },
                title = { Text("Replace pairing on this phone?") },
                text = {
                    Text("This phone is already paired. Continuing switches this phone to $targetChild and replaces its current pairing.")
                },
                confirmButton = {
                    Button(
                        enabled = !busy && state != null,
                        onClick = {
                            replaceTargetChild = null
                            if (state != null) pairThisPhone(state, targetChild)
                        },
                    ) { Text("Pair This Phone", maxLines = 1, softWrap = false) }
                },
                dismissButton = {
                    TextButton(onClick = { replaceTargetChild = null }) { Text("Cancel") }
                },
            )
        }

        if (showAddChild) {
            var newChildCopyFrom by remember(childNames) { mutableStateOf(childNames.firstOrNull().orEmpty()) }
            val submitChild: () -> Unit = {
                val name = newChildName.trim()
                if (!busy && name.isNotBlank()) {
                    showAddChild = false
                    val copySrc = newChildCopyFrom
                    runAsync {
                        val payload = JSONObject().put("name", name).put("profile", newChildProfile)
                        if (copySrc.isNotBlank()) payload.put("copyFrom", copySrc)
                        applyState(
                            api.call("child", state, payload),
                            if (copySrc.isNotBlank()) "Added $name with $copySrc’s settings." else "Added $name.",
                        )
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { showAddChild = false },
                title = { Text("Add Child") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = newChildName,
                            onValueChange = { newChildName = it },
                            label = { Text("Child’s first name") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { submitChild() }),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (childNames.isNotEmpty()) {
                            Text("Settings Template", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                childNames.forEach { sib ->
                                    val selected = newChildCopyFrom == sib
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (selected) MaterialTheme.colorScheme.primary else Color(0xFFEFF4F2),
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        ),
                                        modifier = Modifier.clickable { newChildCopyFrom = sib },
                                    ) {
                                        Text(
                                            "Copy $sib",
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                                val ageSelected = newChildCopyFrom.isBlank()
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (ageSelected) MaterialTheme.colorScheme.primary else Color(0xFFEFF4F2),
                                    border = BorderStroke(
                                        1.dp,
                                        if (ageSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    ),
                                    modifier = Modifier.clickable { newChildCopyFrom = "" },
                                ) {
                                    Text(
                                        "Age Preset",
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (ageSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                        if (newChildCopyFrom.isNotBlank()) {
                            Text(
                                "Copies $newChildCopyFrom’s schedule, approved apps, and web safety — you can still customize ${newChildName.trim().ifBlank { "this child" }} individually anytime.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text("Starting Profile", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                profilesList.forEach { p ->
                                    val selected = newChildProfile == p
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (selected) MaterialTheme.colorScheme.primary else Color(0xFFEFF4F2),
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { newChildProfile = p },
                                    ) {
                                        Text(
                                            p,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !busy && newChildName.isNotBlank(),
                        onClick = submitChild,
                    ) { Text("Add Child", maxLines = 1, softWrap = false) }
                },
                dismissButton = {
                    TextButton(onClick = { showAddChild = false }) { Text("Cancel") }
                },
            )
        }
    }

    @Composable
    private fun SettingsTab(state: JSONObject?) {
        val plan = state?.optJSONObject("plan")
        val available = state?.optBoolean("available", false) == true
        val isOwner = state?.optString("role", "owner") == "owner"
        val kind = plan?.optString("kind", "trial") ?: "trial"
        val interval = plan?.optString("interval", "trial") ?: "trial"
        val end = plan?.optLong("end", 0L) ?: 0L
        val renew = plan?.optBoolean("renew", false) == true
        val hostAct = this@ParentConsoleActivity
        val user = state.cleanStr("user").ifBlank { ParentPrefs.user(hostAct).orEmpty() }
        val email = state.cleanStr("accountEmail")
        val phone = state.cleanStr("accountPhone")
        val membersArr = state?.optJSONArray("members")
        val membersCount = membersArr?.length() ?: 1
        val country = state.cleanStr("contactCountry").ifBlank { "US" }
        val countryDisplay = java.util.Locale("", country).displayCountry.ifBlank { country }
        val rawTz = state.cleanStr("timezone")
        val tzShort = rawTz.substringAfterLast('/').replace('_', ' ').ifBlank { "Local time" }
        val is24h = state.cleanStr("timeFormat", "12h") == "24h"
        val fmt = if (is24h) "24-hour" else "12-hour"

        val ownCard = state?.optJSONObject("familyCards")?.optJSONObject("parent:$user")
        val ownName = ownCard.cleanStr("name")
        val ownNumber = ownCard.cleanStr("number")
        val ownEmail = ownCard.cleanStr("email").ifBlank { email }
        val planOwner = state.cleanStr("planOwner").ifBlank { user }
        val memberDetailsArr = state?.optJSONArray("memberDetails")

        var showEmailDialog by remember { mutableStateOf(false) }
        var showGuardiansDialog by remember { mutableStateOf(false) }
        var showMyContactDialog by remember { mutableStateOf(false) }
        var showPrefsDialog by remember { mutableStateOf(false) }

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

            // Group 1: Account & Sign-In
            Text("Account & Sign-In", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showEmailDialog = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Sign-In & Recovery", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                listOf(user, email, formatDisplayPhone(phone)).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Add email & mobile phone" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text("Edit ›", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Web Portal Link", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text("familyphone.app", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            onClick = {
                                val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).apply {
                                    putExtra("sms_body", "Family Phone web console: https://familyphone.app/")
                                }
                                runCatching { startActivity(smsIntent) }.onFailure {
                                    banner = "Web portal link: https://familyphone.app/"
                                }
                            },
                        ) { Text("Text Link", maxLines = 1, softWrap = false) }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Session", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text("Signed in as $user", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            onClick = {
                                ParentNotifications.cancelPolling(this@ParentConsoleActivity)
                                io.execute { api.logout() }
                                runOnUiThread {
                                    signedIn = false
                                    stateJson = null
                                    banner = "Signed out."
                                }
                            },
                        ) { Text("Sign Out", maxLines = 1, softWrap = false) }
                    }
                    if (!childParentMode) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        TextButton(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            onClick = {
                                ParentPrefs.setRole(this@ParentConsoleActivity, "child")
                                setChildHomeEnabled(this@ParentConsoleActivity, true)
                                startActivity(Intent().setClassName(packageName, "org.kidsphone.agent.Main"))
                                finish()
                            },
                        ) { Text("Switch this phone to Child Mode", maxLines = 1, softWrap = false) }
                    }
                }
            }

            // Group 2: Family & Guardians (100% Native — NO WebView punt!)
            Text("Family & Guardians", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showGuardiansDialog = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Parents & Co-Parents", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                "$membersCount guardian${if (membersCount == 1) "" else "s"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(
                                if (isOwner) "+ Invite" else "View ›",
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showMyContactDialog = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Your Parent Contact", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                listOf(ownName, formatDisplayPhone(ownNumber), ownEmail).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Add name, phone & email for child’s contacts" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text("Edit ›", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showPrefsDialog = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Household Preferences", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                "$countryDisplay · $tzShort · $fmt",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text("Edit ›", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Group 3: Subscription
            Text("Subscription", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val showLicensedSummary = !isOwner || (childParentMode && available && kind != "trial")
            if (showLicensedSummary) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "Family Plan · Unlimited Phones",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            val licPill = when {
                                !available -> "Ended"
                                kind == "trial" -> "Free Trial"
                                else -> "Licensed"
                            }
                            ConsoleStatusPill(licPill, if (available) "ok" else "muted")
                        }
                        Text(
                            when {
                                !available -> "This family plan has ended."
                                kind == "trial" -> formatPlanHeadline(kind, interval, end, renew, available)
                                else -> "Licensed household plan · Active for all family phones."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Surface(
                            color = Color(0xFFEFF4F2),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    "Licensed account: $planOwner",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    "Handle subscription and payment settings through $planOwner.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (isOwner && plan?.optString("source") == "google_play") {
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                onClick = {
                                    val url = "https://play.google.com/store/account/subscriptions?sku=$PLAY_SUBSCRIPTION_PRODUCT_ID&package=app.familyphone"
                                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                },
                            ) { Text("Manage in Google Play", maxLines = 1, softWrap = false) }
                        }
                    }
                }
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "Family Plan · Unlimited Phones",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            ConsoleStatusPill(if (!available) "Ended" else if (kind == "trial") "Free Trial" else "Licensed", if (available) "ok" else "muted")
                        }
                        Text(
                            if (plan == null) "Loading plan status…"
                            else formatPlanHeadline(kind, interval, end, renew, available),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        val isGooglePlayActive = available && kind != "trial" && plan?.optString("source") == "google_play"
                        if (billingStatus.isNotBlank()) {
                            Text(billingStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                        }
                        val triggerSubscribe: (String) -> Unit = { basePlanId ->
                            if (billingReady) {
                                billing.launchSubscription(this@ParentConsoleActivity, basePlanId)
                            } else {
                                billing.connect { ready, msg ->
                                    runOnUiThread {
                                        billingReady = ready
                                        billingStatus = msg
                                        if (ready) {
                                            billing.launchSubscription(this@ParentConsoleActivity, basePlanId)
                                        } else {
                                            runCatching {
                                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://familyphone.app/")))
                                            }.onFailure {
                                                banner = "Sign into Google Play on your parent phone or visit familyphone.app to subscribe."
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (isGooglePlayActive) {
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                onClick = {
                                    val url = "https://play.google.com/store/account/subscriptions?sku=$PLAY_SUBSCRIPTION_PRODUCT_ID&package=app.familyphone"
                                    runCatching {
                                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    }.onFailure {
                                        banner = "Open Google Play → Payments & subscriptions to manage your plan."
                                    }
                                },
                            ) { Text("Manage in Google Play", maxLines = 1, softWrap = false) }
                        } else {
                            Button(
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                onClick = { triggerSubscribe(PLAY_BASE_PLAN_MONTHLY) },
                            ) { Text("Subscribe Monthly · \$2.99/mo", maxLines = 1, softWrap = false) }
                            OutlinedButton(
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                onClick = { triggerSubscribe(PLAY_BASE_PLAN_ANNUAL) },
                            ) { Text("Subscribe Annual · \$19.99/yr (Save 44%)", maxLines = 1, softWrap = false) }
                        }
                        OutlinedButton(
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            onClick = {
                                if (billingReady) {
                                    billing.restorePurchases(userInitiated = true)
                                } else {
                                    billing.connect { ready, msg ->
                                        runOnUiThread {
                                            billingReady = ready
                                            billingStatus = msg
                                            if (ready) {
                                                billing.restorePurchases(userInitiated = true)
                                            }
                                        }
                                    }
                                }
                                runAsync {
                                    val refreshed = api.read()
                                    val rk = refreshed.optJSONObject("plan")?.optString("kind")
                                    val ok = if (refreshed.optBoolean("available") && rk != "trial") {
                                        "Restored active Family Plan subscription."
                                    } else if (!billingReady) {
                                        "Checked account subscription status (sign into Google Play to restore Play Store purchases)."
                                    } else ""
                                    applyState(refreshed, ok)
                                }
                            },
                        ) { Text("Restore Purchase", maxLines = 1, softWrap = false) }
                        Text(
                            "14-day free trial for new subscribers, then \$2.99/month or \$19.99/year. Auto-renews until canceled in Google Play; access continues through the end of your billing period. Refunds follow Google Play's refund policy.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        // Native Sign-In & Recovery (Email + Phone) Dialog
        if (showEmailDialog) {
            var nextEmail by remember { mutableStateOf(email) }
            var nextPhone by remember { mutableStateOf(phone) }
            val canSaveContact = nextEmail.trim().let { it.isEmpty() || it.contains('@') } &&
                nextPhone.trim().let { it.isEmpty() || it.count(Char::isDigit) >= 7 } &&
                (nextEmail.trim().isNotBlank() || nextPhone.trim().isNotBlank())
            val saveContactInfo: () -> Unit = {
                if (!busy && canSaveContact) {
                    showEmailDialog = false
                    runAsync {
                        val payload = JSONObject()
                            .put("email", nextEmail.trim())
                            .put("phone", nextPhone.trim())
                        applyState(api.call("setAccountContact", state, payload), "Saved sign-in & recovery contact.")
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { showEmailDialog = false },
                title = { Text("Sign-In & Recovery") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Sign in with your email, mobile number, or username. Email is also used for 15-minute passphrase reset links.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedTextField(
                            value = nextEmail,
                            onValueChange = { nextEmail = it },
                            label = { Text("Email address") },
                            placeholder = { Text("parent@example.com") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = nextPhone,
                            onValueChange = { nextPhone = it },
                            label = { Text("Mobile phone") },
                            placeholder = { Text("+1 206-555-0142") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { saveContactInfo() }),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    Button(enabled = !busy && canSaveContact, onClick = saveContactInfo) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = { showEmailDialog = false }) { Text("Cancel") }
                },
            )
        }

        // Native Parents & Co-Parents Dialog (Email & Phone Invites — no username expected!)
        if (showGuardiansDialog) {
            var inviteEmail by remember { mutableStateOf("") }
            var invitePhone by remember { mutableStateOf("") }
            var inviteFullName by remember { mutableStateOf("") }
            var inviteRole by remember { mutableStateOf("parent") }
            val canSendInvite = inviteEmail.trim().contains('@') || invitePhone.trim().count(Char::isDigit) >= 7
            val sendInvite: () -> Unit = {
                if (!busy && canSendInvite) {
                    val em = inviteEmail.trim()
                    val ph = invitePhone.trim()
                    val fn = inviteFullName.trim()
                    inviteEmail = ""
                    invitePhone = ""
                    inviteFullName = ""
                    runAsync {
                        val payload = JSONObject()
                            .put("email", em)
                            .put("phone", ph)
                            .put("fullName", fn)
                            .put("role", inviteRole)
                        val targetLabel = fn.ifBlank { em.ifBlank { ph } }
                        val res = api.call("invite", state, payload)
                        applyState(res, "Invitation ready for $targetLabel.")
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { showGuardiansDialog = false },
                title = { Text("Parents & Co-Parents") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val detailCount = memberDetailsArr?.length() ?: 0
                        if (detailCount > 0 && memberDetailsArr != null) {
                            for (i in 0 until detailCount) {
                                val d = memberDetailsArr.optJSONObject(i) ?: continue
                                val mKey = d.cleanStr("name")
                                val mRole = d.cleanStr("role")
                                val pending = !d.isNull("expiresAt") && d.optLong("expiresAt", 0L) > 0L
                                val displayLabel = d.cleanStr("fullName").ifBlank { mKey }
                                val contactLine = listOf(
                                    mRole + if (pending) " · invite pending" else "",
                                    d.cleanStr("email"),
                                    formatDisplayPhone(d.cleanStr("phone")),
                                ).filter { it.isNotBlank() }.joinToString(" · ")
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(displayLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            contactLine,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (isOwner && mRole != "owner") {
                                        TextButton(
                                            enabled = !busy,
                                            onClick = {
                                                runAsync {
                                                    applyState(api.call("remove", state, JSONObject().put("name", mKey)), "Removed $displayLabel.")
                                                }
                                            },
                                        ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                        } else if (membersArr != null) {
                            for (i in 0 until membersArr.length()) {
                                val row = membersArr.optJSONArray(i) ?: continue
                                val mName = row.optString(0)
                                val mRole = row.optString(1)
                                val pending = !row.isNull(2) && row.optLong(2, 0L) > 0L
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(mName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "$mRole${if (pending) " · invite pending" else ""}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (isOwner && mRole != "owner") {
                                        TextButton(
                                            enabled = !busy,
                                            onClick = {
                                                runAsync {
                                                    applyState(api.call("remove", state, JSONObject().put("name", mName)), "Removed $mName.")
                                                }
                                            },
                                        ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                        }
                        if (isOwner) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                            Text("Invite Co-Parent", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Invite by email and/or phone — they don’t need an existing Family Phone account.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = inviteEmail,
                                onValueChange = { inviteEmail = it },
                                label = { Text("Email address") },
                                placeholder = { Text("parent@example.com") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = invitePhone,
                                onValueChange = { invitePhone = it },
                                label = { Text("Mobile phone") },
                                placeholder = { Text("+1 206-555-0142") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = inviteFullName,
                                onValueChange = { inviteFullName = it },
                                label = { Text("Name (optional)") },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { sendInvite() }),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = inviteRole == "parent",
                                    onClick = { inviteRole = "parent" },
                                    label = { Text("Co-Parent", maxLines = 1, softWrap = false) },
                                )
                                FilterChip(
                                    selected = inviteRole == "viewer",
                                    onClick = { inviteRole = "viewer" },
                                    label = { Text("Viewer", maxLines = 1, softWrap = false) },
                                )
                            }
                            Button(
                                enabled = !busy && canSendInvite,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = sendInvite,
                            ) { Text("Send / Create Invite Link", maxLines = 1, softWrap = false) }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showGuardiansDialog = false }) { Text("Done") }
                },
            )
        }

        // One-Use Invitation Link & Code Result Dialog
        pendingInviteCode?.let { code ->
            val inviteLink = "https://familyphone.app/?invite=$code"
            AlertDialog(
                onDismissRequest = { pendingInviteCode = null },
                title = { Text("Co-Parent Invite Ready") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            if (pendingInviteEmail.isNotBlank()) {
                                "Share this 24-hour invite link (also emailed if mail delivery is enabled). They can create their login with their email or phone:"
                            } else {
                                "Text or copy this 24-hour invite link — they can join straight from their phone or browser:"
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    inviteLink,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    "Code: $code",
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$pendingInvitePhone")).apply {
                                    putExtra("sms_body", "Join our Family Phone household: $inviteLink (code: $code)")
                                }
                                runCatching { startActivity(smsIntent) }.onFailure {
                                    val cb = getSystemService(ClipboardManager::class.java)
                                    cb?.setPrimaryClip(ClipData.newPlainText("Family Phone Invite", inviteLink))
                                    banner = "Invite link copied."
                                }
                            },
                        ) { Text("Text Invite Link", maxLines = 1, softWrap = false) }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        val cb = getSystemService(ClipboardManager::class.java)
                        cb?.setPrimaryClip(ClipData.newPlainText("Family Phone Invite", inviteLink))
                        pendingInviteCode = null
                        banner = "Invitation link copied."
                    }) { Text("Copy Invite Link", maxLines = 1, softWrap = false) }
                },
                dismissButton = {
                    TextButton(onClick = { pendingInviteCode = null }) { Text("Done") }
                },
            )
        }

        // Native Your Parent Contact Dialog (Name + Phone + Email)
        if (showMyContactDialog) {
            var pName by remember { mutableStateOf(ownName) }
            var pNum by remember { mutableStateOf(ownNumber) }
            var pEmail by remember { mutableStateOf(ownEmail) }
            val emailValid = pEmail.trim().let { it.isEmpty() || it.contains('@') }
            val saveContact: () -> Unit = {
                if (!busy && pName.trim().isNotBlank() && emailValid) {
                    showMyContactDialog = false
                    runAsync {
                        val extra = JSONObject()
                            .put("parent", user)
                            .put("name", pName.trim())
                            .put("number", pNum.trim())
                            .put("email", pEmail.trim())
                        applyState(api.call("parentContact", state, extra), "Saved parent contact.")
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { showMyContactDialog = false },
                title = { Text("Your Parent Contact") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Synced automatically to your child’s phone contacts.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = pName,
                            onValueChange = { pName = it },
                            label = { Text("Your name") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = pNum,
                            onValueChange = { pNum = it },
                            label = { Text("Phone (+1 206-555-0142)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = pEmail,
                            onValueChange = { pEmail = it },
                            label = { Text("Email address") },
                            placeholder = { Text("parent@example.com") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { saveContact() }),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    Button(enabled = !busy && pName.trim().isNotBlank() && emailValid, onClick = saveContact) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = { showMyContactDialog = false }) { Text("Cancel") }
                },
            )
        }

        // Native Household Preferences Dialog (Country, Time Zone & 12h/24h Clock)
        if (showPrefsDialog) {
            val countries = listOf("US", "CA", "GB", "AU", "NZ", "IE", "DE", "FR")
            val zones = listOf(
                "America/Los_Angeles" to "Pacific",
                "America/Denver" to "Mountain",
                "America/Phoenix" to "Arizona",
                "America/Chicago" to "Central",
                "America/New_York" to "Eastern",
                "America/Anchorage" to "Alaska",
                "Pacific/Honolulu" to "Hawaii",
                "Europe/London" to "London",
            )
            var selCountry by remember { mutableStateOf(country) }
            var selTz by remember {
                mutableStateOf(rawTz.ifBlank { java.util.TimeZone.getDefault().id })
            }
            var selFmt by remember { mutableStateOf(if (is24h) "24h" else "12h") }

            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            AlertDialog(
                onDismissRequest = { showPrefsDialog = false },
                title = { Text("Household Preferences") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Clock Display", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("12h" to "12-hour · 8:30 PM", "24h" to "24-hour · 20:30").forEach { (key, lbl) ->
                                val selected = selFmt == key
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primary else Color(0xFFEFF4F2),
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { selFmt = key },
                                ) {
                                    Text(
                                        lbl,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 9.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                        Text("Home Country", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        androidx.compose.foundation.layout.FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            countries.forEach { c ->
                                val selected = selCountry == c
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primary else Color(0xFFEFF4F2),
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    ),
                                    modifier = Modifier.clickable { selCountry = c },
                                ) {
                                    Text(
                                        c,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                        Text("Time Zone", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        androidx.compose.foundation.layout.FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            zones.forEach { (id, lbl) ->
                                val selected = selTz == id
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primary else Color(0xFFEFF4F2),
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    ),
                                    modifier = Modifier.clickable { selTz = id },
                                ) {
                                    Text(
                                        lbl,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !busy,
                        onClick = {
                            showPrefsDialog = false
                            runAsync {
                                val extra = JSONObject()
                                    .put("country", selCountry)
                                    .put("timezone", selTz)
                                    .put("timeFormat", selFmt)
                                val res = api.call("preferences", state, extra)
                                if (childParentMode) runCatching { agentSync() }
                                applyState(res, "Saved household preferences.")
                            }
                        },
                    ) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = { showPrefsDialog = false }) { Text("Cancel") }
                },
            )
        }
    }

    @Composable
    private fun InfoCard(title: String, body: String) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    private fun decodeDataUriBitmap(uri: String): Bitmap? {
        if (!uri.startsWith("data:image/png;base64,")) return null
        return runCatching {
            val raw = Base64.decode(uri.substringAfter(","), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(raw, 0, raw.size)
        }.getOrNull()
    }
}

private fun formatDisplayPhone(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val digits = trimmed.filter(Char::isDigit)
    return when {
        trimmed.startsWith("+1") && digits.length == 11 -> {
            val area = digits.substring(1, 4)
            val pre = digits.substring(4, 7)
            val line = digits.substring(7, 11)
            "($area) $pre-$line"
        }
        !trimmed.startsWith("+") && digits.length == 10 -> {
            "(${digits.substring(0, 3)}) ${digits.substring(3, 6)}-${digits.substring(6, 10)}"
        }
        else -> trimmed
    }
}

@Composable
private fun AuthScreen(
    busy: Boolean,
    banner: String,
    isChildPhone: Boolean = false,
    isChildPaired: Boolean = false,
    defaultToSignIn: Boolean = true,
    onLogin: (String, String) -> Unit,
    onRegister: (String, String, String, String) -> Unit,
    onJoin: (String, String, String) -> Unit,
    onForgot: (String) -> Unit,
    onSwitchToChild: () -> Unit,
) {
    var username by remember { mutableStateOf("") }
    var phrase by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var inviteCode by remember { mutableStateOf("") }
    var joinMode by remember { mutableStateOf(false) }
    var createAccount by remember(isChildPhone, defaultToSignIn) {
        mutableStateOf(!isChildPhone && !defaultToSignIn)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(22.dp)) {
                if (!isChildPhone) {
                    Surface(
                        color = Color(0xFFEFF4F2),
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf(false to "Sign In", true to "14-Day Free Trial").forEach { (isTrial, tabLabel) ->
                                val selected = createAccount == isTrial
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) Color.White else Color.Transparent,
                                    shadowElevation = if (selected) 1.dp else 0.dp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { createAccount = isTrial },
                                ) {
                                    Text(
                                        tabLabel,
                                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
                Text(
                    if (isChildPhone) "Sign in as a parent" else if (createAccount) "Set up your family" else "Welcome back",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    if (isChildPhone) {
                        if (isChildPaired) {
                            "Sign in to manage policies, schedules, and Phone Health — or tap Offline Setup above."
                        } else {
                            "Sign in with your parent account to pair this phone in one tap — no QR code needed."
                        }
                    } else if (createAccount) {
                        "14 days free · No card required · Unlimited kids phones."
                    } else {
                        "Manage your family’s phones, schedules, and requests."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (banner.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Surface(color = Color(0xFFFEF3C7), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(banner, modifier = Modifier.padding(12.dp), color = Color(0xFF78350F), style = MaterialTheme.typography.bodySmall)
                    }
                }
                val isRegistering = !isChildPhone && createAccount
                val isJoining = !isRegistering && joinMode
                val submitLogin: () -> Unit = {
                    if (!busy && username.trim().length >= 3 && phrase.length >= 8) onLogin(username, phrase)
                }
                val submitRegister: () -> Unit = {
                    if (!busy && username.trim().length >= 3 && phrase.length >= 8) onRegister(username, phrase, email, phone)
                }
                val submitJoin: () -> Unit = {
                    if (!busy && username.trim().length >= 3 && phrase.length >= 8 && inviteCode.trim().length >= 6) {
                        onJoin(username, phrase, inviteCode)
                    }
                }
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = {
                        Text(
                            when {
                                isRegistering -> "Email, mobile number, or username"
                                isJoining -> "Your email or mobile number"
                                else -> "Email, mobile number, or username"
                            },
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = phrase,
                    onValueChange = { phrase = it },
                    label = { Text(if (isJoining) "Create or enter passphrase (8+ chars)" else "Passphrase (8+ characters)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = if (isRegistering || isJoining) ImeAction.Next else ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (!isRegistering && !isJoining) submitLogin() },
                    ),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isJoining) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = inviteCode,
                        onValueChange = { inviteCode = it },
                        label = { Text("Invitation code") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitJoin() }),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        enabled = !busy && username.trim().length >= 3 && phrase.length >= 8 && inviteCode.trim().length >= 6,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        onClick = submitJoin,
                    ) { Text("Join Family Household", maxLines = 1, softWrap = false) }
                    TextButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { joinMode = false },
                    ) { Text("Back to Sign In", maxLines = 1, softWrap = false) }
                } else if (isRegistering) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("Recovery email (optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { phone = it },
                        label = { Text("Mobile number (optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitRegister() }),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        enabled = !busy && username.trim().length >= 3 && phrase.length >= 8,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        onClick = submitRegister,
                    ) { Text("Start 14-Day Free Trial", maxLines = 1, softWrap = false) }
                } else {
                    Spacer(Modifier.height(16.dp))
                    Button(
                        enabled = !busy && username.trim().length >= 3 && phrase.length >= 8,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        onClick = submitLogin,
                    ) { Text("Sign In", maxLines = 1, softWrap = false) }
                    TextButton(
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { joinMode = true },
                    ) { Text("Have a co-parent invite code? Join family", maxLines = 1, softWrap = false) }
                    TextButton(
                        enabled = !busy && username.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onForgot(username) },
                    ) { Text("Forgot passphrase? Email reset link", maxLines = 1, softWrap = false) }
                }
            }
        }
        if (!isChildPhone) {
            Spacer(Modifier.height(8.dp))
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextButton(onClick = onSwitchToChild) {
                    Text("Set up as a Child’s phone instead", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

private fun JSONObject?.cleanStr(key: String, default: String = ""): String {
    if (this == null || isNull(key)) return default
    val raw = optString(key, default)
    return if (raw == "null") default else raw
}
