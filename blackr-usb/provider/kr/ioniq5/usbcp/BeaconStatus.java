package kr.ioniq5.usbcp;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/** Publishes a hint only for an explicitly disabled AP reported by the owned hostapd. */
final class BeaconStatus {
    private final File marker;
    private String candidate;
    private long first, last, written;

    BeaconStatus(File marker) { this.marker = marker; }

    void sample(String state, String iface, int index, int pid, long now) {
        if (!"DISABLED".equals(state)) {
            candidate = null;
            return;
        }
        String key = iface + " " + index + " " + pid;
        if (!key.equals(candidate) || now < last || now - last > 3000) {
            candidate = key;
            first = now;
            written = -1;
        }
        last = now;
        if (now - first < 5000 || (written >= 0 && now - written < 10000)) return;
        try {
            File next = new File(marker.getParentFile(), marker.getName() + ".next");
            if (!marker.getAbsoluteFile().equals(marker.getCanonicalFile()) ||
                !next.getAbsoluteFile().equals(next.getCanonicalFile())) return;
            FileOutputStream stream = new FileOutputStream(next);
            try { stream.write((key + " " + now / 1000 + "\n").getBytes("US-ASCII")); }
            finally { stream.close(); }
            if (next.renameTo(marker)) written = now;
        } catch (IOException ignored) { /* the AP can keep serving without the recovery hint */ }
    }
}
