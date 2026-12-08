package kr.ioniq5.usbbridge;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import hmgapi.hook.ModEntry;
import hmgapi.hook.Points;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Adapt the existing iAP2 Wi-Fi configuration to the separately owned USB AP.
 * The official wireless mod owns Bluetooth, navigation and session lifecycle.
 */
public final class UsbWifiBridge extends ModEntry {
    private static final String DIPO = "com.daudio.app.dipo";
    private static final String IAP2 = "com.tcc.iap2server";
    // Driver, hostapd and DHCP can take longer than five seconds at cold start.
    private static final long AP_READY_WINDOW_MS = 20000;
    private final AtomicLong request = new AtomicLong();
    private volatile ApClient client;
    private ModContext mod;
    private LoadedApp app;
    private Handler main;

    @Override public void appLoaded(final ModContext m, final LoadedApp loaded) throws Throwable {
        if (DeviceProjectionRows.install(m, loaded)) return;
        if (DIPO.equals(loaded.packageName)) {
            m.nativePatch(loaded, "libCarPlayCoreUtils.so");
            return;
        }
        if (!IAP2.equals(loaded.packageName) || loaded.context == null) return;
        if (android.os.Process.myUid() != 1000) {
            throw new IllegalStateException("USB_WIFI_BRIDGE_WRONG_UID");
        }
        Points.method(loaded.classLoader, "iap2.service.usbcp_send_wifi");
        Points.method(loaded.classLoader, "iap2.service.usbcp_send_config");
        mod = m;
        app = loaded;
        main = new Handler(Looper.getMainLooper());
        startClient();
        MethodHook sessionBoundary = new MethodHook() {
            @Override protected void beforeHookedMethod(Param p) {
                request.incrementAndGet();
            }
        };
        m.hook(loaded.classLoader, "iap2.service.receive_connect", sessionBoundary);
        m.hook(loaded.classLoader, "iap2.service.receive_disconnect", sessionBoundary);
        m.hook(loaded.classLoader, "iap2.service.on_destroy", sessionBoundary);
        m.hook(loaded.classLoader, "iap2.service.usbcp_send_wifi", new MethodHook() {
            @Override protected void beforeHookedMethod(Param p) {
                try {
                    if (!m.enabled()) return;
                    int component = component();
                    if (!wireless(component)) return;
                    p.setResult(null);
                    send(p.thisObject, request.incrementAndGet(), component,
                            SystemClock.elapsedRealtime() + AP_READY_WINDOW_MS);
                } catch (Throwable error) {
                    m.log("USB_WIFI_BRIDGE_SEND_SETUP_FAILED");
                }
            }
        });
    }

    private synchronized void startClient() {
        if (client != null) return;
        ApClient next = new ApClient(new ApClient.Listener() {
            public void changed(Snapshot before, Snapshot after) {}
        });
        client = next;
        next.start();
    }

    private int component() {
        return ((Number) Points.call(app.classLoader, "iap2.service.get_component", null)).intValue();
    }

    private static boolean wireless(int component) {
        return component == 4 || component == 5;
    }

    private void send(final Object service, final long token, final int component, final long deadline) {
        try {
            if (!mod.enabled() || token != request.get() || component() != component) return;
            if (SystemClock.elapsedRealtime() >= deadline) {
                mod.log("USB_WIFI_BRIDGE_AP_UNAVAILABLE");
                return;
            }
            ApClient active = client;
            Snapshot snapshot = active == null ? null : active.current();
            if (snapshot == null) {
                main.postDelayed(new Runnable() {
                    public void run() { send(service, token, component, deadline); }
                }, 250);
                return;
            }
            // Snapshot only accepts the verified 5 GHz channel 36 AP.
            Object result = Points.call(app.classLoader, "iap2.service.usbcp_send_config",
                    service, snapshot.ssid, true, snapshot.password, true, 2, true, 36);
            mod.log(Boolean.TRUE.equals(result) ? "USB_WIFI_BRIDGE_SENT" : "USB_WIFI_BRIDGE_SEND_FAILED");
        } catch (Throwable error) {
            mod.log("USB_WIFI_BRIDGE_SESSION_GONE");
        }
    }

    @Override public synchronized void onEnabled(ModContext m, boolean enabled) {
        request.incrementAndGet();
        if (!enabled) {
            if (client != null) client.stop();
            client = null;
        } else if (app != null && IAP2.equals(app.packageName)) {
            startClient();
        }
    }
}
