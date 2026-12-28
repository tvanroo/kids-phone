package app.familyphone

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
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
    private var embeddedRoute by mutableStateOf<Pair<String, String>?>(null)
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
        if (tab in 0..2) {
            embeddedRoute = null
            selectedTab = tab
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
                ) { Text("This Phone", maxLines = 1, softWrap = false) }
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

    private fun formatConsoleClock(hhmm: String, is24h: Boolean): String {
        if (is24h) return hhmm
        val parts = hhmm.split(":")
        if (parts.size != 2) return hhmm
        val h = parts[0].toIntOrNull() ?: return hhmm
        val suffix = if (h >= 12) "PM" else "AM"
        val h12 = when {
            h % 12 == 0 -> 12
            else -> h % 12
        }
        return "$h12:${parts[1]} $suffix"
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
            )
        }
    }

    @Composable
    private fun ConsoleScaffold(childRemainingSec: Long = 0L) {
        val state = stateJson
        val pendingCount = remember(state) {
            if (state == null) 0 else ParentApi.parsePendingRequests(state).size
        }
        val activeEmbedded = embeddedRoute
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
                        selected = selectedTab == 0 && activeEmbedded == null,
                        onClick = { embeddedRoute = null; selectedTab = 0 },
                        icon = { Text("●", fontSize = 14.sp) },
                        label = { Text("Kids", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1 && activeEmbedded == null,
                        onClick = { embeddedRoute = null; selectedTab = 1 },
                        icon = { Text(if (pendingCount > 0) "●" else "○", fontSize = 14.sp) },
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
                        selected = selectedTab == 2 && activeEmbedded == null,
                        onClick = { embeddedRoute = null; selectedTab = 2 },
                        icon = { Text("⚙", fontSize = 15.sp) },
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
                if (activeEmbedded != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { embeddedRoute = null; refreshState(silent = true) }) {
                            Text("‹ Back")
                        }
                        Text(activeEmbedded.first, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    EmbeddedWebConsole(
                        sessionToken = ParentPrefs.session(this@ParentConsoleActivity).orEmpty(),
                        querySuffix = activeEmbedded.second,
                    )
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
        val deviceLabels = remember(state) { if (state == null) emptyMap() else ParentApi.parseDeviceLabels(state) }
        var unlockTarget by remember { mutableStateOf<PendingRequestItem?>(null) }
        var unlockPhrase by remember { mutableStateOf("") }

        val auditLabels = remember {
            mapOf(
                "offline_unlock_success" to "Parent Mode unlocked (Offline PIN)",
                "offline_unlock_failed" to "Failed Parent PIN attempt",
                "online_unlock_approved" to "Parent Mode approved remotely",
                "kiosk_released" to "Kiosk lock released",
                "kiosk_interrupted" to "Kiosk lock interrupted",
                "device_owner_removed" to "Device Owner protection removed",
                "network_restored" to "Managed DNS settings restored",
                "subscription_released" to "Kiosk auto-released (plan ended)",
                "parent_mode_ended" to "Locked back into Kids Mode",
                "app_quarantined" to "New Play Store download quarantined",
                "quarantine_approved" to "Quarantined app approved",
                "quarantine_uninstall" to "Quarantined app removed",
            )
        }

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Requests & Activity", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = { refreshState() }) { Text("Refresh") }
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
                                horizontalArrangement = Arrangement.SpaceBetween,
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
                                ) { Text(if (item.kind == "quarantine") "Approve App" else "Approve") }
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = { decideRequest(state, item, approve = false) },
                                ) { Text(if (item.kind == "quarantine") "Uninstall" else "Decline") }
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
                                " · ${ev.optDouble("lat")}, ${ev.optDouble("lon")}"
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

    @Composable
    private fun FamilyTab(state: JSONObject?) {
        var showAddChild by remember { mutableStateOf(false) }
        var newChildName by remember { mutableStateOf("") }
        var phoneHealthChild by remember { mutableStateOf<String?>(null) }
        var previewChild by remember { mutableStateOf<String?>(null) }
        var confirmCode by remember { mutableStateOf("") }
        var replaceTargetChild by remember { mutableStateOf<String?>(null) }
        val thisDeviceId = remember(stateJson, childParentMode) {
            if (childParentMode) agentPrefs().getString("id", null) else null
        }

        val is24h = state?.optString("timeFormat", "12h") == "24h"
        val childrenObj = state?.optJSONObject("children")
        val childNames = remember(state) { childrenObj?.keys()?.asSequence()?.toList().orEmpty().sorted() }
        val phonesObj = state?.optJSONObject("phones")
        val rulesObj = state?.optJSONObject("rules")
        val weeklyObj = state?.optJSONObject("weeklyPolicies")
        val installedByChild = state?.optJSONObject("installedApps")
        val deviceLabels = remember(state) { if (state == null) emptyMap() else ParentApi.parseDeviceLabels(state) }
        val pendingItems = remember(state) { if (state == null) emptyList() else ParentApi.parsePendingRequests(state) }
        val catalog = remember(state) { if (state == null) emptyMap() else ParentApi.parseCatalog(state) }

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Family Phone", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Button(
                    enabled = !busy && state != null,
                    shape = RoundedCornerShape(999.dp),
                    onClick = { newChildName = ""; showAddChild = true },
                ) {
                    Text("+ Add Child")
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

                    val (pillText, pillKind) = when {
                        childPhones.isEmpty() -> "Pair Phone" to "muted"
                        childPhones.any { !it.second.optBoolean("confirmed") } -> "Confirm Code" to "warn"
                        childPhones.any { it.second.optString("status") == "Parent mode" } -> "Parent Mode" to "warn"
                        childPhones.any {
                            it.second.optString("status").lowercase().contains("locked kiosk") &&
                                (dns.isEmpty() || it.second.optString("network") == "matched")
                        } -> "Protected" to "ok"
                        else -> "Setup Needed" to "warn"
                    }

                    // Resolve approved app labels from default Everyday weekly policy
                    val policiesArr = weeklyObj?.optJSONArray(child) ?: JSONArray()
                    var defaultPol: JSONObject? = null
                    var bedtimeStart = rulesObj?.optJSONObject(child)?.optString("end", "20:30").orEmpty().ifBlank { "20:30" }
                    for (i in 0 until policiesArr.length()) {
                        val p = policiesArr.optJSONObject(i) ?: continue
                        if (p.optBoolean("isDefault", false) || defaultPol == null) defaultPol = p
                        if (p.optString("id") == "bedtime" || p.optString("name").contains("bedtime", ignoreCase = true)) {
                            p.optJSONArray("windows")?.optJSONObject(0)?.optString("start")?.takeIf { it.isNotBlank() }?.let {
                                bedtimeStart = it
                            }
                        }
                    }
                    val installed = installedByChild?.optJSONObject(child)
                    val hasInstalled = installed != null && installed.length() > 0
                    val approvedLabels = buildList {
                        val seen = mutableSetOf<String>()
                        val appsArr = defaultPol?.optJSONArray("apps")
                        if (appsArr != null) {
                            for (i in 0 until appsArr.length()) {
                                val pkg = appsArr.optString(i)
                                if (pkg.isBlank()) continue
                                if (hasInstalled && installed?.has(pkg) != true) continue
                                val raw = installed?.optString(pkg)?.takeIf { it.isNotBlank() }
                                    ?: catalog[pkg]
                                    ?: pkg.substringAfterLast('.')
                                val clean = raw.replace(Regex("\\s*\\((Google|Samsung)\\)$", RegexOption.IGNORE_CASE), "").trim()
                                if (seen.add(clean.lowercase())) add(clean)
                            }
                        }
                    }.sorted()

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
                                Text(
                                    "$child · $profile",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                ConsoleStatusPill(pillText, pillKind)
                            }

                            // Approved Apps Preview Box
                            Surface(
                                color = Color(0xFFEFF4F2),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceEvenly,
                                    ) {
                                        approvedLabels.take(4).forEach { appName ->
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Surface(
                                                    modifier = Modifier.size(38.dp),
                                                    shape = RoundedCornerShape(11.dp),
                                                    color = Color.White,
                                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Text(
                                                            appName.take(1).uppercase(),
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.primary,
                                                        )
                                                    }
                                                }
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
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        TextButton(
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                            onClick = { previewChild = child },
                                        ) {
                                            Text("${approvedLabels.size} Approved Apps · Preview ›", style = MaterialTheme.typography.labelMedium)
                                        }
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
                                            onClick = { selectedTab = 1 },
                                        ) { Text("Review", style = MaterialTheme.typography.labelMedium) }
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
                                            formatConsoleClock(bedtimeStart, is24h),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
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
                                    onClick = {
                                        embeddedRoute = "$child · Policies & Apps" to "child=${Uri.encode(child)}"
                                    },
                                ) { Text("Policies & Apps", maxLines = 1) }
                                if (childPhones.isEmpty()) {
                                    Button(
                                        modifier = Modifier.weight(1f),
                                        onClick = { phoneHealthChild = child },
                                    ) { Text("Pair Phone", maxLines = 1) }
                                } else {
                                    OutlinedButton(
                                        modifier = Modifier.weight(1f),
                                        onClick = { phoneHealthChild = child },
                                    ) { Text("Phone Health", maxLines = 1) }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Native Home Screen Preview Dialog
        previewChild?.let { targetChild ->
            val policiesArr = weeklyObj?.optJSONArray(targetChild) ?: JSONArray()
            val defaultPol = (0 until policiesArr.length())
                .mapNotNull { policiesArr.optJSONObject(it) }
                .firstOrNull { it.optBoolean("isDefault", false) }
                ?: policiesArr.optJSONObject(0)
            val installed = installedByChild?.optJSONObject(targetChild)
            val hasInstalled = installed != null && installed.length() > 0
            val apps = buildList {
                val seen = mutableSetOf<String>()
                val arr = defaultPol?.optJSONArray("apps")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val pkg = arr.optString(i)
                        if (pkg.isBlank() || (hasInstalled && installed?.has(pkg) != true)) continue
                        val raw = installed?.optString(pkg)?.takeIf { it.isNotBlank() } ?: catalog[pkg] ?: pkg.substringAfterLast('.')
                        val clean = raw.replace(Regex("\\s*\\((Google|Samsung)\\)$", RegexOption.IGNORE_CASE), "").trim()
                        if (seen.add(clean.lowercase())) add(clean)
                    }
                }
            }.sorted()
            AlertDialog(
                onDismissRequest = { previewChild = null },
                title = { Text("$targetChild’s Home Screen") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Everyday Policy · ${apps.size} visible apps",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(apps.joinToString(" · ").ifBlank { "Phone & Clock" }, style = MaterialTheme.typography.bodyMedium)
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        previewChild = null
                        embeddedRoute = "$targetChild · Policies & Apps" to "child=${Uri.encode(targetChild)}"
                    }) { Text("Edit Policies") }
                },
                dismissButton = {
                    TextButton(onClick = { previewChild = null }) { Text("Close") }
                },
            )
        }

        // Native Phone Health & Pairing Sheet (Screen 1 Right)
        phoneHealthChild?.let { targetChild ->
            val childPhones = buildList {
                phonesObj?.keys()?.forEach { id ->
                    val row = phonesObj.optJSONObject(id) ?: return@forEach
                    if (row.optString("child") == targetChild) add(id to row)
                }
            }
            val isPairedToThisChild = childParentMode && thisDeviceId != null && childPhones.any { it.first == thisDeviceId }
            val actionObj = state?.optJSONObject("action")
            val actionQr = if (actionObj?.optString("child") == targetChild) actionObj.optString("qr", "") else ""
            val qrExpiresAt = actionObj?.optLong("expiresAt", 0L) ?: 0L
            val qrBitmap = remember(actionQr) { decodeDataUriBitmap(actionQr) }

            AlertDialog(
                onDismissRequest = { phoneHealthChild = null },
                title = { Text("$targetChild · Phone Health") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        childPhones.forEach { (id, info) ->
                            val confirmed = info.optBoolean("confirmed")
                            val statusText = info.optString("status")
                            val friendlyName = (deviceLabels[id] ?: "$targetChild’s Android Phone") +
                                if (id == thisDeviceId) " (This phone)" else ""
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFFFAFCFB),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(friendlyName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    if (!confirmed) {
                                        val submitCode: () -> Unit = {
                                            val digits = confirmCode.filter(Char::isDigit)
                                            if (!busy && digits.length == 8 && state != null) {
                                                confirmCode = ""
                                                runAsync {
                                                    applyState(
                                                        api.call("confirm", state, JSONObject().put("device", id).put("confirmation", digits)),
                                                        "Phone paired.",
                                                    )
                                                }
                                            }
                                        }
                                        OutlinedTextField(
                                            value = confirmCode,
                                            onValueChange = { confirmCode = it },
                                            label = { Text("8-digit code on phone") },
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                            keyboardActions = KeyboardActions(onDone = { submitCode() }),
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        Button(
                                            enabled = !busy && confirmCode.filter(Char::isDigit).length == 8,
                                            modifier = Modifier.fillMaxWidth(),
                                            onClick = submitCode,
                                        ) { Text("Confirm Phone") }
                                    } else {
                                        val kioskOk = statusText.lowercase().contains("locked kiosk")
                                        val callsOk = info.optString("settingsReceipt") == "current" &&
                                            info.optBoolean("dialerReady", false) &&
                                            info.optBoolean("phoneStateAccess", true)
                                        val netOk = info.optString("network") == "matched"
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("Durable Kiosk Lock", style = MaterialTheme.typography.bodySmall)
                                            ConsoleStatusPill(if (kioskOk) "✓ Locked" else statusText, if (kioskOk) "ok" else "warn")
                                        }
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("Calls & Voicemail", style = MaterialTheme.typography.bodySmall)
                                            ConsoleStatusPill(if (callsOk) "✓ Ready" else "Check Phone", if (callsOk) "ok" else "warn")
                                        }
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("Web Safety (DNS)", style = MaterialTheme.typography.bodySmall)
                                            ConsoleStatusPill(if (netOk) "✓ Strict DNS" else "Setup Needed", if (netOk) "ok" else "warn")
                                        }
                                    }
                                    TextButton(
                                        enabled = !busy && state != null,
                                        onClick = {
                                            if (state != null) {
                                                runAsync {
                                                    applyState(api.call("revoke", state, JSONObject().put("device", id)), "Disconnected phone.")
                                                }
                                            }
                                        },
                                    ) { Text("Disconnect this phone", color = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }

                        if (childParentMode && !isPairedToThisChild && state != null) {
                            Button(
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    phoneHealthChild = null
                                    if (agentPrefs().contains("hosts")) {
                                        replaceTargetChild = targetChild
                                    } else {
                                        pairThisPhone(state, targetChild)
                                    }
                                },
                            ) { Text("Pair This Phone (No QR Needed)") }
                        }

                        if (qrBitmap != null) {
                            val left = (qrExpiresAt - nowSec).coerceAtLeast(0L)
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    if (left > 0) "QR expires in ${left / 60}:${(left % 60).toString().padStart(2, '0')}"
                                    else "QR expired — tap below for a new QR",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Image(bitmap = qrBitmap.asImageBitmap(), contentDescription = "Pairing QR", modifier = Modifier.size(190.dp))
                            }
                        }

                        if (state != null) {
                            OutlinedButton(
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    runAsync {
                                        applyState(api.call("pair", state, JSONObject().put("child", targetChild)), "Pairing QR ready.")
                                    }
                                },
                            ) { Text("Show Pairing QR Code") }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { phoneHealthChild = null }) { Text("Done") }
                },
            )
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
                    ) { Text("Pair This Phone") }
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
                title = { Text("Add Child") },
                text = {
                    OutlinedTextField(
                        value = newChildName,
                        onValueChange = { newChildName = it },
                        label = { Text("Child’s first name") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitChild() }),
                        singleLine = true,
                    )
                },
                confirmButton = {
                    Button(
                        enabled = !busy && newChildName.isNotBlank(),
                        onClick = submitChild,
                    ) { Text("Add Child") }
                },
                dismissButton = {
                    TextButton(onClick = { showAddChild = false }) { Text("Cancel") }
                },
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun EmbeddedWebConsole(sessionToken: String, querySuffix: String = "") {
        val origin = BuildConfig.CONSOLE_ORIGIN.trimEnd('/')
        val baseQuery = if (childParentMode) {
            val dev = agentPrefs().getString("id", "").orEmpty()
            "client=child_parent&device=${Uri.encode(dev)}"
        } else {
            "client=android_parent"
        }
        val fullUrl = if (querySuffix.isNotBlank()) "$origin/?$baseQuery&$querySuffix" else "$origin/?$baseQuery"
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
                    loadUrl(fullUrl)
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
        val user = state?.optString("user")?.takeIf { it.isNotBlank() } ?: ParentPrefs.user(this@ParentConsoleActivity).orEmpty()
        val email = state?.optString("accountEmail").orEmpty()
        val membersCount = state?.optJSONArray("members")?.length() ?: 1
        val tz = state?.optString("timezone").orEmpty().substringAfterLast('/').replace('_', ' ').ifBlank { "Local time" }
        val fmt = if (state?.optString("timeFormat", "12h") == "24h") "24-hour" else "12-hour"

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

            // Group 1: Account & Sign-In
            Text("Account & Sign-In", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Sign-In Methods", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        listOf(user, email).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Signed in" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Web Portal Link", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("familyphone.app", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(
                            onClick = {
                                val savedPhone = state?.optString("accountPhone").orEmpty()
                                val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$savedPhone")).apply {
                                    putExtra("sms_body", "Family Phone web console: https://familyphone.app/")
                                }
                                runCatching { startActivity(smsIntent) }.onFailure {
                                    banner = "Web portal link: https://familyphone.app/"
                                }
                            },
                        ) { Text("Text Link") }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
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
                    ) { Text("Sign Out") }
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

            // Group 2: Family & Guardians
            Text("Family & Guardians", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Parents & Co-Parents · $membersCount guardian${if (membersCount == 1) "" else "s"}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("Household Preferences · $tz · $fmt", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { embeddedRoute = "Family & Preferences" to "tab=settings" },
                    ) { Text("Manage Co-Parents, Preferences & Backups ›") }
                }
            }

            // Group 3: Subscription
            Text("Subscription", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Family Plan · Unlimited Kids Phones", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        ConsoleStatusPill(if (!available) "Ended" else if (kind == "trial") "Free Trial" else "Active", if (available) "ok" else "muted")
                    }
                    Text(
                        if (plan == null) "Loading plan status…"
                        else formatPlanHeadline(kind, interval, end, renew, available),
                        style = MaterialTheme.typography.bodyMedium,
                    )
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
                        ) { Text("Manage Subscription in Google Play") }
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
                    ) { Text("Restore Google Play Purchase") }
                    Text(
                        "14-day free trial for new subscribers, then \$2.99/month or \$19.99/year. Auto-renews until canceled in Google Play; access continues through the end of your billing period. Refunds follow Google Play's refund policy.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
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

@Composable
private fun AuthScreen(
    busy: Boolean,
    banner: String,
    isChildPhone: Boolean = false,
    isChildPaired: Boolean = false,
    defaultToSignIn: Boolean = true,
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
            if (isChildPhone) "FAMILY PHONE · PARENT MODE" else "FAMILY PHONE",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (isChildPhone) "Sign in as a parent" else if (createAccount) "Set up your family" else "Welcome back",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (isChildPhone) {
                if (isChildPaired) {
                    "Sign in to manage policies, schedules, and requests — or tap This Phone above for local device controls."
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
        if (!isChildPhone) {
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !createAccount,
                    onClick = { createAccount = false },
                    label = { Text("Sign In") },
                )
                FilterChip(
                    selected = createAccount,
                    onClick = { createAccount = true },
                    label = { Text("Start 14-Day Free Trial") },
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
            label = { Text(if (isRegistering) "Parent username" else "Username, email, or mobile number") },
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
            ) { Text("Start 14-Day Free Trial") }
        } else {
            Spacer(Modifier.height(16.dp))
            Button(
                enabled = !busy && username.trim().length >= 3 && phrase.length >= 8,
                modifier = Modifier.fillMaxWidth(),
                onClick = submitLogin,
            ) { Text("Sign In") }
            TextButton(
                enabled = !busy && username.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = { onForgot(username) },
            ) { Text("Forgot passphrase? Email reset link") }
        }
        if (!isChildPhone) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextButton(onClick = onSwitchToChild) { Text("Set up this phone as a Child’s phone instead") }
            }
        }
    }
}
