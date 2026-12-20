package org.kidsphone.agent

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import android.widget.TextView

/** Separate, disposable test APK. Displays no device data. */
class BudgetFixtureActivity: Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(TextView(this).apply { text="Foreground budget fixture" })
    }
}
