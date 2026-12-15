// ApName: this head unit's own AP name, "Hyundai_" and 6 letters/digits, the same on every boot.
// Made from the head unit's serial number (ro.serialno; else its Bluetooth address ro.btaddr):
// SHA-256 of it, the first 4 bytes as a number, in base 36 (0-9, A-Z), 6 places. A different head
// unit gives a different name (2,176,782,336 possible), a replaced head unit a new one.
// Prints the name, or "ERR <why>". Run: CLASSPATH=apcred.jar app_process /system/bin ApName
import java.security.MessageDigest;

public final class ApName {
    static final String PREFIX = "Hyundai_";
    static final String DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    public static void main(String[] a) {
        try {
            String id = a.length > 0 ? a[0] : prop("ro.serialno");
            if (id == null || id.trim().isEmpty() || id.matches("0*")) id = prop("ro.btaddr");
            if (id == null || id.trim().isEmpty()) { System.out.println("ERR no serial number or Bluetooth address"); System.exit(2); }
            System.out.println(name(id.trim()));
        } catch (Throwable t) {
            System.out.println("ERR " + t.getClass().getName());
            System.exit(1);
        }
    }

    static String name(String id) throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-256").digest(("wifi-dongle-ap:" + id).getBytes("UTF-8"));
        long v = ((h[0] & 0xffL) << 24) | ((h[1] & 0xffL) << 16) | ((h[2] & 0xffL) << 8) | (h[3] & 0xffL);
        char[] c = new char[6];
        for (int i = 5; i >= 0; i--) { c[i] = DIGITS.charAt((int) (v % 36)); v /= 36; }
        return PREFIX + new String(c);
    }

    static String prop(String k) throws Exception {
        return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, k);
    }
}
