// SPDX-License-Identifier: AGPL-3.0-or-later
package kr.ioniq5.usbcp;

import java.io.File;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.io.PrintStream;

/** Bind AP operations to one supported USB device, including its concurrent netdevs. */
public final class SafeInterface {
    private static final class Result {
        final String line, reason;
        Result(String line, String reason) { this.line = line; this.reason = reason; }
        static Result rejected(String reason) { return new Result(null, reason); }
    }

    private static final class IndexFailure extends IOException {
        final String reason;
        IndexFailure(String reason) { this.reason = reason; }
    }

    private static final class ProbeProgress {
        String stage = "VERIFY";
    }

    static String readIndex(File root, String iface) throws Exception {
        String value;
        try {
            BufferedReader reader = new BufferedReader(new FileReader(new File(root, "sys/class/net/" + iface + "/ifindex")));
            try { value = reader.readLine(); } finally { reader.close(); }
        } catch (IOException unreadable) { throw new IndexFailure("IFINDEX_UNREADABLE"); }
        if (!UsbIds.asciiDecimal(value, 10) || value.charAt(0) == '0') throw new IndexFailure("IFINDEX_INVALID");
        return value;
    }
    static String busdev(UsbIds.Identity identity) throws Exception {
        if (!identity.method.equals("ancestry")) return identity.busdev;
        File d = new File(identity.path);
        return UsbIds.decimal(new File(d,"busnum")) + "-" + UsbIds.decimal(new File(d,"devnum"));
    }
    public static String selection(File root) throws Exception { return selection(root, null); }
    static String selection(File root, String requested) throws Exception {
        if (requested != null && !UsbIds.primaryName(requested)) return null;
        String selected = probe(root, new ProbeProgress()).line;
        if (requested != null && selected != null && !selected.startsWith(requested + " ")) return null;
        return selected;
    }

    private static Result probe(File root, ProbeProgress progress) throws Exception {
        Result legacy = verified(root, "rtwlan0", progress);
        Result standard = verified(root, "wlan0", progress);
        if (legacy.line != null && standard.line != null) return Result.rejected("PRIMARY_AMBIGUOUS");
        if (legacy.line != null) return legacy;
        if (standard.line != null) return standard;
        return "PRIMARY_PROC_MISSING".equals(legacy.reason) ? standard : legacy;
    }

    private static String lookupReason(String reason) {
        if ("iface_missing".equals(reason)) return "NETDEV_MISSING";
        if ("parent_outside_sys".equals(reason)) return "USB_PARENT_OUTSIDE_SYS";
        if ("id_unsupported".equals(reason)) return "USB_ID_UNSUPPORTED";
        if ("parent_without_usb".equals(reason)) return "USB_PARENT_NOT_FOUND";
        if ("no_parent_not_virtual".equals(reason)) return "USB_TOPOLOGY_UNKNOWN";
        if ("ambiguous_proc_driver".equals(reason)) return "PROC_DRIVER_CONFLICT";
        if ("proc_driver_missing".equals(reason)) return "PRIMARY_PROC_MISSING";
        if ("usb_bus_missing".equals(reason)) return "USB_BUS_UNREADABLE";
        if ("ambiguous_usb_driver".equals(reason)) return "USB_DRIVER_AMBIGUOUS";
        if ("ambiguous_usb".equals(reason)) return "USB_MULTIPLE_BOUND";
        if ("usb_driver_unbound".equals(reason)) return "USB_DRIVER_UNBOUND";
        return "USB_LOOKUP_UNKNOWN";
    }

    private static Result verified(File root, String chosen, ProbeProgress progress) throws Exception {
        // An OEM wlan0 may coexist with Realtek's primary. Only probe an
        // interface for which the supported driver has a live per-netdev entry.
        progress.stage = "VERIFY";
        File driverProc = new File(root, "proc/net/rtl88x2bu/" + chosen);
        File otherProc = new File(root, "proc/net/rtl8851bu/" + chosen);
        if (otherProc.isDirectory()) return Result.rejected("PROC_DRIVER_CONFLICT");
        if (!driverProc.isDirectory()) return Result.rejected("PRIMARY_PROC_MISSING");
        if (!new File(root, "sys/class/net/" + chosen).isDirectory()) return Result.rejected("NETDEV_MISSING");
        progress.stage = "IFINDEX";
        String index = readIndex(root, chosen);
        progress.stage = "USB_LOOKUP";
        UsbIds.Lookup lookup = UsbIds.lookup(root, chosen);
        UsbIds.Identity first = lookup.identity;
        if (first == null) return Result.rejected(lookupReason(lookup.reason));
        String busdev = busdev(first);
        progress.stage = "USB_RECHECK";
        UsbIds.Identity second = UsbIds.identify(root, chosen);
        if (!first.same(second) || !index.equals(readIndex(root, chosen)) || !busdev.equals(busdev(second)))
            return Result.rejected("USB_ID_CHANGED");
        if (!"88x2bu".equals(first.family) || !driverProc.isDirectory() || otherProc.isDirectory())
            return Result.rejected("USB_ID_CHANGED");
        progress.stage = "TOKEN";
        String identity = chosen + "|" + index + "|" + first.path + "|" + first.id() + "|" + first.family + "|" + busdev;
        byte[] bytes = Sha256.digest(identity.getBytes("UTF-8"));
        return new Result(chosen + " " + index + " " + UsbIds.hexBytes(bytes), null);
    }
    public static String select(File root) throws Exception { String s=selection(root); return s==null ? null : s.substring(0,s.indexOf(' ')); }

    private static boolean symbol(String value) {
        if (value == null || value.length() == 0 || value.length() > 64) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z') continue;
            if (i == 0 || (c < '0' || c > '9') && c != '_') return false;
        }
        return true;
    }

    private static String ownFrame(Throwable failure) {
        for (StackTraceElement frame : failure.getStackTrace()) {
            String owner = frame.getClassName();
            if (!owner.startsWith("kr.ioniq5.usbcp.")) continue;
            owner = owner.substring(owner.lastIndexOf('.') + 1);
            int nested = owner.indexOf('$');
            if (nested >= 0) owner = owner.substring(0, nested);
            String method = frame.getMethodName();
            if (("SafeInterface".equals(owner) || "UsbIds".equals(owner)) && symbol(method))
                return owner + "." + method;
        }
        return null;
    }

    private static String fault(String stage, Throwable failure) {
        Throwable reported = failure;
        if (failure instanceof ExceptionInInitializerError && failure.getCause() != null)
            reported = failure.getCause();
        String name = reported.getClass().getName();
        name = name.substring(Math.max(name.lastIndexOf('.'), name.lastIndexOf('$')) + 1);
        String frame = ownFrame(reported);
        if (frame == null && reported != failure) frame = ownFrame(failure);
        return "VERIFIER_FAULT " + stage + " " + (symbol(name) ? name : "Throwable")
                + " " + (frame == null ? "SafeInterface.run" : frame);
    }

    static int run(File root, String[] args, PrintStream output) {
        String reason;
        ProbeProgress progress = new ProbeProgress();
        try {
            if (args.length == 3 && "check".equals(args[0])) {
                if (!UsbIds.primaryName(args[1]) || !UsbIds.asciiHex(args[2], 64, false)) return 2;
                String current = selection(root, args[1]);
                return current != null && current.endsWith(" " + args[2]) ? 0 : 1;
            }
            if (args.length != 0) return 2;
            Result result = probe(root, progress);
            if (result.line != null) { output.println(result.line); return 0; }
            reason = result.reason;
        } catch (IndexFailure failure) {
            reason = failure.reason;
        } catch (IOException failure) {
            reason = "USB_SYSFS_IO";
        } catch (Throwable failure) {
            if (args.length != 0) return 1;
            reason = fault(progress.stage, failure);
        }
        if (args.length == 0) output.println(reason);
        return 1;
    }
    public static void main(String[] args) {
        // The command line never accepts an alternate filesystem root.
        int status = run(new File("/"), args, System.out);
        if (status != 0) System.exit(status);
    }
}
