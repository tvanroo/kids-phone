package org.kidsphone.launcher

import android.app.Activity
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import org.kidsphone.defaultDialPad
import org.kidsphone.protectFamilyScreen

internal fun Activity.openPhone() {
    val route=runCatching { defaultDialPad() }.getOrNull()
    // Preserve Android's dialer selection when the default is unavailable.
    if(route!=null && runCatching { startActivity(route) }.isSuccess)return
    runCatching { startActivity(Intent(Intent.ACTION_DIAL)) }.onFailure {
        Toast.makeText(this,"Phone unavailable. Ask a parent to check the Phone app.",Toast.LENGTH_LONG).show()
    }
}

class SmsRolePrompt : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.protectFamilyScreen()
        val roles = getSystemService(RoleManager::class.java)
        val eligible = runCatching {
            snapshot().parent &&
                roles.isRoleAvailable(RoleManager.ROLE_SMS) &&
                packageManager.getReceiverInfo(ComponentName(this, Inbox::class.java), 0).enabled
        }.getOrDefault(false)
        if (!eligible) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        if (roles.isRoleHeld(RoleManager.ROLE_SMS)) {
            setResult(RESULT_OK)
            finish()
            return
        }
        if (savedInstanceState == null) {
            @Suppress("DEPRECATION")
            val launched = runCatching {
                startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_SMS), 1)
            }.isSuccess
            if (!launched) {
                setResult(RESULT_CANCELED)
                finish()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 1) return
        val held = runCatching {
            getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_SMS)
        }.getOrDefault(false)
        setResult(if (held) RESULT_OK else RESULT_CANCELED)
        finish()
    }
}
