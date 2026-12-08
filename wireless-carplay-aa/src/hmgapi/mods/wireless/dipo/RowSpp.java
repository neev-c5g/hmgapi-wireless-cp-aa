// SPDX-License-Identifier: AGPL-3.0-or-later
package hmgapi.mods.wireless.dipo;

import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Process;
import android.os.SystemClock;
import com.broadcom.bt.hfdevice.hfbtcm.HfDeviceBTCMManager;
import static kr.ioniq5.usbbridge.CarPlayRowRequest.*;

final class RowSpp {
    private static boolean registered, active;
    private static long latestRequest, generation, openingUntil;
    private static String activeAddress, attempted, opening;
    // Longer than the 20-second AP credential window. No periodic retry is scheduled.
    private static final long SILENT_ATTACH_MS=30000;
    private static long retryAfter;
    private static volatile boolean acknowledged;
    private static boolean retryQueued;
    private RowSpp() {}

    static synchronized void register(Context context) {
        if (registered || context==null || Process.myUid()!=1000 || !DIPO.equals(context.getPackageName())) return;
        BroadcastReceiver receiver=new BroadcastReceiver() {
            public void onReceive(Context c,Intent intent) {
                if (!isOrderedBroadcast() || intent==null || !ACTION.equals(intent.getAction()) || !DIPO.equals(intent.getPackage())) return;
                try {
                    PendingIntent proof=(PendingIntent)intent.getParcelableExtra(PROOF);
                    long stamp=intent.getLongExtra(TIME,0L), now=SystemClock.elapsedRealtimeNanos();
                    String address=intent.getStringExtra(ADDRESS);
                    if (proof==null || proof.getCreatorUid()!=1000 || !SETTINGS.equals(proof.getCreatorPackage())
                            || stamp<=latestRequest || stamp>now || now-stamp>VALID_NS
                            || !BluetoothAdapter.checkBluetoothAddress(address)) return;
                    latestRequest=stamp;
                    setResultCode(request(address,true));
                } catch (RuntimeException unavailable) { setResultCode(UNAVAILABLE); }
            }
        };
        context.registerReceiver(receiver,new IntentFilter(ACTION),PERMISSION,Bridge.handler());
        registered=true;
    }

    static boolean currentPhone(HfDeviceBTCMManager manager,String address) {
        if (manager==null || address==null) return false;
        BluetoothDevice phone=manager.IbtcmGetHfpConnectedDevice();
        return phone!=null && address.equalsIgnoreCase(phone.getAddress()) && Bridge.isApple(phone);
    }

    // Called only on the DiPO bridge worker. The original SPP status listener completes a new connection.
    static int request(String address,boolean explicit) {
        HfDeviceBTCMManager manager=Bridge.sBtcm;
        if (manager==null || !Bridge.enabled() || Bridge.context==null || Dipo.mod==null
                || !Dipo.mod.enabled() || !Dipo.mod.settingBoolean("bridge",true)) return UNAVAILABLE;
        if (Bridge.sUsb) return BUSY;
        synchronized (RowSpp.class) {
            if (active) return address.equalsIgnoreCase(activeAddress)?CONNECTED:BUSY;
        }
        if (Bridge.sCpClient || Bridge.sCpWireless) return BUSY;
        if (Bridge.sSession && (!explicit || !address.equalsIgnoreCase(Bridge.sAddr))) return BUSY;
        BluetoothDevice selected=manager.IbtcmGetHfpConnectedDevice();
        if (selected==null || !address.equalsIgnoreCase(selected.getAddress())) return Bridge.sSession?BUSY:PHONE_REQUIRED;
        if (!Bridge.isApple(selected)) return UNAVAILABLE;
        if (manager.IbtcmIsSppConnectedDevice(address)) return Bridge.onSppUp(address,explicit);
        if (Bridge.sSession) return BUSY;
        synchronized (RowSpp.class) {
            if (address.equalsIgnoreCase(opening) && SystemClock.elapsedRealtime()<openingUntil) return BUSY;
            opening=address;
            openingUntil=SystemClock.elapsedRealtime()+12000;
        }
        if (manager.IbtcmSppConnect(address)) return ACCEPTED;
        synchronized (RowSpp.class) { if (address.equalsIgnoreCase(opening)) opening=null; }
        return UNAVAILABLE;
    }

    static synchronized long claim(String address,boolean explicit) {
        if (active || (!explicit && address.equalsIgnoreCase(attempted))) return 0;
        if (Bridge.sSession && (!explicit || !address.equalsIgnoreCase(attempted) || acknowledged
                || retryAfter==0 || SystemClock.elapsedRealtime()<retryAfter)) return 0;
        retryQueued=Bridge.sSession;
        retryAfter=0;
        acknowledged=false;
        opening=null;
        attempted=address;
        return ++generation;
    }
    static synchronized long generation() { return generation; }
    static synchronized boolean sendAttach(long token,Context context,Intent intent) {
        if (generation!=token || active || (retryQueued && acknowledged)) return false;
        context.sendBroadcast(intent);
        retryQueued=false;
        retryAfter=SystemClock.elapsedRealtime()+SILENT_ATTACH_MS;
        return true;
    }
    static void progress() {
        if (acknowledged) return;
        synchronized (RowSpp.class) { if (attempted!=null) acknowledged=true; }
    }
    static synchronized void releaseUnsent(long token) {
        if (generation==token) { attempted=null; ++generation; }
    }
    static synchronized void down(String address) {
        if (address==null) return;
        boolean pending=address.equalsIgnoreCase(opening);
        boolean claimed=address.equalsIgnoreCase(attempted);
        if (pending) opening=null;
        if (claimed) attempted=null;
        if (pending || claimed) ++generation;
    }
    static synchronized void sessionStarted(int transport) {
        active=true;
        activeAddress=!Bridge.sUsb && (transport==1 || Bridge.sSession || Bridge.sCpClient)?Bridge.sAddr:null;
    }
    static synchronized void sessionEnded() { active=false; activeAddress=null; }
}
