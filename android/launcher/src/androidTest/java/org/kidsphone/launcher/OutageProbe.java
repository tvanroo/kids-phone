package org.kidsphone.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import java.io.IOException;
// Android Emulator host loopback alias. Use raw IPv4 bytes to keep DNS out of the test.
import java.net.InetSocketAddress;
import java.net.Socket;

/** Separate test UID with no access to the target application's Kotlin runtime. */
public final class OutageProbe extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (Build.VERSION.SDK_INT < 34 || !Build.MODEL.contains("sdk") ||
                !"org.kidsphone.launcher.test".equals(context.getPackageName()) ||
                !"org.kidsphone.agent".equals(getSentFromPackage()) ||
                context.getPackageManager().checkSignatures(getSentFromUid(), Process.myUid())
                        != PackageManager.SIGNATURE_MATCH) return;
        PendingResult pending = goAsync();
        new Thread(() -> {
            boolean connected = false;
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(java.net.InetAddress.getByAddress(new byte[]{10, 0, 2, 2}), 18468), 1500);
                connected = true;
                socket.setSoTimeout(1500);
                pending.setResultCode(socket.getInputStream().read() == 75 ? 1 : 3);
            } catch (IOException failure) {
                pending.setResultCode(connected ? 3 : 2);
            } finally {
                pending.finish();
            }
        }).start();
    }
}
