package org.example.windowmarker;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;

/** A solid square with no input, network or storage access. */
public final class Marker extends Activity {
    private View marker;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        marker = new View(this);
        marker.setBackgroundColor(Color.MAGENTA);
        LayoutParams params = new LayoutParams(48, 48, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.OPAQUE);
        params.setTitle("KidsWindowTestMarker");
        getSystemService(WindowManager.class).addView(marker, params);
    }

    @Override public void onDestroy() {
        if (marker != null && marker.isAttachedToWindow())
            getSystemService(WindowManager.class).removeViewImmediate(marker);
        super.onDestroy();
    }
}
