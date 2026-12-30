package org.kidsphone.launcher

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.kidsphone.availableApps
import org.kidsphone.nextScheduleCheckMillis
import org.kidsphone.parentOnly
import org.kidsphone.permitsApp
import org.kidsphone.protectFamilyScreen
import org.kidsphone.isUnifiedApp
import org.kidsphone.schedulePause

class Home : ComponentActivity() {
    internal var wallpaper by mutableIntStateOf(0)
    internal var dark by mutableStateOf(false)
    private var state by mutableStateOf(Snapshot())

    private fun isQuarantineStore(settings: org.json.JSONObject, pkg: String): Boolean =
        pkg == "com.android.vending" && settings.optString("playStoreMode") == "quarantine"

    private fun childVendorQualifier(pkg: String): String {
        val p = pkg.lowercase()
        return when {
            p.startsWith("com.google.") || p == "com.android.chrome" || p == "com.android.vending" -> "Google"
            p.startsWith("com.samsung.") || p.startsWith("com.sec.") -> "Samsung"
            p.startsWith("com.microsoft.") -> "Microsoft"
            p.startsWith("com.apple.") -> "Apple"
            p.startsWith("org.mozilla.") -> "Mozilla"
            p.startsWith("com.amazon.") -> "Amazon"
            p.startsWith("com.android.") -> "System"
            else -> {
                val parts = p.split('.').filter { it.isNotBlank() }
                val seg = parts.getOrNull(1)?.takeIf { it !in setOf("app", "apps", "android", "mobile") }
                    ?: parts.lastOrNull()
                    ?: "App"
                seg.replaceFirstChar { it.uppercase() }
            }
        }
    }

    private fun loadAppIconBitmap(pkg: String): ImageBitmap? = runCatching {
        val drawable = packageManager.getApplicationIcon(pkg)
        val size = 96
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        bitmap.asImageBitmap()
    }.getOrNull()

    private fun permittedShortcut(current: Snapshot, pkg: String): Boolean {
        val storeAllowed = isQuarantineStore(current.settings, pkg)
        if (!current.settings.permitsApp(pkg) && !storeAllowed) return false
        if (current.parent) return true
        return runCatching {
            val manager = getSystemService(DevicePolicyManager::class.java)
            !packageManager.isPackageSuspended(pkg) &&
                (!current.owner || (manager.isLockTaskPermitted(packageName) && manager.isLockTaskPermitted(pkg) &&
                    getSystemService(android.app.ActivityManager::class.java).lockTaskModeState ==
                    android.app.ActivityManager.LOCK_TASK_MODE_LOCKED)) && (storeAllowed || !parentOnly(pkg))
        }.getOrDefault(false)
    }

    private var appearanceLoaded = false
    private fun refresh() {
        val unlocked = getSystemService(android.os.UserManager::class.java).isUserUnlocked
        // Home can start before the first unlock and stay alive across it.
        // Keep default colors until credential-protected storage is available.
        if (unlocked && !appearanceLoaded) {
            val appearance = getSharedPreferences("appearance", MODE_PRIVATE)
            wallpaper = appearance.getInt("wallpaper", 0)
            dark = appearance.getBoolean("dark", false)
            appearanceLoaded = true
        }
        if (unlocked) {
            val fresh = snapshotOrNull(
                foreground = hasWindowFocus() &&
                    lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                    getSystemService(android.os.PowerManager::class.java).isInteractive &&
                    !getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
            )
            if (fresh != null) {
                state = fresh
            } else if (!state.parent || android.os.SystemClock.elapsedRealtime() >= state.parentDeadline) {
                state = Snapshot()
            }
        } else {
            state = Snapshot()
        }
        val allowed = getSystemService(DevicePolicyManager::class.java).isLockTaskPermitted(packageName)
        val locked = getSystemService(android.app.ActivityManager::class.java).lockTaskModeState ==
            android.app.ActivityManager.LOCK_TASK_MODE_LOCKED
        if (allowed && !state.parent && !locked && hasWindowFocus() && unlocked &&
            !getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked
        ) {
            // Boot and direct HOME launches may arrive before the owner agent.
            // Make the isolated fallback task the root of the locked stack.
            runCatching {
                startActivity(
                    Intent(this, KioskBase::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    android.app.ActivityOptions.makeBasic().setLockTaskEnabled(true).toBundle()
                )
            }.onFailure { runCatching { startLockTask() } }
        } else if (locked && state.parent && hasWindowFocus()) {
            runCatching {
                val base = ComponentName(this, KioskBase::class.java)
                val tasks = getSystemService(android.app.ActivityManager::class.java).appTasks
                if (tasks.any { it.taskInfo?.baseActivity == base }) {
                    startActivity(Intent(KioskBase.RELEASE).setComponent(base).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    stopLockTask()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        if (getSystemService(android.os.UserManager::class.java).isUserUnlocked) {
            Thread { runCatching { callAgent("syncIfStale", null, null) } }.start()
        }
    }

    private var homeFocused by mutableStateOf(false)
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        homeFocused = hasFocus
        // Direct-boot Home may already be resumed behind the secure keyguard.
        // Re-read policy on focus instead of waiting for the periodic refresh.
        if (hasFocus && !isFinishing && !isDestroyed &&
            getSystemService(android.app.ActivityManager::class.java).lockTaskModeState ==
            android.app.ActivityManager.LOCK_TASK_MODE_NONE &&
            getSystemService(DevicePolicyManager::class.java).isLockTaskPermitted(packageName)
        ) {
            refresh()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.protectFamilyScreen()
        setContent {
            val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                refresh()
            }
            var notice by remember(state.parent, state.settings.optLong("revision")) { mutableStateOf("") }
            LaunchedEffect(state.parentDeadline) {
                val end = state.parentDeadline
                if (end > 0) {
                    delay((end - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0))
                    if (state.parentDeadline == end) refresh()
                }
            }
            var clock by remember { mutableStateOf("") }
            var today by remember { mutableStateOf("") }
            LaunchedEffect(Unit) {
                while (true) {
                    refresh()
                    val fmtPref = state.settings.optString("timeFormat")
                    val use24 = when (fmtPref) {
                        "24h" -> true
                        "12h" -> false
                        else -> android.text.format.DateFormat.is24HourFormat(this@Home)
                    }
                    val clockPattern = if (use24) "HH:mm" else "h:mm a"
                    clock = LocalTime.now().format(DateTimeFormatter.ofPattern(clockPattern, java.util.Locale.US))
                    today = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, MMM d", java.util.Locale.US))
                    delay(1000)
                }
            }
            val scope = rememberCoroutineScope()
            var syncingNow by remember { mutableStateOf(false) }
            // Keep awake child Home screens synced promptly when a parent edits an active policy remotely.
            LaunchedEffect(homeFocused, state.parent) {
                while (homeFocused && !state.parent) {
                    if (getSystemService(android.os.UserManager::class.java).isUserUnlocked) {
                        withContext(Dispatchers.IO) {
                            runCatching { callAgent("syncIfStale", null, null) }
                        }
                        refresh()
                    }
                    delay(15_000L)
                }
            }
            // A local period change or remote schedule edit can replace the assigned apps.
            val policyRevision = state.settings.optLong("revision")
            val period = state.settings.optString("currentPeriod")
            val activeScheduleKey = state.settings.optString("activePolicyName")
            val appsSignature = state.settings.optJSONObject("apps")?.toString().orEmpty()
            var available by remember(state.parent, policyRevision, period, activeScheduleKey, appsSignature, homeFocused) {
                mutableStateOf(emptySet<String>())
            }
            var pause by remember(state.parent, policyRevision, period, activeScheduleKey, appsSignature, homeFocused) {
                mutableStateOf<String?>(null)
            }
            LaunchedEffect(
                state.parent,
                policyRevision,
                period,
                activeScheduleKey,
                appsSignature,
                homeFocused,
                state.settings.optString("localApp"),
                state.settings.optString("localPause")
            ) {
                while (homeFocused && !state.parent) {
                    val checkedAt = ZonedDateTime.now()
                    if (hasWindowFocus()) {
                        val (apps, reason) = withContext(Dispatchers.IO) {
                            val current = snapshot()
                            val now = checkedAt
                            runCatching {
                                val message = when {
                                    current.parent || current.settings.optJSONObject("apps")?.let { apps ->
                                        apps.keys().asSequence().none { current.settings.permitsApp(it) }
                                    } != false -> null
                                    schoolApplies(current, now) -> "School time"
                                    else -> current.settings.schedulePause(now)
                                }
                                (if (message == null && !current.parent) {
                                    val base = current.settings.availableApps(now, false)
                                    if (current.settings.optString("playStoreMode") == "quarantine") {
                                        base + "com.android.vending"
                                    } else {
                                        base
                                    }
                                } else {
                                    emptySet()
                                }) to message
                            }.getOrDefault(emptySet<String>() to null)
                        }
                        available = apps
                        pause = reason
                    }
                    // Refresh at local opening and closing times even while offline.
                    val wait = runCatching {
                        nextScheduleCheckMillis(state.settings, checkedAt) -
                            java.time.Duration.between(checkedAt, ZonedDateTime.now()).toMillis()
                    }.getOrDefault(10000L)
                    delay(wait.coerceIn(100L, 10000L))
                }
            }
            // Handler resolution can involve many package-manager calls. Keep it out of
            // the clock recomposition. A tap always checks the current state again.
            var visible by remember(state.parent, state.owner, policyRevision, period, activeScheduleKey, appsSignature, homeFocused) {
                mutableStateOf(emptySet<String>())
            }
            LaunchedEffect(state.parent, state.owner, policyRevision, period, activeScheduleKey, appsSignature, homeFocused) {
                while (homeFocused) {
                    if (hasWindowFocus()) {
                        visible = withContext(Dispatchers.IO) {
                            val current = snapshot()
                            val configured = current.settings.optJSONObject("apps")?.keys()?.asSequence()?.toSet().orEmpty()
                            val candidates = if (current.settings.optString("playStoreMode") == "quarantine") {
                                configured + "com.android.vending"
                            } else {
                                configured
                            }
                            candidates.filter { permittedShortcut(current, it) }.toSet()
                        }
                    }
                    delay(2500)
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
            MaterialTheme(colorScheme = if (dark) darkScheme else lightScheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = when (wallpaper) {
                        1 -> if (dark) Color(0xff172c45) else Color(0xffe5f2ff)
                        2 -> if (dark) Color(0xff3a2139) else Color(0xffffe8fa)
                        else -> MaterialTheme.colorScheme.background
                    }
                ) {
                    val scroll = rememberScrollState()
                    Column(
                        Modifier.systemBarsPadding().verticalScroll(scroll).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (state.parent) Color(0xFFFEF3C7) else MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    if (state.parent) "PARENT MODE" else "FAMILY PHONE",
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    color = if (state.parent) Color(0xFF78350F) else MaterialTheme.colorScheme.onPrimaryContainer,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.2.sp
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (isUnifiedApp()) {
                                    OutlinedButton(
                                        enabled = !syncingNow,
                                        shape = RoundedCornerShape(50),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        onClick = {
                                            if (!syncingNow) {
                                                syncingNow = true
                                                scope.launch {
                                                    try {
                                                        withContext(Dispatchers.IO) {
                                                            runCatching { callAgent("forceSync", null, null) }
                                                        }
                                                        refresh()
                                                    } finally {
                                                        syncingNow = false
                                                    }
                                                }
                                            }
                                        },
                                    ) {
                                        Text(
                                            if (syncingNow) "Syncing…" else "Sync",
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                    }
                                }
                                OutlinedButton(
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    onClick = {
                                        runCatching {
                                            startActivity(
                                                agentIntent()
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                                            )
                                        }.onFailure {
                                            notice = if (isUnifiedApp()) {
                                                "Unable to open Parent access right now."
                                            } else {
                                                "Install Family Phone Agent to manage this phone"
                                            }
                                        }
                                    }
                                ) { Text("Parent access", style = MaterialTheme.typography.labelLarge) }
                            }
                        }
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            Text(
                                clock,
                                fontSize = 44.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onBackground,
                                letterSpacing = (-1).sp
                            )
                            if (today.isNotEmpty()) {
                                Text(
                                    today,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (state.settings.has("boundary")) {
                            Text(
                                "School rules use this phone’s location when available",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (state.incomingCallsHidden) {
                            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
                                Text(
                                    "Incoming calls may be hidden. Tell a parent.",
                                    Modifier.fillMaxWidth()
                                        .padding(12.dp)
                                        .semantics { liveRegion = LiveRegionMode.Polite },
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                        if (!isUnifiedApp()) {
                            Button(
                                onClick = { openPhone() },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth().height(76.dp)
                            ) { Text("Phone", fontSize = 19.sp, fontWeight = FontWeight.SemiBold) }
                        }
                        val activePolicyLabel = state.settings.optString("activePolicyName")
                        if (!state.parent && pause == null && activePolicyLabel.isNotBlank() && activePolicyLabel != "Everyday") {
                            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                                Text(
                                    "$activePolicyLabel schedule active",
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        if (!state.parent) pause?.let {
                            Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFFFEF3C7)) {
                                Text(
                                    "Optional apps paused · $it",
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    color = Color(0xFF78350F),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                        if (!state.parent && state.settings.has("localPause")) {
                            val target = state.settings.getString("localPause")
                            val left = state.settings.optLong("localPauseDeadline") - android.os.SystemClock.elapsedRealtime()
                            val label = if (target == "*") {
                                "Optional apps"
                            } else {
                                runCatching {
                                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(target, 0)).toString()
                                }.getOrDefault(target)
                            }
                            if (left > 0) {
                                Text("$label paused by family automation · " + ((left + 59999) / 60000) + " min left")
                            }
                        }
                        if (!state.parent) ChildTools(state.settings)
                        val permittedApps = visible.filter {
                            (state.settings.permitsApp(it) || isQuarantineStore(state.settings, it)) &&
                                packageManager.getLaunchIntentForPackage(it) != null
                        }.sorted()
                        val resolvedPermittedLabels = remember(permittedApps) {
                            val rawLabels = permittedApps.associateWith { pkg ->
                                runCatching {
                                    val launch = packageManager.getLaunchIntentForPackage(pkg)
                                    launch?.resolveActivityInfo(packageManager, 0)?.loadLabel(packageManager)?.toString()
                                        ?: packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
                                }.getOrDefault(pkg).trim().ifBlank { pkg }
                            }
                            val counts = mutableMapOf<String, Int>()
                            for (lbl in rawLabels.values) {
                                val k = lbl.lowercase()
                                counts[k] = (counts[k] ?: 0) + 1
                            }
                            rawLabels.mapValues { (pkg, lbl) ->
                                if ((counts[lbl.lowercase()] ?: 0) > 1) {
                                    "$lbl (${childVendorQualifier(pkg)})"
                                } else {
                                    lbl
                                }
                            }
                        }
                        if (permittedApps.isNotEmpty()) {
                            Text(
                                "APPROVED APPS",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                letterSpacing = 1.2.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                permittedApps.sortedBy { (resolvedPermittedLabels[it] ?: it).lowercase() }
                                    .chunked(2)
                                    .forEach { rowApps ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        rowApps.forEach { pkg ->
                                            val app = packageManager.getLaunchIntentForPackage(pkg)
                                            val enabled = state.parent || pkg in available
                                            val detail = if (enabled) "" else " · Paused"
                                            if (app != null) {
                                                val appIcon = remember(pkg) { loadAppIconBitmap(pkg) }
                                                val appLabel = resolvedPermittedLabels[pkg] ?: pkg
                                                OutlinedButton(
                                                    enabled = enabled,
                                                    shape = RoundedCornerShape(14.dp),
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                                                    modifier = Modifier.weight(1f).heightIn(min = 84.dp),
                                                    onClick = {
                                                        scope.launch {
                                                            val before = snapshot()
                                                            val allowed = withContext(Dispatchers.IO) {
                                                                before.parent || runCatching {
                                                                    val now = ZonedDateTime.now()
                                                                    isQuarantineStore(before.settings, pkg) ||
                                                                        pkg in before.settings.availableApps(now, schoolApplies(before, now))
                                                                }.getOrDefault(false)
                                                            }
                                                            val current = snapshot()
                                                            if (allowed && hasWindowFocus() && current.parent == before.parent &&
                                                                current.settings.toString() == before.settings.toString() &&
                                                                current.owner == before.owner && permittedShortcut(current, pkg) &&
                                                                app.component?.packageName == pkg
                                                            ) {
                                                                runCatching { startActivity(app) }.onFailure { notice = "App unavailable" }
                                                            } else {
                                                                notice = "App paused"
                                                            }
                                                        }
                                                    }
                                                ) {
                                                    Column(
                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                                    ) {
                                                        if (appIcon != null) {
                                                            Image(
                                                                bitmap = appIcon,
                                                                contentDescription = appLabel,
                                                                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)),
                                                            )
                                                        } else {
                                                            Surface(
                                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                                shape = RoundedCornerShape(10.dp),
                                                                modifier = Modifier.size(40.dp),
                                                            ) {
                                                                Box(contentAlignment = Alignment.Center) {
                                                                    Text(
                                                                        appLabel.take(1).uppercase(),
                                                                        fontWeight = FontWeight.Bold,
                                                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                    )
                                                                }
                                                            }
                                                        }
                                                        Text(
                                                            appLabel + detail,
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            textAlign = TextAlign.Center,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        if (rowApps.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        if (state.parent && state.settings.has("boundary") &&
                            checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != 0
                        ) {
                            var showSchoolLocationDisclosure by remember { mutableStateOf(false) }
                            if (showSchoolLocationDisclosure) {
                                AlertDialog(
                                    onDismissRequest = { showSchoolLocationDisclosure = false },
                                    title = { Text(org.kidsphone.BACKGROUND_LOCATION_DISCLOSURE_TITLE, fontWeight = FontWeight.Bold) },
                                    text = {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(org.kidsphone.BACKGROUND_LOCATION_DISCLOSURE_BODY)
                                            Text(
                                                org.kidsphone.BACKGROUND_LOCATION_DISCLOSURE_NOTE,
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                    },
                                    confirmButton = {
                                        Button(onClick = {
                                            showSchoolLocationDisclosure = false
                                            if (snapshot().parent) {
                                                permissions.launch(
                                                    arrayOf(
                                                        android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                                        android.Manifest.permission.ACCESS_FINE_LOCATION,
                                                    )
                                                )
                                            }
                                        }) { Text("Continue") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { showSchoolLocationDisclosure = false }) {
                                            Text("Not Now")
                                        }
                                    },
                                )
                            }
                            TextButton(onClick = {
                                if (snapshot().parent) showSchoolLocationDisclosure = true
                            }) { Text("Enable local school zone check") }
                        }
                        if (notice.isNotEmpty()) Text(notice, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
