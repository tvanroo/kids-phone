package org.kidsphone.agent;

import android.app.Service;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.VpnService;
import android.os.*;
import java.io.*;
import java.util.concurrent.*;

/** Emulator-only VPN. Echo exactly the fixture datagrams and discard everything else. */
public final class TestTunnel extends VpnService {
    private ParcelFileDescriptor tunnel;
    private final class Local extends Binder {
        TestTunnel service() { return TestTunnel.this; }
    }
    @Override public IBinder onBind(Intent intent) {
        return "fixture".equals(intent.getAction()) ? new Local() : super.onBind(intent);
    }

    private synchronized void change(boolean up) throws Exception {
        if (tunnel != null) {
            tunnel.close();
            tunnel = null;
        }
        if (!up) return;
        ParcelFileDescriptor fd = new Builder().setSession("Disposable test")
                .addAllowedApplication("org.kidsphone.launcher.test")
                .addAddress("192.0.2.2", 32).addRoute("0.0.0.0", 0)
                .addAddress("2001:db8::2", 128).addRoute("::", 0)
                .setBlocking(true).establish();
        if (fd == null) throw new IOException("VPN unavailable");
        tunnel = fd;
        new Thread(() -> echo(fd), "fixture-echo").start();
    }

    private static void echo(ParcelFileDescriptor fd) {
        try (FileInputStream in = new FileInputStream(fd.getFileDescriptor());
             FileOutputStream out = new FileOutputStream(fd.getFileDescriptor())) {
            byte[] peer4 = java.net.InetAddress.getByName("192.0.2.1").getAddress();
            byte[] peer6 = java.net.InetAddress.getByName("2001:db8::1").getAddress();
            byte[] packet = new byte[2048];
            while (true) {
                int n = in.read(packet);
                if (n < 0) break;
                boolean v4 = n == 29 && packet[0] == 0x45 && packet[9] == 17;
                boolean v6 = n == 49 && (packet[0] & 0xf0) == 0x60 && packet[6] == 17;
                if (!v4 && !v6) continue;
                int udp = v4 ? 20 : 40;
                byte[] peer = v4 ? peer4 : peer6;
                if (!java.util.Arrays.equals(packet, udp-peer.length, udp, peer, 0, peer.length)) continue;
                if (packet[udp+2] != 0x48 || packet[udp+3] != 0x25 || packet[udp+8] != 81) continue;
                // Swap endpoints only. The payload and checksum sums stay unchanged.
                swap(packet, v4 ? 12 : 8, v4 ? 4 : 16);
                swap(packet, udp, 2);
                out.write(packet, 0, n);
            }
        } catch (IOException ignored) {
            // Closing the interface stops the reader. The peer verifies each expected echo.
        }
    }
    private static void swap(byte[] p, int start, int width) {
        for (int i = start; i < start + width; i++) {
            byte temp = p[i];
            p[i] = p[i+width];
            p[i+width] = temp;
        }
    }
    @Override public synchronized void onDestroy() {
        if (tunnel != null) try { tunnel.close(); } catch (IOException ignored) {}
        super.onDestroy();
    }

    /** Keep the VPN itself protected by BIND_VPN_SERVICE. Only the signed Agent controls it. */
    public static final class Control extends Service implements ServiceConnection {
        private final CompletableFuture<TestTunnel> service = new CompletableFuture<>();
        private boolean bound;
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service.complete(((Local) binder).service());
        }
        @Override public void onServiceDisconnected(ComponentName name) {}
        @Override public IBinder onBind(Intent request) {
            if (!Build.MODEL.contains("sdk") || !"org.kidsphone.agent.test".equals(getPackageName()))
                return null;
            bound = bindService(new Intent(this, TestTunnel.class).setAction("fixture"), this, BIND_AUTO_CREATE);
            if (!bound) return null;
            return new Binder() {
                @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                        throws RemoteException {
                    if ((code != FIRST_CALL_TRANSACTION && code != FIRST_CALL_TRANSACTION+1) || reply == null)
                        return super.onTransact(code, data, reply, flags);
                    data.enforceInterface(Control.class.getName());
                    int uid = Binder.getCallingUid();
                    PackageManager pm = getPackageManager();
                    try {
                        if (uid != pm.getPackageUid("org.kidsphone.agent", 0) ||
                                pm.checkSignatures(uid, android.os.Process.myUid()) != PackageManager.SIGNATURE_MATCH)
                            throw new SecurityException();
                    } catch (PackageManager.NameNotFoundException e) { throw new SecurityException(); }
                    long identity = Binder.clearCallingIdentity();
                    try {
                        if (code == FIRST_CALL_TRANSACTION) {
                            service.get(5, TimeUnit.SECONDS).change(data.readBoolean());
                        } else {
                            pm.setComponentEnabledSetting(new ComponentName(Control.this, TestTunnel.class),
                                data.readBoolean() ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT :
                                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                                PackageManager.DONT_KILL_APP);
                        }
                        reply.writeNoException();
                    } catch (Exception failure) {
                        reply.writeException(new IllegalStateException(failure.getClass().getSimpleName()));
                    } finally { Binder.restoreCallingIdentity(identity); }
                    return true;
                }
            };
        }
        @Override public void onDestroy() {
            if (bound) unbindService(this);
            super.onDestroy();
        }
    }
}
