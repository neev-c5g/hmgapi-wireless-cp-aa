package kr.ioniq5.usbcp;

import java.io.File;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.Provider;
import java.security.Security;
import java.util.Arrays;
import java.util.Locale;

/** Exercise wlan0 ownership against a synthetic sysfs tree, never host devices. */
public final class Wlan0IdentityTest {
    private static void write(Path path, String value) throws Exception {
        Files.createDirectories(path.getParent());
        Files.write(path, value.getBytes(StandardCharsets.UTF_8));
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    private static void cli(File root, int expectedStatus, String expectedOutput, String... args) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, "UTF-8");
        int status = SafeInterface.run(root, args, out);
        require(status == expectedStatus && expectedOutput.equals(bytes.toString("UTF-8")),
                "Unexpected verifier response " + status + " " + bytes.toString("UTF-8"));
    }
    private static String previousSelection(String name, String index, Path device, String busdev) throws Exception {
        String identity = name + "|" + index + "|" + device.toRealPath() + "|2357:012e|88x2bu|" + busdev;
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
        StringBuilder token = new StringBuilder();
        for (byte b : digest) token.append(String.format(Locale.US, "%02x", b & 255));
        return name + " " + index + " " + token;
    }

    private static void testSha256() throws Exception {
        byte[] millionA = new byte[1_000_000];
        Arrays.fill(millionA, (byte)'a');
        requireHexDigest("", new byte[0], "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        requireHexDigest("abc", "abc".getBytes(StandardCharsets.US_ASCII),
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        requireHexDigest("multi-block", ("abcdbcdecdefdefgefghfghighijhijk"
                + "ijkljklmklmnlmnomnopnopq").getBytes(StandardCharsets.US_ASCII),
                "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1");
        requireHexDigest("million a", millionA, "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0");
        MessageDigest reference = MessageDigest.getInstance("SHA-256");
        for (int length : new int[]{55, 56, 63, 64, 65, 119, 120, 127, 128, 129}) {
            byte[] input = new byte[length];
            for (int i = 0; i < length; i++) input[i] = (byte)(0xfa + i * 37);
            require(Arrays.equals(reference.digest(input), Sha256.digest(input)), "SHA-256 length " + length);
        }
    }

    private static void requireHexDigest(String label, byte[] input, String expected) {
        require(expected.equals(UsbIds.hexBytes(Sha256.digest(input))), "SHA-256 vector '" + label + "'");
    }

    private static void testUnavailableDigest(File fs, Path device, String original) throws Exception {
        String token = original.split(" ")[2];
        String wrongToken = (token.charAt(0) == '0' ? '1' : '0') + token.substring(1);
        String replugged = previousSelection("wlan0", "7", device, "1-3");
        require(!replugged.equals(original), "replug changes reference token");
        Provider[] providers = Security.getProviders();
        try {
            for (Provider provider : providers) {
                if (provider.getService("MessageDigest", "SHA-256") != null)
                    Security.removeProvider(provider.getName());
            }
            try {
                MessageDigest.getInstance("SHA-256");
                throw new AssertionError("JCA SHA-256 still available during fallback test");
            } catch (NoSuchAlgorithmException expected) {}
            cli(fs, 0, original + "\n");
            cli(fs, 0, "", "check", "wlan0", token);
            cli(fs, 1, "", "check", "wlan0", wrongToken);
            write(device.resolve("devnum"), "3\n");
            cli(fs, 0, replugged + "\n");
            cli(fs, 1, "", "check", "wlan0", token);
            cli(fs, 0, "", "check", "wlan0", replugged.split(" ")[2]);
        } finally {
            for (int i = 0; i < providers.length; i++) {
                if (Security.getProvider(providers[i].getName()) == null)
                    Security.insertProviderAt(providers[i], i + 1);
            }
            write(device.resolve("devnum"), "2\n");
        }
    }
    private static void rejectSnapshot(String name) {
        try {
            new Snapshot("epoch", 1, true, name, 7, "192.168.43.1",
                    "02:01:02:03:04:05", "ssid", "password", 5180);
            throw new AssertionError("unsupported interface accepted");
        } catch (IllegalArgumentException expected) {}
    }
    private static void testVendorPrimary(Path root) throws Exception {
        Path usb = root.resolve("sys/devices/platform/tcc-ehci/usb1/1-1");
        Path function = Files.createDirectories(usb.resolve("1-1:1.0"));
        Path drivers = Files.createDirectories(root.resolve("sys/bus/usb/drivers/rtl88x2bu"));
        Files.createSymbolicLink(function.resolve("driver"), drivers);
        Files.createSymbolicLink(drivers.resolve("1-1:1.0"), function);
        Path bus = Files.createDirectories(root.resolve("sys/bus/usb/devices"));
        Files.createSymbolicLink(bus.resolve("1-1"), usb);
        Files.createSymbolicLink(bus.resolve("1-1:1.0"), function);
        write(usb.resolve("idVendor"), "2357\n");
        write(usb.resolve("idProduct"), "012e\n");
        write(usb.resolve("busnum"), "1\n");
        write(usb.resolve("devnum"), "4\n");

        Path classes = Files.createDirectories(root.resolve("sys/class/net"));
        Path legacy = Files.createDirectories(root.resolve("sys/devices/virtual/net/rtwlan0"));
        write(legacy.resolve("ifindex"), "5\n");
        Files.createSymbolicLink(classes.resolve("rtwlan0"), legacy);
        Path nativeNet = Files.createDirectories(root.resolve("sys/devices/platform/native/net/wlan0"));
        write(nativeNet.resolve("ifindex"), "3\n");
        Files.createSymbolicLink(nativeNet.resolve("device"), nativeNet.getParent().getParent());
        Files.createSymbolicLink(classes.resolve("wlan0"), nativeNet);

        Path proc = Files.createDirectories(root.resolve("proc/12/net/rtl88x2bu"));
        Files.createSymbolicLink(root.resolve("proc/self"), root.resolve("proc/12"));
        Files.createSymbolicLink(root.resolve("proc/net"), root.resolve("proc/self/net"));
        Files.createDirectory(proc.resolve("rtwlan0"));
        File fs = root.toFile();
        require("single_bound_usb".equals(UsbIds.lookup(fs, "rtwlan0").reason), "virtual Realtek netdev");
        String selected = SafeInterface.selection(fs);
        require(selected != null && selected.startsWith("rtwlan0 5 "), "owned rtwlan0 beside OEM wlan0");
        require(selected.equals(previousSelection("rtwlan0", "5", usb, "1-4")), "legacy primary token compatibility");
        cli(fs, 0, selected + "\n");
        require(selected.equals(SafeInterface.selection(fs,"rtwlan0")), "explicit same primary");
        require(SafeInterface.selection(fs,"wlan0")==null, "OEM primary not selectable");
        String token = selected.split(" ")[2];
        cli(fs, 0, "", "check", "rtwlan0", token);
        cli(fs, 2, "", "check", "rtwlan1", token);
        require(UsbPowerEvidence.observe(fs,"rtwlan0",token,"ACTIVE").contains("phase=ACTIVE"),
                "USB power observer accepts owned primary");
        write(legacy.resolve("ifindex"), "6\n");
        require(!selected.equals(SafeInterface.selection(fs)), "legacy token bound to ifindex");
        cli(fs, 1, "", "check", "rtwlan0", token);
        write(legacy.resolve("ifindex"), "bad\n");
        cli(fs, 1, "IFINDEX_INVALID\n");
        cli(fs, 1, "", "check", "rtwlan0", token);
        Files.delete(legacy.resolve("ifindex"));
        cli(fs, 1, "IFINDEX_UNREADABLE\n");
        write(legacy.resolve("ifindex"), "5\n");
        Files.delete(function.resolve("driver"));
        cli(fs, 1, "USB_DRIVER_UNBOUND\n");
        Files.createSymbolicLink(function.resolve("driver"), drivers);
        Files.delete(usb.resolve("busnum"));
        cli(fs, 1, "USB_SYSFS_IO\n");
        write(usb.resolve("busnum"), "1\n");
        Path conflict = Files.createDirectories(proc.getParent().resolve("rtl8851bu/rtwlan0"));
        cli(fs, 1, "PROC_DRIVER_CONFLICT\n");
        Files.delete(conflict);

        // Only the active driver's directory exists in a one-module installation.
        require(!Files.exists(drivers.resolveSibling("rtl8851bu")), "single driver fixture");
        Path classLink = classes.resolve("rtwlan0");
        Files.delete(classLink);
        Path nested = root.resolve("sys/devices/platform/controller/virtual/net/rtwlan0");
        write(nested.resolve("ifindex"), "5\n");
        Files.createSymbolicLink(classLink, nested);
        cli(fs, 0, selected + "\n");
        Files.delete(proc.resolve("rtwlan0"));
        cli(fs, 1, "PRIMARY_PROC_MISSING\n");
        Files.createDirectory(proc.resolve("rtwlan0"));
        Files.delete(function.resolve("driver"));
        cli(fs, 1, "USB_DRIVER_UNBOUND\n");
        Files.createSymbolicLink(function.resolve("driver"), drivers);
        for (String rejected : new String[]{"sys/devices/virtual/net/rtwlan1",
                "sys/devices/platform/native/net/rtwlan0", "sys/devices/virtual/net/rtwlan1/rtwlan0",
                "sys/devices-other/virtual/net/rtwlan0"}) {
            Path wrongNet = root.resolve(rejected);
            write(wrongNet.resolve("ifindex"), "5\n");
            Files.delete(classLink);
            Files.createSymbolicLink(classLink, wrongNet);
            cli(fs, 1, "USB_TOPOLOGY_UNKNOWN\n");
        }
        Files.delete(classLink);
        Files.createSymbolicLink(classLink, legacy);

        Snapshot original = new Snapshot("epoch", 1, true, "rtwlan0", 5, "192.168.43.1",
                "02:01:02:03:04:05", "ssid", "password", 5180);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        original.write(new DataOutputStream(data));
        require(original.sameAp(Snapshot.read(new DataInputStream(new ByteArrayInputStream(data.toByteArray())))),
                "provider IPC round trip");

        Files.delete(classes.resolve("wlan0"));
        Path standard = Files.createDirectories(root.resolve("sys/devices/virtual/net/wlan0"));
        write(standard.resolve("ifindex"), "7\n");
        Files.createSymbolicLink(classes.resolve("wlan0"), standard);
        Files.createDirectory(proc.resolve("wlan0"));
        require(SafeInterface.selection(fs)==null && SafeInterface.selection(fs,"rtwlan0")==null,
                "ambiguous verified primaries rejected");
        cli(fs, 1, "PRIMARY_AMBIGUOUS\n");
        Files.delete(proc.resolve("rtwlan0"));
        String standardSelection = SafeInterface.selection(fs);
        require(standardSelection != null && standardSelection.startsWith("wlan0 7 "), "verified wlan0 after rename");
        require(!standardSelection.endsWith(" "+token), "token bound to name");
        require(SafeInterface.selection(fs,"rtwlan0")==null, "explicit check never switches names");
        Files.delete(proc.resolve("wlan0"));
        require(SafeInterface.selection(fs)==null, "old proc name cannot authorize the current netdev");
    }
    public static void main(String[] args) throws Exception {
        testSha256();
        Path root = Files.createDirectories(new File(args[0]).toPath()).toRealPath();
        Path device = root.resolve("sys/devices/platform/usb1/1-1");
        Path net = root.resolve("sys/class/net/wlan0");
        write(device.resolve("idVendor"), "2357\n");
        write(device.resolve("idProduct"), "012e\n");
        write(device.resolve("busnum"), "1\n");
        write(device.resolve("devnum"), "2\n");
        write(net.resolve("ifindex"), "7\n");
        Files.createSymbolicLink(net.resolve("device"), device);
        Path proc = root.resolve("proc/net/rtl88x2bu/wlan0");
        Files.createDirectories(proc);
        File fs = root.toFile();
        String original = SafeInterface.selection(fs);
        require(original != null && original.startsWith("wlan0 7 "), "verified dongle");
        require(original.equals(previousSelection("wlan0", "7", device, "1-2")), "wlan0 token compatibility");
        String token = original.substring(original.lastIndexOf(' ') + 1);
        testUnavailableDigest(fs, device, original);
        cli(fs, 0, original + "\n");
        cli(fs, 2, "", "check", "wlan0", token.toUpperCase(Locale.US));
        write(device.resolve("idProduct"), "012E\n");
        write(device.resolve("devnum"), "0002\n");
        cli(fs, 0, original + "\n");
        write(device.resolve("devnum"), "１２\n");
        cli(fs, 1, "USB_SYSFS_IO\n");
        write(device.resolve("devnum"), "2\n");
        write(device.resolve("idProduct"), "０12E\n");
        cli(fs, 1, "USB_SYSFS_IO\n");
        write(device.resolve("idProduct"), "012e\n");
        for (String invalid : new String[]{"0", "07", "12345678901", "７"}) {
            write(net.resolve("ifindex"), invalid + "\n");
            cli(fs, 1, "IFINDEX_INVALID\n");
        }
        write(net.resolve("ifindex"), "7\n");
        require(SafeInterface.selection(fs, "wlan1") == null, "wlan1 is not selected");
        require(SafeInterface.selection(fs, "rtwlan0") == null, "absent legacy name is not selected");
        new Snapshot("epoch", 1, true, "wlan0", 7, "192.168.43.1",
                "02:01:02:03:04:05", "ssid", "password", 5180);
        rejectSnapshot("wlan1");
        rejectSnapshot("rtwlan1");
        write(net.resolve("ifindex"), "8\n");
        require(!original.equals(SafeInterface.selection(fs)), "ifindex change invalidates token");
        write(net.resolve("ifindex"), "7\n");
        write(device.resolve("devnum"), "3\n");
        require(!original.equals(SafeInterface.selection(fs)), "replug invalidates token");
        write(device.resolve("devnum"), "2\n");
        write(device.resolve("idProduct"), "011e\n");
        require(SafeInterface.selection(fs) == null, "different dongle refused");
        cli(fs, 1, "USB_ID_UNSUPPORTED\n");
        write(device.resolve("idProduct"), "012e\n");
        Files.delete(proc);
        require(SafeInterface.selection(fs) == null, "missing driver proc entry refused");
        cli(fs, 1, "PRIMARY_PROC_MISSING\n");
        Files.createDirectories(proc);
        Path foreign = Files.createDirectories(root.resolve("sys/devices/platform/native-wifi"));
        Files.delete(net.resolve("device"));
        Files.createSymbolicLink(net.resolve("device"), foreign);
        require(SafeInterface.selection(fs) == null, "native wlan0 refused");
        Files.delete(net.resolve("device"));
        Files.createSymbolicLink(net.resolve("device"), device);
        require(original.equals(SafeInterface.selection(fs)), "verified selection restored");
        testVendorPrimary(root.resolve("virtual-topology"));
        System.out.println("wlan0 and rtwlan0 USB ownership and AP record checks passed");
    }
}
