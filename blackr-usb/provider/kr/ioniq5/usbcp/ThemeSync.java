package kr.ioniq5.usbcp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import hmgapi.hook.Points;
import java.lang.reflect.Method;

/** Keep the stock CarPlay appearance request aligned with the head unit theme. */
final class ThemeSync {
    private static final String NIGHT = "dipo.carplay.night_mode";
    private final ModContext mod;
    private final LoadedApp app;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Method nightMethod;
    private volatile Object session;

    private ThemeSync(ModContext mod, LoadedApp app) {
        this.mod = mod;
        this.app = app;
        nightMethod = Points.method(app.classLoader, NIGHT);
    }

    static void install(ModContext mod, LoadedApp app) {
        try { new ThemeSync(mod, app).start(); }
        catch (Throwable t) { mod.log("USB_CP_THEME unavailable=" + t.getClass().getSimpleName()); }
    }

    private Boolean night() {
        int value = app.context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        if (value == Configuration.UI_MODE_NIGHT_YES) return Boolean.TRUE;
        if (value == Configuration.UI_MODE_NIGHT_NO) return Boolean.FALSE;
        return null;
    }

    private void start() {
        mod.hook(app.classLoader, NIGHT, new MethodHook() {
            protected void beforeHookedMethod(Param p) {
                if (!mod.enabled()) return;
                Boolean value = night();
                if (value != null) p.args[0] = value;
            }
        });
        mod.hook(app.classLoader, "dipo.carplay.session_started", new MethodHook() {
            protected void afterHookedMethod(Param p) {
                if (p.getThrowable() == null && mod.enabled()) {
                    session = p.thisObject;
                    handler.post(new Runnable() { public void run() { update(); } });
                }
            }
        });
        mod.hook(app.classLoader, "dipo.carplay.session_finalized", new MethodHook() {
            protected void beforeHookedMethod(Param p) { if (session == p.thisObject) session = null; }
        });
        app.context.registerReceiver(new BroadcastReceiver() {
            public void onReceive(Context c, Intent i) { handler.post(new Runnable() { public void run() { update(); } }); }
        }, new IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED));
        mod.log("USB_CP_THEME ready");
    }

    private void update() {
        Object target = session;
        Boolean value = night();
        if (!mod.enabled() || target == null || value == null) return;
        try {
            Object result = nightMethod.invoke(target, value);
            mod.log("USB_CP_THEME night=" + value + " result=" + String.valueOf(result));
        } catch (Throwable t) { mod.log("USB_CP_THEME send_failed=" + t.getClass().getSimpleName()); }
    }
}
