// ApCred <file>: the stock CarPlay Wi-Fi network as Android's Wi-Fi service gives it to the stock apps
// (WifiManager.getWifiApConfiguration: ConnectivitySSID / ConnectivityPSK on this head unit, else
// SSID / preSharedKey), written to <file> (mode 600, line 1 the SSID, line 2 the password).
// Run as root: CLASSPATH=apcred.jar app_process /system/bin ApCred <file>.
// Prints one line: "OK <source> ssid=<length> psk=<length>" or "ERR <why>". Never the values.
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;

public final class ApCred {
    public static void main(String[] a) {
        try {
            if (a.length != 1) { System.out.println("ERR usage: ApCred <file>"); System.exit(2); }
            Object binder = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "wifi");
            if (binder == null) { System.out.println("ERR no wifi service"); System.exit(3); }
            Object wifi = Class.forName("android.net.wifi.IWifiManager$Stub")
                    .getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
            Object c = wifi.getClass().getMethod("getWifiApConfiguration").invoke(wifi);
            if (c == null) { System.out.println("ERR no AP configuration"); System.exit(4); }
            String src = "connectivity", ssid = field(c, "ConnectivitySSID"), psk = field(c, "ConnectivityPSK");
            if (!valid(ssid, 1, 32) || !valid(psk, 8, 63)) {
                src = "ap"; ssid = field(c, "SSID"); psk = field(c, "preSharedKey");
            }
            if (!valid(ssid, 1, 32) || !valid(psk, 8, 63)) { System.out.println("ERR no usable SSID/password"); System.exit(5); }
            File f = new File(a[0]), t = new File(a[0] + ".tmp");
            t.delete();
            FileOutputStream o = new FileOutputStream(t);
            try { o.write((ssid + "\n" + psk + "\n").getBytes("US-ASCII")); o.getFD().sync(); } finally { o.close(); }
            t.setReadable(false, false); t.setReadable(true, true); t.setWritable(false, false); t.setWritable(true, true);
            if (!t.renameTo(f)) { t.delete(); System.out.println("ERR can't write " + a[0]); System.exit(6); }
            System.out.println("OK " + src + " ssid=" + ssid.length() + " psk=" + psk.length());
        } catch (Throwable e) {
            Throwable r = e.getCause() != null ? e.getCause() : e;
            System.out.println("ERR " + r.getClass().getName());
            System.exit(1);
        }
    }

    static String field(Object o, String name) {
        try { Field f = o.getClass().getField(name); Object v = f.get(o); return v instanceof String ? (String) v : null; }
        catch (Throwable t) { return null; }
    }

    /** printable ASCII only (it goes into a hostapd config line), length lo..hi */
    static boolean valid(String s, int lo, int hi) {
        if (s == null || s.length() < lo || s.length() > hi) return false;
        for (int i = 0; i < s.length(); i++) { char ch = s.charAt(i); if (ch < 32 || ch > 126) return false; }
        return true;
    }
}
