package kr.ioniq5.usbbridge.setup;

import hmgapi.engine.Json;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;

/** Offline proposal only. The caller owns map backup, publish and engine verify-map. */
public final class MapStage {
    private static final String ODEX="/system/app/Iap2ServerApp.odex";
    private static final String STOCK="a672fd0e0070414f2eb70a2807117a6f";
    private static final String PRODUCT="NEEV.KOR.0000.V039.001.260902";
    private static final String SEND="iap2.service.usbcp_send_wifi";
    private static final String CONFIG="iap2.service.usbcp_send_config";

    private static byte[] read(File file) throws IOException {
        if (!file.getCanonicalFile().equals(file.getAbsoluteFile()) || !file.isFile() || file.length()>2097152)
            throw new IOException("unsafe input");
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        InputStream in=new FileInputStream(file);
        try { byte[] b=new byte[8192]; for(int n;(n=in.read(b))>=0;) out.write(b,0,n); }
        finally {in.close();}
        return out.toByteArray();
    }
    private static Map<String,Object> json(File f) throws Exception {return Json.object(new String(read(f),"UTF-8"));}
    private static String md5(File f) throws Exception {
        if (!f.getCanonicalFile().equals(f.getAbsoluteFile()) || !f.isFile()) throw new IOException("unsafe stock");
        MessageDigest d=MessageDigest.getInstance("MD5");
        InputStream in=new FileInputStream(f);
        try {byte[] b=new byte[8192];for(int n;(n=in.read(b))>=0;)d.update(b,0,n);}finally{in.close();}
        StringBuilder b=new StringBuilder(); for(byte n:d.digest())b.append(String.format(Locale.US,"%02x",n&255)); return b.toString();
    }
    private static Map<String,Object> descriptor(String method,String ret,boolean stat,String... params) {
        Map<String,Object> m=new LinkedHashMap<String,Object>();m.put("method",method);
        m.put("params",Arrays.asList(params));m.put("ret",ret);m.put("static",stat);return m;
    }
    @SuppressWarnings("unchecked") private static void stage(File carFile, File current, File liveFile, File out, File savedStock) throws Exception {
        if (!out.getCanonicalFile().equals(out.getAbsoluteFile()) || out.exists() || !out.getParentFile().isDirectory()) throw new IOException("unsafe output");
        Map<String,Object> car=json(carFile), points=json(current);
        Object files=car.get("files"), apps=car.get("apps"), appFiles=car.get("app_files");
        if (!"neev".equals(car.get("model")) || !"kor".equals(car.get("region")) || !"260902".equals(car.get("firmware"))
            || !(car.get("products") instanceof List) || !((List<Object>)car.get("products")).contains("NEEV.KOR.")
            || !(apps instanceof List) || !((List<Object>)apps).contains("iap2") || !(files instanceof Map)
            || !STOCK.equals(((Map<String,Object>)files).get(ODEX)) || !(appFiles instanceof Map))
            throw new IOException("car or stock mismatch");
        // HMG-API can own a modified live odex and keep its verified factory copy under stock.
        // The coordinator still runs engine verify-map against the car's actual classes before install.
        if (!STOCK.equals(md5(liveFile))) {
            if (savedStock==null || !savedStock.isFile() || !STOCK.equals(md5(savedStock)))
                throw new IOException("car or stock mismatch");
            System.out.println("IAP2_STOCK_SOURCE=hmgapi/stock");
        }
        Object app=((Map<String,Object>)appFiles).get("iap2");
        if (!(app instanceof Map) || !"com.tcc.iap2server".equals(((Map<String,Object>)app).get("package"))) throw new IOException("iap2 ownership mismatch");
        Object owned=((Map<String,Object>)app).get("files");
        if (!(owned instanceof List) || !((List<Object>)owned).contains(ODEX)) throw new IOException("iap2 stock map mismatch");
        Object missing=car.get("missing");
        if (missing instanceof Map && (((Map<String,Object>)missing).containsKey(SEND) || ((Map<String,Object>)missing).containsKey(CONFIG)))
            throw new IOException("point explicitly marked missing");
        Map<String,Object> service=new LinkedHashMap<String,Object>();service.put("class","com.tcc.iap2server.Iap2Service");
        if (!service.equals(points.get("iap2.service")) || !descriptor("getComponent","int",true).equals(points.get("iap2.service.get_component")))
            throw new IOException("iap2 base map mismatch");
        Map<String,Object> extra=new LinkedHashMap<String,Object>();
        extra.put(SEND,descriptor("OnSendWifiInformation","void",false));
        extra.put(CONFIG,descriptor("doSendAccessoryConfigurationInformation","boolean",false,
            "java.lang.String","boolean","java.lang.String","boolean","int","boolean","int"));
        for(Map.Entry<String,Object> e:extra.entrySet()) {
            if(points.containsKey(e.getKey()) && !e.getValue().equals(points.get(e.getKey()))) throw new IOException("point conflict");
            points.put(e.getKey(),e.getValue());
        }
        // The output lives in an isolated proposal directory, never the active map.
        FileOutputStream output=new FileOutputStream(out);
        try {output.write(Json.write(points).getBytes("UTF-8"));output.getFD().sync();} finally {output.close();}
        System.out.println("IAP2_MAP_STAGED product="+PRODUCT+" points=2");
    }
    public static void main(String[] args) throws Exception {
        if(args.length!=4 && args.length!=5)throw new IllegalArgumentException("car-json iap2-json live-odex proposal-file [saved-stock-odex]");
        stage(new File(args[0]),new File(args[1]),new File(args[2]),new File(args[3]),args.length==5?new File(args[4]):null);
    }
}
