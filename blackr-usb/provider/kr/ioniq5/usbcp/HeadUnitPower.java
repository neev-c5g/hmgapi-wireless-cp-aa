// SPDX-License-Identifier: AGPL-3.0-or-later
package kr.ioniq5.usbcp;

import android.os.Looper;
import android.os.Handler;
import android.os.SystemClock;
import com.hkmc.bcm.BCMPowerListener;
import com.hkmc.bcm.BCMDoorListener;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileOutputStream;

/** Observe BCM ignition and driver-door events through the OEM listeners. */
public final class HeadUnitPower {
    private static final File STATE = new File("/data/local/tmp/neev_usb_wifi/door-power-state");
    private static final File NEXT = new File("/data/local/tmp/neev_usb_wifi/door-power-state.new");
    private static final RetainedPower policy = new RetainedPower();
    private static final PowerInputTrace trace = new PowerInputTrace();
    private static final PowerTraceFile traceFile = new PowerTraceFile(
        new File("/data/local/tmp/neev_usb_wifi/power-input.log"));
    private static Object bcm, context;
    private static boolean powerRegistered, doorRegistered;
    private static String registration = "";
    private static Handler handler;
    private static String boot, previous = "";
    private static long durableDecision = -1;
    private static volatile Thread registrationThread;

    private static long now() { return SystemClock.elapsedRealtimeNanos(); }
    private static String line(File f) throws Exception {
        if (!f.getCanonicalFile().equals(f.getAbsoluteFile()) || !f.isFile() || f.length() > 512)
            throw new IllegalStateException();
        BufferedReader r = new BufferedReader(new FileReader(f));
        try { String s = r.readLine(); if (s == null || r.readLine() != null) throw new IllegalStateException(); return s; }
        finally { r.close(); }
    }
    private static void restore() {
        try {
            String[] fields = line(STATE).split(" ");
            if (fields.length != 6 || !PowerLatch.validBoot(fields[3]) || !fields[4].matches("[1-9][0-9]{0,17}")) return;
            long time = Long.parseLong(fields[4]);
            long current = now();
            if (!boot.equals(fields[3])) {
                policy.restorePreviousBoot(fields[1], fields[5], current);
            } else if (time <= current) {
                policy.restore(fields[1], time, fields[5]);
            }
        } catch (Exception ignored) { }
    }
    private static void changed(Runnable observation) {
        handler.post(new Runnable() { public void run() {
            observation.run(); publishOrExit();
        }});
    }
    private static void connect() throws Exception {
        if (context == null) {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object activity = thread.getMethod("systemMain").invoke(null);
            context = thread.getMethod("getSystemContext").invoke(activity);
        }
        Class<?> type = Class.forName("com.hkmc.bcm.BCMManager");
        if (bcm == null) bcm = type.getConstructor(Class.forName("android.content.Context")).newInstance(context);
        registrationThread = Thread.currentThread();
        try {
            if (!powerRegistered) {
                type.getMethod("addPowerListener", BCMPowerListener.class).invoke(bcm, new BCMPowerListener() {
                    public void onIgnitionChanged(final boolean on) {
                        final boolean live = Thread.currentThread() != registrationThread;
                        final long time = now();
                        changed(new Runnable() { public void run() {
                            trace.ignition(on, live, time);
                            policy.ignition(on, live, time);
                        }});
                    }
                });
                powerRegistered = true;
            }
            if (!doorRegistered) {
                type.getMethod("addDoorListener", BCMDoorListener.class).invoke(bcm, new BCMDoorListener() {
                    public void onDoorStateChanged(int which, int value) { observeDoor(which, value); }
                    public void onDoorStateChanged(int which, boolean opened) { observeDoor(which, opened ? 1 : 0); }
                });
                doorRegistered = true;
            }
        } finally { registrationThread = null; }
    }
    private static void observeDoor(final int which, final int value) {
        final boolean live = Thread.currentThread() != registrationThread;
        final long time = now();
        changed(new Runnable() { public void run() {
            trace.door(which, value, time);
            policy.door(which, value, live, time);
        }});
    }
    private static void publish() throws Exception {
        for (File f : new File[]{STATE, NEXT})
            if (!f.getCanonicalFile().equals(f.getAbsoluteFile()) || (f.exists() && !f.isFile()))
                throw new IllegalStateException();
        // Six fields. Heartbeat time is separate from the stable decision time:
        // refreshing a sample must not let an old ON override a newer OFF.
        String value = (SystemClock.elapsedRealtime()/1000) + " " + policy.state + " unknown " +
            boot + " " + policy.decisionNanos + " " + policy.reason + "\n";
        FileOutputStream out = new FileOutputStream(NEXT);
        try {
            out.write(value.getBytes("US-ASCII"));
            if (durableDecision != policy.decisionNanos) out.getFD().sync();
        } finally { out.close(); }
        if (!NEXT.renameTo(STATE)) throw new IllegalStateException();
        durableDecision = policy.decisionNanos;
        String change = policy.state + ":" + policy.reason + ":" + policy.decisionNanos;
        if (!previous.equals(change)) {
            System.out.println("AP_POWER_OBSERVED state=" + change); previous = change;
        }
        String input=trace.summary(now(),policy.state,policy.reason,policy.decisionNanos);
        if(input!=null)traceFile.append(input);
    }
    private static void publishOrExit() {
        try { publish(); } catch (Exception unwritable) { System.exit(3); }
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 0 || android.os.Process.myUid() != 0 ||
                !Provider.PRODUCT.equals(Provider.property("ro.build.product")) ||
                !"tcc803x".equals(Provider.property("ro.board.platform"))) return;
        boot = line(new File("/proc/sys/kernel/random/boot_id"));
        if (!boot.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) return;
        restore();
        if (Looper.myLooper() == null) Looper.prepareMainLooper();
        handler = new Handler(Looper.getMainLooper());
        handler.post(new Runnable() {
            public void run() {
                if (!powerRegistered || !doorRegistered) {
                    try { connect(); } catch (Throwable unavailable) { /* retry the missing listener */ }
                    String status = "ignition=" + (powerRegistered ? "REGISTERED" : "UNAVAILABLE")
                            + " door=" + (doorRegistered ? "REGISTERED" : "UNAVAILABLE");
                    if (!status.equals(registration)) {
                        System.out.println("AP_BCM_INPUT " + status);
                        registration = status;
                    }
                }
                publishOrExit(); handler.postDelayed(this, 2000);
            }
        });
        Looper.loop();
    }
}
