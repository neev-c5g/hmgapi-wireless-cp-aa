// SPDX-License-Identifier: AGPL-3.0-or-later
package kr.ioniq5.usbcp;
import java.io.*;
import java.util.*;

/** Recognize only the Archer T3U Nano supported by this package. */
public final class UsbIds {
    private static final String HEX = "0123456789abcdef";

    static boolean asciiDecimal(String value, int maxLength) {
        if (value == null || value.length() == 0 || value.length() > maxLength) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    static boolean asciiHex(String value, int length, boolean allowUpper) {
        if (value == null || value.length() != length) return false;
        for (int i = 0; i < length; i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9' || c >= 'a' && c <= 'f') continue;
            if (!allowUpper || c < 'A' || c > 'F') return false;
        }
        return true;
    }

    private static void putByte(char[] out, int offset, int value) {
        out[offset] = HEX.charAt((value >>> 4) & 15);
        out[offset + 1] = HEX.charAt(value & 15);
    }

    static String hexBytes(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) putByte(out, i * 2, bytes[i]);
        return new String(out);
    }

    private static String usbId(int vendor, int product) {
        char[] out = new char[9];
        putByte(out, 0, vendor >>> 8);
        putByte(out, 2, vendor);
        out[4] = ':';
        putByte(out, 5, product >>> 8);
        putByte(out, 7, product);
        return new String(out);
    }

    static boolean primaryName(String iface) {
        return "rtwlan0".equals(iface) || "wlan0".equals(iface);
    }
    public static String family(int vendor,int product) {
        return vendor == 0x2357 && product == 0x012e ? "88x2bu" : null;
    }
    public static boolean supports(int vendor,int product){return family(vendor,product)!=null;}
    public static final class Identity {
        public final int vendor,product;public final String path,family,busdev,method;
        Identity(int v,int p,String path,String family){this(v,p,path,family,"direct","ancestry");}
        Identity(int v,int p,String path,String family,String busdev,String method){this.vendor=v;this.product=p;this.path=path;this.family=family;this.busdev=busdev;this.method=method;}
        public String id(){return usbId(vendor, product);}
        public boolean same(Identity other){return other!=null && vendor==other.vendor && product==other.product && path.equals(other.path) && busdev.equals(other.busdev) && method.equals(other.method);}
    }
    static String oneLine(File f)throws IOException {
        if(!f.getCanonicalFile().equals(f.getAbsoluteFile()))throw new IOException("USB attribute symlink refused");
        BufferedReader r=new BufferedReader(new FileReader(f));
        try {
            String s = r.readLine();
            if (s != null) s = s.trim();
            if (!asciiHex(s, 4, true)) throw new IOException("USB attribute invalid");
            return s;
        } finally { r.close(); }
    }
    public static final class Lookup {
        public final Identity identity; public final String reason, id;
        Lookup(Identity i,String r,String id){identity=i;reason=r;this.id=id;}
    }
    public static final class LookupFailure extends IOException {
        public final String reason,id;
        LookupFailure(Lookup r){super("unsupported USB identity");reason=r.reason;id=r.id;}
    }
    static String decimal(File f)throws IOException {
        if(!f.getCanonicalFile().equals(f.getAbsoluteFile()))throw new IOException("USB attribute symlink refused");
        BufferedReader r = new BufferedReader(new FileReader(f));
        try {
            String s = r.readLine();
            if (s != null) s = s.trim();
            if (!asciiDecimal(s, 4)) throw new IOException("USB bus attribute invalid");
            return Integer.toString(Integer.parseInt(s));
        } finally { r.close(); }
    }
    /** HKG hot-unplug patch intentionally removes netdev/wiphy USB parent links.
     * The fallback associates one driver-bound USB device with its per-interface
     * Realtek proc entry. This is a single-device inference, not direct ancestry.
     */
    public static Lookup lookup(File root,String iface)throws IOException {
        if(!primaryName(iface))return new Lookup(null,"bad_iface","none");
        File sys=new File(root,"sys/devices").getCanonicalFile();String prefix=sys.getPath()+File.separator;
        File net=new File(root,"sys/class/net/"+iface);
        if(!net.exists())return new Lookup(null,"iface_missing","none");
        File link=new File(net,"device");
        if(link.exists()) {
            File d=link.getCanonicalFile();
            if(!d.getPath().startsWith(prefix))return new Lookup(null,"parent_outside_sys","none");
            for(int i=0;i<12 && d!=null && d.getPath().startsWith(prefix);i++,d=d.getParentFile()) {
                File vendor=new File(d,"idVendor"),product=new File(d,"idProduct");
                if(vendor.isFile() && product.isFile()) {
                    int v=Integer.parseInt(oneLine(vendor),16),p=Integer.parseInt(oneLine(product),16);
                    String family=family(v,p),id=usbId(v,p);
                    return family==null?new Lookup(null,"id_unsupported",id):new Lookup(new Identity(v,p,d.getPath(),family),"direct","none");
                }
            }
            return new Lookup(null,"parent_without_usb","none");
        }
        String realNet=net.getCanonicalPath();
        if(!realNet.startsWith(prefix) || !realNet.endsWith("/virtual/net/"+iface))
            return new Lookup(null,"no_parent_not_virtual","none");
        boolean ac=new File(root,"proc/net/rtl88x2bu/"+iface).isDirectory();
        boolean ax=new File(root,"proc/net/rtl8851bu/"+iface).isDirectory();
        if(ac==ax)return new Lookup(null,ac?"ambiguous_proc_driver":"proc_driver_missing","none");
        String expected=ac?"88x2bu":"8851bu";
        File[] buses=new File(root,"sys/bus/usb/devices").listFiles();
        if(buses==null)return new Lookup(null,"usb_bus_missing","none");
        Identity candidate=null;int boundCount=0;String unknown="none";
        Set<String> seen=new HashSet<String>();
        for(File entry:buses){
            File d=entry.getCanonicalFile();
            if(!d.getPath().startsWith(prefix) || !seen.add(d.getPath()))continue;
            File vid=new File(d,"idVendor"),pid=new File(d,"idProduct");
            if(!vid.isFile()||!pid.isFile())continue;
            File[] children=d.listFiles();if(children==null)continue;
            String boundFamily=null;
            for(File child:children){
                if(!child.getName().startsWith(d.getName()+":"))continue;
                File driver=new File(child,"driver");if(!driver.isDirectory())continue;
                File boundDriver=driver.getCanonicalFile();
                for(String familyName:new String[]{"88x2bu","8851bu"}) {
                    File wanted=new File(root,"sys/bus/usb/drivers/rtl"+familyName);
                    if(wanted.isDirectory() && boundDriver.equals(wanted.getCanonicalFile())) {
                        if(boundFamily!=null && !boundFamily.equals(familyName))return new Lookup(null,"ambiguous_usb_driver","none");
                        boundFamily=familyName;
                    }
                }
            }
            if(boundFamily==null)continue;
            boundCount++;
            int v=Integer.parseInt(oneLine(vid),16),p=Integer.parseInt(oneLine(pid),16);
            String id=usbId(v,p),family=family(v,p);
            if(!expected.equals(boundFamily) || !expected.equals(family)){unknown=id;continue;}
            String bus=decimal(new File(d,"busnum")),dev=decimal(new File(d,"devnum"));
            candidate=new Identity(v,p,d.getPath(),family,bus+"-"+dev,"single_bound_usb");
        }
        if(boundCount>1)return new Lookup(null,"ambiguous_usb","none");
        if(boundCount==0)return new Lookup(null,"usb_driver_unbound","none");
        if(candidate==null)return new Lookup(null,"id_unsupported",unknown);
        return new Lookup(candidate,"single_bound_usb",candidate.id());
    }
    public static Identity identify(File root,String iface)throws IOException {return lookup(root,iface).identity;}
}
