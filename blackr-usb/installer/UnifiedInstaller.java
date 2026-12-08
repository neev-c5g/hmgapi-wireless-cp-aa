package hmgapi.engine;

import java.io.*;
import java.nio.channels.FileLock;
import java.util.*;
import kr.ioniq5.usbbridge.setup.DurableJournal;
import kr.ioniq5.usbbridge.setup.MapStage;

/** Install one signed external-dongle projection mod in an HMG transaction. */
public final class UnifiedInstaller {
    static final String UUID="bd5f651c-38f9-8ef4-827c-34ad706c2b5c";
    static final String ID="neev-usb-wifi";
    static final String[] CONFLICTS={"neev-usb-wireless","neev-usb-wifi-bridge","neev-usb-carplay","wireless-carplay-aa"};
    static final String PRODUCT="NEEV.KOR.0000.V039.001.260902";
    static boolean stagePathAllowed(String s) { return s.matches("/data/nemesis/\\.neev-unified-[a-z0-9-]+"); }
    static String root;
    static File under(String p) throws Exception {
        File f=new File(root+p);if(!f.getAbsoluteFile().equals(f.getCanonicalFile()))throw new IOException("symlink: "+f);return f;
    }
    static void require(boolean b,String why) throws Exception {if(!b)throw new IOException(why);}
    /** Keep a completed transaction as a receipt; never overwrite or delete it. */
    static void archiveJournal(File journal) throws Exception {
        File parent=journal.getParentFile();
        for(int i=0;i<1000;i++) {
            File dest=new File(parent,".neev-unified-receipt-"+System.currentTimeMillis()+"-"+i);
            if(dest.exists())continue;
            require(journal.renameTo(dest),"journal archive failed");
            return;
        }
        throw new IOException("journal archive name unavailable");
    }
    @SuppressWarnings("unchecked") static void prepareSettings(File original,File proposal) throws Exception {
        require(!proposal.exists(),"settings proposal already exists");
        Map<String,Object> config=original.isFile()?Json.object(Engine.read(original)):new LinkedHashMap<String,Object>();
        Object item=config.get("overrides");
        require(item==null || item instanceof Map,"overrides invalid");
        Map<String,Object> overrides=item==null?new LinkedHashMap<String,Object>():(Map<String,Object>)item;
        Object entry=overrides.get("allow_network");
        require(entry==null || entry instanceof List,"allow_network invalid");
        List<Object> allow=entry==null?new ArrayList<Object>():(List<Object>)entry;
        if(allow.contains(ID)) {copy(original,proposal);return;}
        allow.add(ID);overrides.put("allow_network",allow);config.put("overrides",overrides);
        FileOutputStream out=new FileOutputStream(proposal);
        try {out.write(Json.write(config).getBytes("UTF-8"));out.getFD().sync();}finally{out.close();}
    }
    @SuppressWarnings("unchecked") static void checkNetworkScope(File mod) throws Exception {
        Map<String,Object> m=Json.object(Engine.read(new File(mod,"mod.json")));
        String expected="{\"rules\":["
            +"{\"chain\":\"input\",\"in\":\"wlan0\",\"to\":\"192.168.43.1\",\"ip\":4,\"proto\":\"tcp\",\"ports\":[40515],\"state\":[\"new\"],\"action\":\"accept\",\"when\":\"settings.aa_firewall\",\"from\":\"192.168.43.0/24\"},"
            +"{\"chain\":\"input\",\"in\":\"wlan0\",\"ip\":4,\"proto\":\"tcp+udp\",\"ports\":[\"5000-5001\",5020,5353,\"6000-6003\",6011,6020,6030,7000],\"both_ways\":true,\"action\":\"accept\",\"when\":\"settings.cp_firewall\",\"from\":\"192.168.43.0/24\"},"
            +"{\"chain\":\"input\",\"in\":\"hotspot\",\"ip\":6,\"proto\":\"tcp+udp\",\"ports\":[\"5000-5001\",5020,5353,\"6000-6003\",6011,6020,6030,6031,7000],\"both_ways\":true,\"action\":\"accept\",\"when\":\"settings.cp_firewall\"},"
            +"{\"chain\":\"input\",\"in\":\"hotspot\",\"ip\":6,\"proto\":\"icmpv6\",\"action\":\"accept\",\"when\":\"settings.cp_firewall\"}]}";
        Map<String,Object> reviewed = Json.object(expected);
        List<Map<String,Object>> rules = (List<Map<String,Object>>)reviewed.get("rules");
        for(Map<String,Object> rule : new ArrayList<Map<String,Object>>(rules)) {
            Map<String,Object> external = new LinkedHashMap<String,Object>(rule);
            external.put("in", "rtwlan0");
            if(((Number)rule.get("ip")).intValue() == 6) external.put("from", "fe80::/10");
            rules.add(external);
        }
        require(reviewed.equals(m.get("network")),"network scope does not match the reviewed rules");
    }
    static int engine(String... args) throws Exception {
        Engine e=new Engine();int rc=e.run(args);
        for(String s:e.out)System.out.println(s);
        e.runAfter();return rc;
    }
    static void planAndCheckHooks() throws Exception {
        Engine e=new Engine();int rc=e.run(new String[]{"plan"});
        for(String s:e.out)System.out.println(s);
        e.runAfter();require(rc==0,"plan failed");
        HookPlan p=e.hookPlan();
        require(p.order.contains(ID) && !p.refused.containsKey(ID),"hooks unavailable: "+ID+" "+p.refused.get(ID));
    }
    static void copy(File from,File to) throws Exception {
        require(!to.exists() && from.isFile(),"copy precondition");
        InputStream in=new FileInputStream(from);FileOutputStream out=new FileOutputStream(to);
        try{byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);out.getFD().sync();}
        finally{in.close();out.close();}
    }
    static void copyModTree(File from,File to,boolean top) throws Exception {
        require(from.getCanonicalFile().equals(from.getAbsoluteFile()),"mod symlink");
        if(from.isDirectory()) {
            require(!to.exists() && to.mkdir(),"snapshot mkdir");
            File[] children=from.listFiles();require(children!=null,"snapshot read");
            for(File child:children) {
                // These are HMG-owned runtime markers, not part of the signed package.
                if(top && (".features".equals(child.getName()) || ".disabled".equals(child.getName()))) {
                    require(child.getCanonicalFile().equals(child.getAbsoluteFile()),"runtime marker symlink");
                    continue;
                }
                copyModTree(child,new File(to,child.getName()),false);
            }
        } else {require(from.isFile(),"snapshot non-file");copy(from,to);}
    }
    static boolean verifyInstalled(File mod,File kit,String id) throws Exception {
        File snapshot=new File(kit,"verify-"+id);
        require(!snapshot.exists(),"verification snapshot exists");
        copyModTree(mod,snapshot,true);
        Signing.Result result=Signing.verify(snapshot,UUID);
        Engine.rm(snapshot);
        return result.ok && id.equals(result.id);
    }
    static void preparedAssets(File usb,File kit) throws Exception {
        File script=new File(kit,"prepare-ap.sh");
        require(script.isFile() && script.getCanonicalFile().equals(script.getAbsoluteFile()),"asset helper");
        Process p=new ProcessBuilder("/system/bin/sh",script.getPath(),usb.getPath(),kit.getPath()).redirectErrorStream(true).start();
        InputStream in=p.getInputStream();byte[] b=new byte[4096];int n;
        while((n=in.read(b))!=-1)System.out.write(b,0,n);
        require(p.waitFor()==0,"AP prepare failed; retain workspace");
    }
    // USB reports contain these fixed reason codes, never exception text with
    // device paths, network names, credentials or untrusted package output.
    static String failureCode(Throwable ex) {
        String m=String.valueOf(ex.getMessage());
        if(ex instanceof LinkageError || ex instanceof ClassNotFoundException || ex instanceof NoSuchFieldException || ex instanceof NoSuchMethodException)return "JVM_LINKAGE";
        if(m.contains("ENOSPC") || m.contains("No space left"))return "NO_SPACE";
        if(m.contains("EACCES") || m.contains("Permission denied") || m.equals("root required"))return "PERMISSION";
        if(ex instanceof FileNotFoundException)return "FILE_ACCESS";
        if(m.equals("HMG-API version mismatch"))return "API_VERSION";
        if(m.equals("kernel mismatch"))return "KERNEL";
        if(m.equals("platform mismatch"))return "PLATFORM";
        if(m.equals("product mismatch"))return "PRODUCT";
        if(m.equals("Android not ready"))return "ANDROID_BOOTING";
        if(m.equals("HMG not ready"))return "HMG_NOT_READY";
        if(m.equals("HMG busy"))return "HMG_BUSY";
        if(m.equals("HMG pending transaction"))return "PENDING_CHANGES";
        if(m.startsWith("remove existing package") || m.startsWith("remove conflicting package") ||
           m.startsWith("partially removed installation") || m.startsWith("installed package changed"))return "EXISTING_MOD";
        if(m.startsWith("signature/id"))return "SIGNATURE";
        if(m.startsWith("AP prepare failed"))return "AP_PREPARE";
        if(m.equals("plan failed") || m.startsWith("hooks unavailable"))return "HOOKS";
        if(m.startsWith("install neev-"))return "MOD_INSTALL";
        if(m.equals("map verification failed"))return "MAP_VERIFY";
        if(m.contains("iap2") || m.equals("car or stock mismatch") || m.startsWith("point ") ||
           m.equals("unsafe input") || m.equals("unsafe stock"))return "MAP_INPUT";
        if(m.contains("network rule") || m.startsWith("network scope") || m.startsWith("allow_network"))return "NETWORK_RULES";
        return "INSTALLER_ERROR";
    }
    public static void main(String[] args) throws Exception {
        System.out.println("USB_STEP=preflight");
        try {runInstall(args);}
        catch(Exception failure) {System.out.println("USB_REASON="+failureCode(failure));throw failure;}
        catch(LinkageError failure) {System.out.println("USB_REASON=JVM_LINKAGE");throw failure;}
    }
    static void runInstall(String[] args) throws Exception {
        require(args.length==2 && "1".equals(System.getenv("HMGAPI_ENGINE_LOCKED")),"launcher/environment");
        root=System.getenv("HMGAPI_ROOT");if(root==null)root="";
        boolean host="1".equals(System.getenv("HMGAPI_HOST"));
        if(!host)require(root.isEmpty(),"vehicle root");
        require("1.1.0".equals(Engine.class.getField("HMGAPI_VERSION").get(null)),"HMG-API version mismatch");
        if(!host) {
            Object uid=Class.forName("android.os.Process").getMethod("myUid").invoke(null);
            require(Integer.valueOf(0).equals(uid),"root required");
            require("3.18.24-tcc".equals(Engine.read(new File("/proc/sys/kernel/osrelease")).trim()),"kernel mismatch");
        }
        File kit=new File(args[0]),usb=new File(args[1]);
        require(kit.getCanonicalFile().equals(kit.getAbsoluteFile())&&kit.isDirectory(),"kit path");
        require(usb.getCanonicalFile().equals(usb.getAbsoluteFile())&&usb.isDirectory(),"USB path");
        if(!host)require(stagePathAllowed(kit.getPath()),"stage path");
        File state=under("/data/hmgapi/state"),mods=under("/data/hmgapi/mods");
        require(state.isDirectory()&&mods.isDirectory(),"HMG not ready");
        RandomAccessFile lockFile=new RandomAccessFile(under("/data/hmgapi/state/engine.lock"),"rw");
        FileLock lock=lockFile.getChannel().tryLock();require(lock!=null,"HMG busy");
        try {
            Engine probe=new Engine();require(probe.run(new String[]{"map"})==0,"engine probe");
            require(PRODUCT.equals(probe.product),"product mismatch");
            require("tcc803x".equals(probe.facts.get("board")) || "tcc803x".equals(probe.facts.get("platform")),"platform mismatch");
            if(!host)require("1".equals(probe.facts.prop("sys.boot_completed")),"Android not ready");
            File mapdir=under("/data/hmgapi/maps/hyundai/neev/kor/260902");
            File map=new File(mapdir,"iap2.json"),car=new File(mapdir,"car.json"),stock=under("/system/app/Iap2ServerApp.odex");
            System.out.println("USB_STEP=check_mods");
            File journal=under("/data/nemesis/.neev-unified-journal"),check=under("/data/hmgapi/state/map-check.json");
            File settings=under("/data/hmgapi/settings/hmgapi.json");
            File projection=new File(kit,"ap");
            Signing.Result signed=Signing.verify(projection,UUID);
            require(signed.ok && ID.equals(signed.id),"signature/id "+ID);
            DurableJournal tx=new DurableJournal(journal,mods,map,check,settings);
            DurableJournal.RemoveOwnedMod undo=new DurableJournal.RemoveOwnedMod() {
                public boolean verify(String id,File mod) throws Exception {return verifyInstalled(mod,kit,id);}
                public void remove(String id) throws Exception {require(engine("remove",id,"--from-nemesis")==0,"remove "+id);}
            };
            if(journal.exists()) {
                if(tx.committed()) {
                    for(String name:CONFLICTS)require(!new File(mods,name).exists(),"remove conflicting package: "+name);
                    File mod=new File(mods,ID);
                    if(mod.exists()) {
                        require(verifyInstalled(mod,kit,ID),"installed package changed: "+ID);
                        String manifest="META-HMGAPI/manifest.json";
                        require(Signing.sha256(new File(mod,manifest)).equals(Signing.sha256(new File(projection,manifest))),
                                "remove existing package: "+ID+"; installed payload differs");
                        System.out.println("ALREADY_INSTALLED");return;
                    }
                    archiveJournal(journal);
                    System.out.println("PREVIOUS_INSTALL_REMOVED; old receipt archived");
                } else {
                    tx.recover(undo);
                    archiveJournal(journal);
                    System.out.println("INTERRUPTED_INSTALL_ROLLED_BACK; receipt archived");
                }
            }
            require(!under("/data/hmgapi/state/journal.json").exists(),"HMG pending transaction");
            require(!new File(mods,ID).exists(),"remove existing package: "+ID);
            for(String name:CONFLICTS)require(!new File(mods,name).exists(),"remove conflicting package: "+name);
            checkNetworkScope(projection);
            File proposal=new File(kit,"iap2-proposal");
            File settingsProposal=new File(kit,"settings-proposal");
            require(!proposal.exists(),"proposal exists");
            File savedStock=under("/data/hmgapi/stock/system/app/Iap2ServerApp.odex");
            System.out.println("USB_STEP=prepare_map");
            MapStage.main(new String[]{car.getPath(),map.getPath(),stock.getPath(),proposal.getPath(),savedStock.getPath()});
            boolean hadSettings=settings.isFile();
            String settingsHash=hadSettings?Signing.sha256(settings):"ABSENT";
            String mapHash=Signing.sha256(map);
            prepareSettings(settings,settingsProposal);
            System.out.println("USB_STEP=prepare_ap");
            if(!host)preparedAssets(usb,kit);
            tx.begin(proposal,settingsProposal);
            try {
                require(settingsHash.equals(settings.isFile()?Signing.sha256(settings):"ABSENT") && mapHash.equals(Signing.sha256(map)),"settings or map changed during preparation");
                File settingsNext=new File(settings.getParentFile(),"hmgapi.neev-next");
                copy(settingsProposal,settingsNext);require(settingsNext.renameTo(settings),"network setting publish");
                File next=new File(mapdir,"iap2.neev-next");copy(proposal,next);
                require(next.renameTo(map),"map publish");
                int checkRc=engine("verify-map");
                tx.checkWritten();require(checkRc==0,"map verification failed");
                System.out.println("USB_STEP=install_mods");
                tx.intent(ID,new File(projection,"META-HMGAPI/manifest.json"));
                require(engine("install",projection.getPath(),"--uuid",UUID,"--from-nemesis")==0,"install "+ID);
                System.out.println("USB_STEP=verify_hooks");
                planAndCheckHooks();
                File network=under("/data/hmgapi/state/net.rules");
                require(network.isFile(),"projection network rules missing");
                String[] lines = Engine.read(network).split("\\n");
                for(String iface : new String[]{"wlan0","rtwlan0"}) {
                    boolean scoped=false;
                    for(String line : lines) {
                        if(line.contains(" -i "+iface+" ") && line.contains(" -s 192.168.43.0/24 ")
                                && line.contains(" --dport 7000 ") && line.contains(" -j ACCEPT"))scoped=true;
                    }
                    require(scoped,"projection network rule omitted: "+iface);
                }
                tx.commit();System.out.println("INSTALL_STAGED_APPLY_IN_HMG_API");
            } catch(Exception failure) {
                System.err.println("INSTALL_FAILED "+failure);
                try {tx.recover(undo);System.err.println("INSTALL_ROLLED_BACK; workspace retained");}
                catch(Exception recovery) {System.err.println("RECOVERY_STOPPED_KEEP_FILES "+recovery);}
                throw failure;
            }
        } finally {lock.release();lockFile.close();}
    }
}
