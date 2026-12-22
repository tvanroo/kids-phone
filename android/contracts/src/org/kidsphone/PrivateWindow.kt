package org.kidsphone

import android.view.Window
import android.view.WindowManager

/** Apply before drawing the first frame, including during direct boot. */
fun Window.protectFamilyScreen() {
    addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    setHideOverlayWindows(true)
}
