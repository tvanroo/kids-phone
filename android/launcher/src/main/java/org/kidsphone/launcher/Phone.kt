package org.kidsphone.launcher

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import org.kidsphone.defaultDialPad

internal fun Activity.openPhone() {
    val route=runCatching { defaultDialPad() }.getOrNull()
    // Preserve Android's dialer selection when the default is unavailable.
    if(route!=null && runCatching { startActivity(route) }.isSuccess)return
    runCatching { startActivity(Intent(Intent.ACTION_DIAL)) }.onFailure {
        Toast.makeText(this,"Phone unavailable. Ask a parent to check the Phone app.",Toast.LENGTH_LONG).show()
    }
}
