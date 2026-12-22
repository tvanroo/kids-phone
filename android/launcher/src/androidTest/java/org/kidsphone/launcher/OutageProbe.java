package org.kidsphone.launcher;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.DatagramPacket;
import java.net.DatagramSocket;

/** Separate test UID with no access to the target application's Kotlin runtime. */
public final class OutageProbe extends Service {
    @Override public IBinder onBind(Intent intent) {
        if (!Build.MODEL.contains("sdk") || !"org.kidsphone.launcher.test".equals(getPackageName()))
            return null;
        return new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                    throws RemoteException {
                if ((code != FIRST_CALL_TRANSACTION && code != FIRST_CALL_TRANSACTION+1) || reply == null)
                    return super.onTransact(code, data, reply, flags);
                data.enforceInterface(OutageProbe.class.getName());
                // Check every transaction, even if the original caller passed its binder on.
                int caller = Binder.getCallingUid();
                PackageManager pm = getPackageManager();
                try {
                    if (caller == Process.myUid() || caller != pm.getPackageUid("org.kidsphone.agent", 0)
                            || pm.checkSignatures(caller, Process.myUid()) != PackageManager.SIGNATURE_MATCH)
                        throw new SecurityException();
                } catch (PackageManager.NameNotFoundException e) {
                    throw new SecurityException();
                }
                long identity = Binder.clearCallingIdentity();
                try {
                    if (code == FIRST_CALL_TRANSACTION+1) {
                        int mask = (echo("192.0.2.1") ? 1 : 0) | (echo("2001:db8::1") ? 2 : 0);
                        reply.writeNoException();
                        reply.writeInt(mask);
                        return true;
                    }
                    int result = probe();
                    if (datagram() != result) result = 3;
                    reply.writeNoException();
                    reply.writeInt(result);
                    return true;
                } finally {
                    Binder.restoreCallingIdentity(identity);
                }
            }
        };
    }

    private static boolean echo(String address) {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByName(address), 18469));
            socket.setSoTimeout(1200);
            socket.send(new DatagramPacket(new byte[]{81}, 1));
            DatagramPacket response = new DatagramPacket(new byte[2], 2);
            socket.receive(response);
            return response.getLength() == 1 && response.getData()[0] == 81;
        } catch (IOException failure) { return false; }
    }

    private static int datagram() {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[]{10, 0, 2, 2}), 18468));
            socket.setSoTimeout(1500);
            socket.send(new DatagramPacket(new byte[]{66}, 1));
            DatagramPacket response = new DatagramPacket(new byte[2], 2);
            socket.receive(response);
            return response.getLength() == 1 && response.getData()[0] == 75 ? 1 : 3;
        } catch (IOException failure) {
            // The host also counts inbound packets to distinguish a dropped reply from a blocked send.
            return 2;
        }
    }

    private static int probe() {
        boolean connected = false;
        try (Socket socket = new Socket()) {
            // Fixed emulator host loopback alias. No DNS or caller-supplied endpoint.
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[]{10, 0, 2, 2}), 18468), 1500);
            connected = true;
            socket.setSoTimeout(1500);
            return socket.getInputStream().read() == 75 ? 1 : 3;
        } catch (IOException failure) {
            return connected ? 3 : 2;
        }
    }
}
