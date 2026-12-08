package kr.ioniq5.usbbridge.setup;

import java.io.*;
import java.security.MessageDigest;

/**
 * Low-level candidate for interrupted-install recovery. Call only while the
 * HMG engine lock is held. No path discovery or package actions are done here.
 */
public final class DurableJournal {
    public interface RemoveOwnedMod {
        /** Must verify all signed contents and expected author, not only manifest bytes. */
        boolean verify(String id, File mod) throws Exception;
        void remove(String id) throws Exception;
    }
    private static final String[] IDS={"neev-usb-wifi", "neev-usb-wireless", "neev-usb-wifi-bridge"};
    private final File dir, mods, map, check, settings;
    public DurableJournal(File dir, File mods, File map, File check, File settings) throws Exception {
        this.dir=safe(dir);this.mods=safe(mods);this.map=safe(map);this.check=safe(check);this.settings=safe(settings);
        if (!mods.isDirectory() || !map.isFile()) throw new IOException("state not ready");
    }
    private static File safe(File f) throws IOException {
        if (!f.getAbsoluteFile().equals(f.getCanonicalFile())) throw new IOException("symlink: "+f);
        return f;
    }
    private static void bytes(File f, byte[] data) throws Exception {
        safe(f); if(f.exists())throw new IOException("already exists: "+f);
        FileOutputStream out=new FileOutputStream(f);try {out.write(data);out.getFD().sync();}finally{out.close();}
    }
    private static byte[] read(File f) throws Exception {
        safe(f);if(!f.isFile() || f.length()>4000000)throw new IOException("unsafe read: "+f);
        ByteArrayOutputStream b=new ByteArrayOutputStream();InputStream in=new FileInputStream(f);
        try{byte[] x=new byte[8192];int n;while((n=in.read(x))!=-1)b.write(x,0,n);}finally{in.close();}return b.toByteArray();
    }
    private static String hash(File f) throws Exception {
        MessageDigest d=MessageDigest.getInstance("SHA-256");byte[] b=read(f);byte[] h=d.digest(b);
        StringBuilder s=new StringBuilder();for(byte x:h)s.append(String.format(java.util.Locale.US,"%02x",x&255));return s.toString();
    }
    private static String string(File f) throws Exception{return new String(read(f),"UTF-8").trim();}
    private File record(String n) throws Exception {return safe(new File(dir,n));}
    public void begin(File proposal,File settingsProposal) throws Exception {
        if(dir.exists()||!dir.mkdir())throw new IOException("journal exists or cannot create");
        bytes(record("map-before"),read(map));
        bytes(record("map-target"),hash(proposal).getBytes("UTF-8"));
        bytes(record("map-before-hash"),hash(map).getBytes("UTF-8"));
        if(check.exists()) bytes(record("check-before"),read(check));
        else bytes(record("check-absent"),"absent\n".getBytes("UTF-8"));
        if(settings.exists()) bytes(record("settings-before"),read(settings));
        else bytes(record("settings-absent"),"absent\n".getBytes("UTF-8"));
        bytes(record("settings-target"),hash(settingsProposal).getBytes("UTF-8"));
    }
    /** Call only after this lock owner's verify-map completed. A crash before
     * this record is saved causes recovery to preserve an unrecognised receipt. */
    public void checkWritten() throws Exception {
        if(!check.isFile())throw new IOException("check receipt missing");
        File temp=record("check-owned-next");
        bytes(temp,hash(check).getBytes("UTF-8"));
        if(!temp.renameTo(record("check-owned")))throw new IOException("receipt marker publish");
    }
    public void intent(String id,File packageManifest) throws Exception {
        int index=-1;for(int i=0;i<IDS.length;i++)if(IDS[i].equals(id))index=i;
        if(index<0)throw new IOException("unrecognised id");
        File mod=safe(new File(mods,id));if(mod.exists())throw new IOException("preexisting mod");
        bytes(record("intent-"+id),hash(packageManifest).getBytes("UTF-8"));
    }
    public void commit() throws Exception { bytes(record("committed"),"ok\n".getBytes("UTF-8")); }
    public boolean committed() throws Exception {
        File f=record("committed");return f.isFile() && "ok".equals(string(f));
    }
    /** Reject conflicts before touching anything, then remove only exact owned mods. */
    public void recover(RemoveOwnedMod remove) throws Exception {
        if(!dir.isDirectory())throw new IOException("journal missing");
        String before=string(record("map-before-hash")),target=string(record("map-target"));
        if(!before.equals(hash(record("map-before"))))throw new IOException("backup mismatch");
        String current=hash(map);
        if(!before.equals(current)&&!target.equals(current))throw new IOException("map changed; preserving it");
        File checkBefore=record("check-before"),checkAbsent=record("check-absent"),checkOwned=record("check-owned");
        if(checkBefore.exists()==checkAbsent.exists())throw new IOException("receipt backup invalid");
        boolean checkIsOriginal=checkBefore.exists()?check.isFile()&&hash(checkBefore).equals(hash(check)):!check.exists();
        boolean checkIsOurs=checkOwned.isFile()&&check.isFile()&&string(checkOwned).equals(hash(check));
        if(!checkIsOriginal&&!checkIsOurs)throw new IOException("check receipt changed; preserving it");
        File settingsBefore=record("settings-before"),settingsAbsent=record("settings-absent");
        if(settingsBefore.exists()==settingsAbsent.exists())throw new IOException("settings backup invalid");
        boolean settingsIsOriginal=settingsBefore.exists()?settings.isFile()&&hash(settingsBefore).equals(hash(settings)):!settings.exists();
        boolean settingsIsOurs=settings.isFile()&&string(record("settings-target")).equals(hash(settings));
        if(!settingsIsOriginal&&!settingsIsOurs)throw new IOException("settings changed; preserving them");
        for(String id:IDS){
            File intent=record("intent-"+id),mod=safe(new File(mods,id));
            if(!intent.exists() || !mod.exists())continue;
            File manifest=safe(new File(mod,"META-HMGAPI/manifest.json"));
            if(!manifest.isFile() || !string(intent).equals(hash(manifest)) || !remove.verify(id,mod))
                throw new IOException("mod changed; preserving "+id);
        }
        for(int i=IDS.length-1;i>=0;i--){
            String id=IDS[i];File intent=record("intent-"+id),mod=safe(new File(mods,id));
            if(intent.exists()&&mod.exists())remove.remove(id);
            if(mod.exists()&&intent.exists())throw new IOException("mod removal incomplete: "+id);
        }
        if(target.equals(current)&&!before.equals(current)) {
            File next=safe(new File(map.getParentFile(),map.getName()+".neev-restore"));
            bytes(next,read(record("map-before")));
            if(!next.renameTo(map))throw new IOException("map restore failed");
        }
        if(!before.equals(hash(map)))throw new IOException("map restore mismatch");
        if(!checkIsOriginal) {
            if(checkBefore.exists()) {
                File next=safe(new File(check.getParentFile(),check.getName()+".neev-restore"));
                bytes(next,read(checkBefore));
                if(!next.renameTo(check))throw new IOException("check restore failed");
            } else if(!check.delete())throw new IOException("check delete failed");
        }
        if(!settingsIsOriginal) {
            if(settingsBefore.exists()) {
                File next=safe(new File(settings.getParentFile(),settings.getName()+".neev-restore"));
                bytes(next,read(settingsBefore));
                if(!next.renameTo(settings))throw new IOException("settings restore failed");
            } else if(!settings.delete())throw new IOException("settings delete failed");
        }
        File receipt=record("rolled-back");
        if(receipt.exists()) {
            if(!receipt.isFile() || !"ok".equals(string(receipt)))throw new IOException("rollback receipt invalid");
        } else bytes(receipt,"ok\n".getBytes("UTF-8"));
        // Keep journal as a receipt. Explicit, ownership-checked cleanup is a
        // separate operation, not recursive deletion of unknown data.
    }
}
