// SPDX-License-Identifier: AGPL-3.0-or-later
package kr.ioniq5.usbbridge;

import android.app.Activity;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.concurrent.atomic.AtomicInteger;

/** A foreground click in the OEM device list requests one ordinary CarPlay negotiation. */
public final class CarPlayRowRequest {
    public static final int UNAVAILABLE=0, ACCEPTED=1, CONNECTED=2, BUSY=3, PHONE_REQUIRED=4, TIMED_OUT=5;
    public static final String SETTINGS="com.android.btsettings", DIPO="com.daudio.app.dipo";
    public static final String ACTION="kr.ioniq5.usbbridge.action.REQUEST_CARPLAY";
    public static final String PERMISSION="android.permission.WRITE_SECURE_SETTINGS";
    public static final String ADDRESS="address", PROOF="origin", TIME="elapsedNanos";
    public static final long VALID_NS=3000000000L;
    private static final AtomicInteger sequence=new AtomicInteger();
    private CarPlayRowRequest() {}

    public interface Callback { void onResult(int status); }

    public static void request(Activity activity, BluetoothDevice phone, final Callback callback) {
        if (Looper.myLooper()!=Looper.getMainLooper()) throw new IllegalStateException("UI thread required");
        if (callback==null) return;
        if (activity==null || activity.isFinishing() || !activity.hasWindowFocus() || phone==null
                || !SETTINGS.equals(activity.getPackageName())
                || !"com.android.settings2.bluetooth.DeviceConnectionSettingActivity".equals(activity.getClass().getName())) {
            callback.onResult(UNAVAILABLE);
            return;
        }
        final Handler main=new Handler(Looper.getMainLooper());
        final PendingIntent proof;
        final Intent request=new Intent(ACTION).setPackage(DIPO);
        try {
            String address=phone.getAddress();
            if (phone.getBondState()!=BluetoothDevice.BOND_BONDED || !BluetoothAdapter.checkBluetoothAddress(address)) {
                callback.onResult(UNAVAILABLE);
                return;
            }
            proof=activity.createPendingResult(sequence.incrementAndGet(),new Intent(),PendingIntent.FLAG_ONE_SHOT);
            if (proof==null) { callback.onResult(UNAVAILABLE); return; }
            request.putExtra(ADDRESS,address).putExtra(TIME,SystemClock.elapsedRealtimeNanos()).putExtra(PROOF,proof);
        } catch (RuntimeException failure) {
            callback.onResult(UNAVAILABLE);
            return;
        }
        class Reply extends BroadcastReceiver implements Runnable {
            boolean done;
            void finish(int status) {
                if (done) return;
                done=true;
                main.removeCallbacks(this);
                proof.cancel();
                callback.onResult(status);
            }
            public void run() { finish(TIMED_OUT); }
            public void onReceive(Context context, Intent result) { finish(getResultCode()); }
        }
        Reply reply=new Reply();
        main.postDelayed(reply,4000);
        try {
            activity.sendOrderedBroadcast(request,null,reply,main,UNAVAILABLE,null,null);
        } catch (RuntimeException failure) {
            reply.finish(UNAVAILABLE);
        }
    }
}
