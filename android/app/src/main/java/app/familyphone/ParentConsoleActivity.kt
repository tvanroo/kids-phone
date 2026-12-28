package app.familyphone

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import android.graphics.BitmapFactory
import org.kidsphone.agent.KioskSupervisor
import org.kidsphone.agent.active
import org.kidsphone.agent.ensureKioskEnabled
import org.kidsphone.agent.owner
import org.kidsphone.agent.pairingCode
import org.kidsphone.agent.prefs as agentPrefs
import org.kidsphone.agent.session as agentSession
import org.kidsphone.agent.sync as agentSync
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
    private var showEmbeddedConsole by mutableStateOf(false)
    private var billingStatus by mutableStateOf("Checking Google Play billing…")
    private var billingReady by mutableStateOf(false)
    private var nowSec by mutableLongStateOf(System.currentTimeMillis() / 1000L)

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* optional grant */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (childParentMode) {
            window.protectFamilyScreen()
            if (!isChildParentSessionActive()) {
                exitChildParentMode(lockNow = false)
                return
            }
        }
        api = ParentApi(this)
        signedIn = ParentPrefs.session(this) != null
        selectedTab = intent.getIntExtra(ParentNotifications.EXTRA_TAB, 0).coerceIn(0, 2)
        ParentNotifications.ensureChannel(this)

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
                                    onThisPhone = {
                                        startActivity(
                                            Intent().setClassName(packageName, "org.kidsphone.agent.Main")
                                                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                                .putExtra(EXTRA_DEVICE_CONTROLS, true),
                                        )
                                    },
                                    onLockKidsMode = { exitChildParentMode(lockNow = true) },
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
                                    defaultToSignIn = ParentPrefs.user(this@ParentConsoleActivity) != null,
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
                                if (!busy) refreshState(silent = true)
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
        if (childParentMode && !isChildParentSessionActive()) {
            exitChildParentMode(lockNow = false)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val tab = intent.getIntExtra(ParentNotifications.EXTRA_TAB, -1)
        if (tab in 0..2) selectedTab = tab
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

    private fun clearChildParentCredentials() {
        ParentNotifications.cancelPolling(this)
        ParentPrefs.clearSession(this)
        runCatching {
            val cookieMgr = CookieManager.getInstance()
            cookieMgr.removeAllCookies(null)
            cookieMgr.flush()
        }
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
        onThisPhone: () -> Unit,
        onLockKidsMode: () -> Unit,
    ) {
        val mins = remainingSec / 60L
        val secs = remainingSec % 60L
        Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Parent Mode",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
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
                OutlinedButton(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    onClick = onThisPhone,
                ) { Text("This phone", maxLines = 1, softWrap = false) }
                Button(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    onClick = onLockKidsMode,
                ) { Text("Kids Mode", maxLines = 1, softWrap = false) }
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
        runOnUiThread {
            stateJson = res
            if (okMessage.isNotBlank()) banner = okMessage
        }
    }

    private fun refreshState(silent: Boolean = false) {
        io.execute {
            runCatching { api.read() }
                .onSuccess { applyState(it, "") }
                .onFailure {
                    if (!silent) {
                        runOnUiThread { banner = it.message ?: "Could not reach familyphone.app." }
                    }
                }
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
    private fun ConsoleScaffold(childRemainingSec: Long = 0L) {
        val state = stateJson
        val pendingCount = remember(state) {
            if (state == null) 0 else ParentApi.parsePendingRequests(state).size
        }
        Scaffold(
            topBar = {
                if (childParentMode) {
                    ChildParentModeBar(
                        remainingSec = childRemainingSec,
                        onThisPhone = {
                            startActivity(
                                Intent().setClassName(packageName, "org.kidsphone.agent.Main")
                                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                    .putExtra(EXTRA_DEVICE_CONTROLS, true),
                            )
                        },
                        onLockKidsMode = { exitChildParentMode(lockNow = true) },
                    )
                }
            },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    NavigationBarItem(
                        selected = selectedTab == 0 && !showEmbeddedConsole,
                        onClick = { showEmbeddedConsole = false; selectedTab = 0 },
                        icon = { Text("⌂", fontSize = 18.sp) },
                        label = { Text("Kids", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1 && !showEmbeddedConsole,
                        onClick = { showEmbeddedConsole = false; selectedTab = 1 },
                        icon = { Text(if (pendingCount > 0) "●" else "○", fontSize = 18.sp) },
                        label = {
                            Text(
                                if (pendingCount > 0) "Requests ($pendingCount)" else "Requests",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2 && !showEmbeddedConsole,
                        onClick = { showEmbeddedConsole = false; selectedTab = 2 },
                        icon = { Text("⚙", fontSize = 18.sp) },
                        label = { Text("Settings", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                    )
                }
            },
        ) { padding ->
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                if (banner.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(banner, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { banner = "" }) { Text("Dismiss") }
                        }
                    }
                }
                if (showEmbeddedConsole) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { showEmbeddedConsole = false; refreshState(silent = true) }) {
                            Text("← Back")
                        }
                        Text("Policies & Weekly Schedule", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    EmbeddedWebConsole(ParentPrefs.session(this@ParentConsoleActivity).orEmpty())
                } else {
                    when (selectedTab) {
                        0 -> FamilyTab(state)
                        1 -> RequestsTab(state)
                        else -> PlanTab(state)
                    }
                }
            }
        }
    }

    @Composable
    private fun RequestsTab(state: JSONObject?) {
        val items = remember(state) { if (state == null) emptyList() else ParentApi.parsePendingRequests(state) }
        val catalog = remember(state) { if (state == null) emptyMap() else ParentApi.parseCatalog(state) }
        var unlockTarget by remember { mutableStateOf<PendingRequestItem?>(null) }
        var unlockPhrase by remember { mutableStateOf("") }

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Requests", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = { refreshState() }) { Text("Refresh") }
            }
            if (items.isEmpty()) {
                InfoCard(
                    title = "No pending requests",
                    body = "You’ll get an in-app notification here whenever a child asks for extra time, an app, a schedule exception, or parent mode. No emails or texts required.",
                )
            } else {
                items.forEach { item ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(formatRequestTitle(item, catalog), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(formatRequestSubtitle(item, nowSec), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                ) { Text("Approve") }
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = { decideRequest(state, item, approve = false) },
                                ) { Text(if (item.kind == "quarantine") "Uninstall" else "Decline") }
                            }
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
                        applyState(api.call("parentAccess", state, extra), "Parent mode approved.")
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { unlockTarget = null },
                title = { Text("Confirm parent mode") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Enter your passphrase to approve parent mode for ${target.child}.")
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

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun FamilyTab(state: JSONObject?) {
        var showAddChild by remember { mutableStateOf(false) }
        var newChildName by remember { mutableStateOf("") }
        var confirmCode by remember { mutableStateOf("") }
        var replaceTargetChild by remember { mutableStateOf<String?>(null) }
        val thisDeviceId = remember(stateJson, childParentMode) {
            if (childParentMode) agentPrefs().getString("id", null) else null
        }

        val actionQr = state?.optJSONObject("action")?.optString("qr", "").orEmpty()
        val qrExpiresAt = state?.optJSONObject("action")?.optLong("expiresAt", 0L) ?: 0L
        val qrBitmap = remember(actionQr) { decodeDataUriBitmap(actionQr) }
        val childrenObj = state?.optJSONObject("children")
        val childNames = remember(state) { childrenObj?.keys()?.asSequence()?.toList().orEmpty().sorted() }
        val phonesObj = state?.optJSONObject("phones")
        val rulesObj = state?.optJSONObject("rules")
        val installedByChild = state?.optJSONObject("installedApps")

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Kids", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Button(enabled = !busy && state != null, onClick = { newChildName = ""; showAddChild = true }) {
                    Text("Add child")
                }
            }
            if (qrBitmap != null) {
                val left = (qrExpiresAt - nowSec).coerceAtLeast(0L)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp).fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Pair child phone", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(if (left > 0) "QR expires in ${left / 60}:${(left % 60).toString().padStart(2, '0')}" else "QR expired — generate a new QR", style = MaterialTheme.typography.bodySmall)
                        Image(bitmap = qrBitmap.asImageBitmap(), contentDescription = "Pairing QR", modifier = Modifier.size(210.dp))
                    }
                }
            }
            if (childNames.isEmpty()) {
                InfoCard(
                    title = "No children yet",
                    body = if (childParentMode) "Tap Add child to create your first profile, then tap Pair this phone."
                    else "Tap Add child to create your first profile, then tap Pair phone to link any number of kids phones.",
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
                    val currentApps = rulesObj?.optJSONObject(child)?.optJSONObject("apps") ?: JSONObject()
                    val installed = installedByChild?.optJSONObject(child)
                    val catalog = ParentApi.parseCatalog(state!!)
                    val appEntries = if (installed != null && installed.length() > 0) {
                        buildList {
                            installed.keys().forEach { pkg -> add(pkg to installed.optString(pkg, catalog[pkg] ?: pkg)) }
                        }
                    } else {
                        buildList {
                            currentApps.keys().forEach { pkg -> add(pkg to (catalog[pkg] ?: pkg)) }
                        }
                    }.sortedWith(compareByDescending<Pair<String, String>> { currentApps.optString(it.first) == "allow" }.thenBy { it.second.lowercase() })
                    val hasInstalled = installed != null && installed.length() > 0

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(child, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Text(profile, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { showEmbeddedConsole = true }) { Text("Policies & Schedule ›") }
                            }
                            val isPairedToThisChild = childParentMode && thisDeviceId != null && childPhones.any { it.first == thisDeviceId }
                            if (isPairedToThisChild) {
                                Text(
                                    "✓ Paired to this phone",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (childParentMode && !isPairedToThisChild) {
                                    Button(
                                        enabled = !busy,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        onClick = {
                                            if (agentPrefs().contains("hosts")) {
                                                replaceTargetChild = child
                                            } else {
                                                pairThisPhone(state, child)
                                            }
                                        },
                                    ) { Text("Pair this phone", maxLines = 1, softWrap = false) }
                                }
                                OutlinedButton(
                                    enabled = !busy,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    onClick = {
                                        runAsync {
                                            applyState(api.call("pair", state, JSONObject().put("child", child)), "Pairing QR ready.")
                                        }
                                    },
                                ) { Text(if (childParentMode) "Pair another phone" else "Pair phone", maxLines = 1, softWrap = false) }
                            }
                            childPhones.forEach { (id, info) ->
                                val confirmed = info.optBoolean("confirmed")
                                val statusText = info.optString("status")
                                val tag = if (id == thisDeviceId) " · This phone" else ""
                                Text("Phone ${id.takeLast(6)}$tag · $statusText", style = MaterialTheme.typography.bodySmall)
                                if (!confirmed) {
                                    val submitCode: () -> Unit = {
                                        val digits = confirmCode.filter(Char::isDigit)
                                        if (!busy && digits.length == 8) {
                                            confirmCode = ""
                                            runAsync {
                                                applyState(
                                                    api.call("confirm", state, JSONObject().put("device", id).put("confirmation", digits)),
                                                    "Phone paired.",
                                                )
                                            }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        OutlinedTextField(
                                            value = confirmCode,
                                            onValueChange = { confirmCode = it },
                                            label = { Text("8-digit code") },
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                            keyboardActions = KeyboardActions(onDone = { submitCode() }),
                                            singleLine = true,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Button(
                                            enabled = !busy && confirmCode.filter(Char::isDigit).length == 8,
                                            onClick = submitCode,
                                        ) { Text("Confirm") }
                                    }
                                }
                            }
                            if (appEntries.isNotEmpty()) {
                                val approvedList = appEntries.filter { currentApps.optString(it.first) == "allow" }
                                if (approvedList.isNotEmpty()) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                                    Text(
                                        "What $child sees · ${approvedList.size} apps",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        approvedList.take(12).forEach { (_, label) ->
                                            Surface(
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                shape = RoundedCornerShape(999.dp),
                                            ) {
                                                Text(
                                                    label,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (approvedList.size > 12) {
                                            Text(
                                                "+${approvedList.size - 12} more",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                                val allowedCount = appEntries.count { currentApps.optString(it.first) == "allow" }
                                Text(
                                    if (hasInstalled) "Installed apps · $allowedCount approved / ${appEntries.size}"
                                    else "Starter approved apps · $allowedCount enabled (pair phone to load all apps)",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                appEntries.take(20).forEach { (pkg, label) ->
                                    val allowed = currentApps.optString(pkg) == "allow"
                                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (label == pkg) {
                                                Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        Switch(
                                            checked = allowed,
                                            enabled = !busy,
                                            onCheckedChange = { checked ->
                                                runAsync {
                                                    val next = JSONObject(currentApps.toString())
                                                    if (checked) next.put(pkg, "allow") else next.remove(pkg)
                                                    val changes = JSONObject().put("apps", next)
                                                    applyState(
                                                        api.call("rules", state, JSONObject().put("child", child).put("changes", changes)),
                                                        if (checked) "Approved $label." else "Removed $label.",
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val auditArr = state?.optJSONArray("auditLog")
            if (auditArr != null && auditArr.length() > 0) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Security & unlock audit log", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        val startIdx = (auditArr.length() - 8).coerceAtLeast(0)
                        for (i in auditArr.length() - 1 downTo startIdx) {
                            val ev = auditArr.optJSONObject(i) ?: continue
                            val name = ev.optString("event").replace('_', ' ')
                            val childLabel = ev.optString("child")
                            val detail = ev.optString("detail")
                            val atSec = ev.optLong("at", 0L)
                            val whenText = if (atSec > 0L) {
                                java.text.DateFormat.getDateTimeInstance(
                                    java.text.DateFormat.SHORT,
                                    java.text.DateFormat.SHORT,
                                ).format(java.util.Date(atSec * 1000L))
                            } else ""
                            val loc = if (ev.has("lat") && ev.has("lon")) {
                                " · ${ev.optDouble("lat")}, ${ev.optDouble("lon")}"
                            } else ""
                            Text(
                                "${name.replaceFirstChar { it.uppercase() }}${if (childLabel.isNotBlank()) " · $childLabel" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "$whenText${if (detail.isNotBlank()) " · $detail" else ""}$loc",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (i > startIdx) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                        }
                    }
                }
            }
        }

        replaceTargetChild?.let { targetChild ->
            AlertDialog(
                onDismissRequest = { replaceTargetChild = null },
                title = { Text("Replace pairing on this phone?") },
                text = {
                    Text("This phone is already paired. Continuing will switch this phone to $targetChild and replace its current pairing.")
                },
                confirmButton = {
                    Button(
                        enabled = !busy && state != null,
                        onClick = {
                            replaceTargetChild = null
                            if (state != null) pairThisPhone(state, targetChild)
                        },
                    ) { Text("Pair this phone") }
                },
                dismissButton = {
                    TextButton(onClick = { replaceTargetChild = null }) { Text("Cancel") }
                },
            )
        }

        if (showAddChild) {
            val submitChild: () -> Unit = {
                val name = newChildName.trim()
                if (!busy && name.isNotBlank()) {
                    showAddChild = false
                    runAsync {
                        applyState(
                            api.call("child", state, JSONObject().put("name", name).put("profile", "Older Kids")),
                            "Added $name.",
                        )
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { showAddChild = false },
                title = { Text("Add child") },
                text = {
                    OutlinedTextField(
                        value = newChildName,
                        onValueChange = { newChildName = it },
                        label = { Text("Child's first name") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitChild() }),
                        singleLine = true,
                    )
                },
                confirmButton = {
                    Button(
                        enabled = !busy && newChildName.isNotBlank(),
                        onClick = submitChild,
                    ) { Text("Add") }
                },
                dismissButton = {
                    TextButton(onClick = { showAddChild = false }) { Text("Cancel") }
                },
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun EmbeddedWebConsole(sessionToken: String) {
        val origin = BuildConfig.CONSOLE_ORIGIN.trimEnd('/')
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val cookieMgr = CookieManager.getInstance()
                cookieMgr.setAcceptCookie(true)
                if (sessionToken.isNotBlank()) {
                    cookieMgr.setCookie(origin, "kp_parent=$sessionToken; Path=/; Secure; SameSite=Strict")
                    cookieMgr.flush()
                }
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val target = request?.url?.toString().orEmpty()
                            return !target.startsWith(origin)
                        }
                    }
                    loadUrl(
                        if (childParentMode) {
                            val dev = agentPrefs().getString("id", "").orEmpty()
                            "$origin/?client=child_parent&device=$dev"
                        } else {
                            "$origin/?client=android_parent"
                        },
                    )
                }
            },
        )
    }

    @Composable
    private fun PlanTab(state: JSONObject?) {
        val plan = state?.optJSONObject("plan")
        val available = state?.optBoolean("available", false) == true
        val kind = plan?.optString("kind", "trial") ?: "trial"
        val interval = plan?.optString("interval", "trial") ?: "trial"
        val end = plan?.optLong("end", 0L) ?: 0L
        val renew = plan?.optBoolean("renew", false) == true

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Household & Co-Parents", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Manage policies, weekly schedules, co-parents, time zone, and backups.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { showEmbeddedConsole = true },
                    ) { Text("Open Full Family Settings ›") }
                }
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Unlimited kids phones (fair use)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (plan == null) "Loading plan status…"
                        else formatPlanHeadline(kind, interval, end, renew, available),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("One parent subscription covers every paired child phone in your household.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(billingStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                    val isGooglePlayActive = available && kind != "trial" && plan?.optString("source") == "google_play"
                    if (isGooglePlayActive) {
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val url = "https://play.google.com/store/account/subscriptions?sku=$PLAY_SUBSCRIPTION_PRODUCT_ID&package=app.familyphone"
                                runCatching {
                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                }.onFailure {
                                    banner = "Open Google Play → Payments & subscriptions to manage your plan."
                                }
                            },
                        ) { Text("Manage subscription in Google Play") }
                    } else {
                        Button(
                            enabled = !busy && billingReady,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { billing.launchSubscription(this@ParentConsoleActivity, PLAY_BASE_PLAN_MONTHLY) },
                        ) { Text("Subscribe Monthly · \$2.99/mo") }
                        OutlinedButton(
                            enabled = !busy && billingReady,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { billing.launchSubscription(this@ParentConsoleActivity, PLAY_BASE_PLAN_ANNUAL) },
                        ) { Text("Subscribe Annual · \$19.99/yr") }
                    }
                    OutlinedButton(
                        enabled = !busy && billingReady,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { billing.restorePurchases(userInitiated = true) },
                    ) { Text("Restore Google Play purchase") }
                    Text(
                        "14-day free trial for new subscribers, then \$2.99/month or \$19.99/year. Auto-renews until canceled in Google Play; access continues through the end of your billing period. Refunds follow Google Play's refund policy.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    ParentPrefs.user(this@ParentConsoleActivity)?.let {
                        Text("Signed in as $it", style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val savedPhone = state?.optString("accountPhone").orEmpty()
                            val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$savedPhone")).apply {
                                putExtra("sms_body", "Family Phone web console: https://familyphone.app/")
                            }
                            runCatching { startActivity(smsIntent) }.onFailure {
                                banner = "Web portal link: https://familyphone.app/"
                            }
                        },
                    ) { Text("Text web portal link") }
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            ParentNotifications.cancelPolling(this@ParentConsoleActivity)
                            io.execute { api.logout() }
                            runOnUiThread {
                                signedIn = false
                                stateJson = null
                                banner = "Signed out."
                            }
                        },
                    ) { Text("Sign out") }
                    if (!childParentMode) {
                        TextButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                ParentPrefs.setRole(this@ParentConsoleActivity, "child")
                                setChildHomeEnabled(this@ParentConsoleActivity, true)
                                startActivity(Intent().setClassName(packageName, "org.kidsphone.agent.Main"))
                                finish()
                            },
                        ) { Text("Switch this phone to Child Mode") }
                    }
                }
            }
        }
    }

    @Composable
    private fun InfoCard(title: String, body: String) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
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

@Composable
private fun AuthScreen(
    busy: Boolean,
    banner: String,
    isChildPhone: Boolean = false,
    isChildPaired: Boolean = false,
    defaultToSignIn: Boolean = false,
    onLogin: (String, String) -> Unit,
    onRegister: (String, String, String, String) -> Unit,
    onForgot: (String) -> Unit,
    onSwitchToChild: () -> Unit,
) {
    var username by remember { mutableStateOf("") }
    var phrase by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var createAccount by remember(isChildPhone, defaultToSignIn) {
        mutableStateOf(!isChildPhone && !defaultToSignIn)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            if (isChildPhone) "FAMILYPHONE.APP · PARENT MODE" else "FAMILYPHONE.APP",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (isChildPhone) "Sign in as a parent" else "Parent Console",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (isChildPhone) {
                if (isChildPaired) {
                    "This child phone is paired to your household. Sign in with your parent account to manage apps, schedules, and requests — or tap This phone above for offline device controls."
                } else {
                    "Sign in with your parent account to pair this phone directly to a child — no QR code needed."
                }
            } else {
                "14-day free trial · Unlimited kids phones · \$2.99/mo after trial."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!isChildPhone) {
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !createAccount,
                    onClick = { createAccount = false },
                    label = { Text("Sign in") },
                )
                FilterChip(
                    selected = createAccount,
                    onClick = { createAccount = true },
                    label = { Text("Create account") },
                )
            }
        }
        if (banner.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Surface(color = Color(0xFFFEF3C7), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(banner, modifier = Modifier.padding(12.dp), color = Color(0xFF78350F), style = MaterialTheme.typography.bodySmall)
            }
        }
        val isRegistering = !isChildPhone && createAccount
        val submitLogin: () -> Unit = {
            if (!busy && username.trim().length >= 3 && phrase.length >= 8) onLogin(username, phrase)
        }
        val submitRegister: () -> Unit = {
            if (!busy && username.trim().length >= 3 && phrase.length >= 8) onRegister(username, phrase, email, phone)
        }
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text(if (isRegistering) "Parent username" else "Username, email, or phone") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = phrase,
            onValueChange = { phrase = it },
            label = { Text("Passphrase (8+ characters)") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                autoCorrectEnabled = false,
                imeAction = if (isRegistering) ImeAction.Next else ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onDone = { if (!isRegistering) submitLogin() },
            ),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (isRegistering) {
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
                onClick = submitRegister,
            ) { Text("Start 14-day free trial") }
        } else {
            Spacer(Modifier.height(16.dp))
            Button(
                enabled = !busy && username.trim().length >= 3 && phrase.length >= 8,
                modifier = Modifier.fillMaxWidth(),
                onClick = submitLogin,
            ) { Text("Sign in") }
            TextButton(
                enabled = !busy && username.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = { onForgot(username) },
            ) { Text("Forgot passphrase? Email a reset link") }
        }
        if (!isChildPhone) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextButton(onClick = onSwitchToChild) { Text("Set up this phone as a Child’s phone instead") }
            }
        }
    }
}
