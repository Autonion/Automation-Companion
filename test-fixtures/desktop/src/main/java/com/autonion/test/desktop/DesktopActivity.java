package com.autonion.test.desktop;

import android.app.Activity;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;

/** Disposable emulator only. Each connection gets one fixed byte, with no input or credentials. */
public final class DesktopActivity extends Activity implements NsdManager.RegistrationListener {
    private NsdManager nsd;
    private ServerSocket listener;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (!Build.MODEL.startsWith("sdk") || checkSelfPermission(android.Manifest.permission.ACCESS_LOCAL_NETWORK) != 0) {
            finish();
            return;
        }
        NsdServiceInfo service = new NsdServiceInfo();
        service.setServiceName("Autonion Test " + getIntent().getLongExtra("run", 0));
        service.setServiceType("_myautomation._tcp");
        try {
            listener = new ServerSocket(0);
            listener.setSoTimeout(60000);
        } catch (IOException error) {
            finish();
            return;
        }
        new Thread(() -> {
            try (ServerSocket server = listener) {
                while (!server.isClosed()) {
                    try (Socket socket = server.accept()) {
                        socket.getOutputStream().write('D');
                    }
                }
            } catch (IOException ignored) { /* stopped or timed out */ }
        }, "TestDesktop").start();
        service.setPort(listener.getLocalPort());
        service.setAttribute("device_id", "test-picker");
        service.setAttribute("host", "192.0.2.12");
        service.setAttribute("tls_sha256", "b".repeat(64));
        nsd = getSystemService(NsdManager.class);
        nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, this);
    }

    @Override protected void onDestroy() {
        if (listener != null) try { listener.close(); } catch (IOException ignored) {}
        if (nsd != null) nsd.unregisterService(this);
        super.onDestroy();
    }
    @Override public void onServiceRegistered(NsdServiceInfo info) { Log.i("TestDesktop", "Advertising"); }
    @Override public void onRegistrationFailed(NsdServiceInfo info, int error) {
        nsd = null;
        Log.e("TestDesktop", "Registration failed " + error);
    }
    @Override public void onUnregistrationFailed(NsdServiceInfo info, int error) {}
    @Override public void onServiceUnregistered(NsdServiceInfo info) {}
}
