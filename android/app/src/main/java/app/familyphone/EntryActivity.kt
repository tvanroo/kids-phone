package app.familyphone

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.kidsphone.agent.Admin

internal val FamilyPhoneColors = lightColorScheme(
    primary = Color(0xFF004541),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD5ECEA),
    onPrimaryContainer = Color(0xFF00322E),
    secondary = Color(0xFF3E6360),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD5ECEA),
    onSecondaryContainer = Color(0xFF00322E),
    background = Color(0xFFF4F7F6),
    onBackground = Color(0xFF141D1C),
    surface = Color.White,
    onSurface = Color(0xFF141D1C),
    surfaceVariant = Color(0xFFEAF1EF),
    onSurfaceVariant = Color(0xFF4F5D5B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7FAF9),
    surfaceContainer = Color(0xFFF2F6F5),
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE6EEEC),
    outline = Color(0xFFCBD5D3),
)

internal fun setChildHomeEnabled(ctx: Context, enabled: Boolean) {
    val home = ComponentName(ctx.packageName, "org.kidsphone.launcher.Home")
    val desired = if (enabled) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    } else {
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }
    if (ctx.packageManager.getComponentEnabledSetting(home) != desired) {
        ctx.packageManager.setComponentEnabledSetting(
            home,
            desired,
            PackageManager.DONT_KILL_APP,
        )
    }
}

class EntryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dpm = getSystemService(DevicePolicyManager::class.java)
        val isOwner = dpm?.isDeviceOwnerApp(packageName) == true
        val hasChildPairing = getSharedPreferences("private", Context.MODE_PRIVATE).contains("hosts") ||
            getSharedPreferences("kids_phone", Context.MODE_PRIVATE).contains("hosts")
        val savedRole = ParentPrefs.role(this)

        when {
            isOwner || hasChildPairing || savedRole == "child" -> {
                openChildMode()
                return
            }
            savedRole == "parent" || ParentPrefs.session(this) != null -> {
                openParentMode()
                return
            }
        }

        setContent {
            MaterialTheme(colorScheme = FamilyPhoneColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .systemBarsPadding()
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            "Family Phone",
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "One app for the whole family. Choose how this phone will be used.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(24.dp))
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    "Parent phone",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "Manage unlimited kids phones, approve apps and requests with in-app notifications, and manage your Family Phone plan.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(
                                    onClick = {
                                        ParentPrefs.setRole(this@EntryActivity, "parent")
                                        openParentMode()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                ) {
                                    Text(
                                        "This is a Parent phone",
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    "Child's phone",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "Set up Kids Mode, screen time limits, and approved apps on this phone.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = {
                                        ParentPrefs.setRole(this@EntryActivity, "child")
                                        openChildMode()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text(
                                        "This is a Child’s phone",
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun openParentMode() {
        setChildHomeEnabled(this, false)
        val allowShots = intent.getBooleanExtra("allowDebugScreenshots", false)
        startActivity(
            Intent(this, ParentConsoleActivity::class.java)
                .putExtra("allowDebugScreenshots", allowShots),
        )
        finish()
    }

    private fun openChildMode() {
        setChildHomeEnabled(this, true)
        val allowShots = intent.getBooleanExtra("allowDebugScreenshots", false)
        startActivity(
            Intent().setClassName(packageName, "org.kidsphone.agent.Main")
                .putExtra("allowDebugScreenshots", allowShots),
        )
        finish()
    }
}
