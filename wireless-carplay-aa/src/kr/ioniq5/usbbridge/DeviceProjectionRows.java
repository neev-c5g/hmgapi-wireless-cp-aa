// SPDX-License-Identifier: AGPL-3.0-or-later
package kr.ioniq5.usbbridge;

import android.app.Activity;
import android.app.Application;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.AsyncTask;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.ModContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Adds the missing projection slot on the stock Korean 260902 paired-device screen. */
final class DeviceProjectionRows implements Application.ActivityLifecycleCallbacks {
    private static final String PACKAGE = "com.android.btsettings";
    private static final String ACTIVITY = "com.android.settings2.bluetooth.DeviceConnectionSettingActivity";
    private static final String PROJECTION = "com.daudio.app.phoneprojection";
    private static final int LIST = 0x7f08003f, REGULATION = 0x7f08003c;
    private static final int LABEL = 0x7f080006, BUTTONS = 0x7f0800ee, PROFILES = 0x7f0800e6;
    private static final int PHONE = 0x7f0800e7, OEM_PROJECTION = 0x7f0800ed, PROGRESS = 0x7f0800ef;
    private static final int CP_ICON = 0x7f020018, AA_ICON = 0x7f020006, GENERAL_ICON = 0x7f020057;
    static final int UNKNOWN = ProjectionRegistration.UNKNOWN, CARPLAY = ProjectionRegistration.CARPLAY,
            ANDROID_AUTO = ProjectionRegistration.ANDROID_AUTO;
    private final ModContext mod;
    private final Map<Activity, Screen> screens = new HashMap<Activity, Screen>();
    private static Application installed;

    static synchronized boolean install(ModContext mod, LoadedApp app) {
        if (!PACKAGE.equals(app.packageName) || !PACKAGE.equals(app.processName)) return false;
        if (app.context instanceof Application && installed != app.context) {
            Application application = (Application) app.context;
            application.registerActivityLifecycleCallbacks(new DeviceProjectionRows(mod));
            installed = application;
        }
        return true;
    }

    private DeviceProjectionRows(ModContext mod) { this.mod = mod; }

    @Override public void onActivityResumed(Activity activity) {
        if (!ACTIVITY.equals(activity.getClass().getName()) || screens.containsKey(activity)) return;
        Screen screen = new Screen(activity, mod);
        screens.put(activity, screen);
        screen.start();
    }

    @Override public void onActivityPaused(Activity activity) {
        Screen screen = screens.remove(activity);
        if (screen != null) screen.stop();
    }

    @Override public void onActivityDestroyed(Activity activity) { onActivityPaused(activity); }
    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}

    static int type(int registration, boolean apple) {
        if (registration == ANDROID_AUTO && apple) return UNKNOWN;
        if (registration == CARPLAY || apple) return CARPLAY;
        return registration == ANDROID_AUTO ? ANDROID_AUTO : UNKNOWN;
    }

    private static boolean apple(BluetoothDevice device) {
        try {
            return Integer.valueOf(76).equals(BluetoothDevice.class.getMethod("getVendor").invoke(device));
        } catch (Exception unavailable) {
            return false;
        }
    }

    private static final class Screen implements ViewTreeObserver.OnGlobalLayoutListener {
        final Activity activity;
        final ModContext mod;
        final View decor;
        final Map<View, Slot> slots = new HashMap<View, Slot>();
        final Map<String, Boolean> vendors = new HashMap<String, Boolean>();
        Map<String, Integer> known = new HashMap<String, Integer>();
        boolean active = true;
        Slot pending;

        Screen(Activity activity, ModContext mod) {
            this.activity = activity;
            this.mod = mod;
            decor = activity.getWindow().getDecorView();
        }

        void start() {
            decor.getViewTreeObserver().addOnGlobalLayoutListener(this);
            final Context context = activity.getApplicationContext();
            AsyncTask.execute(new Runnable() {
                @Override public void run() {
                    final Map<String, Integer> result = ProjectionRegistration.registrations(context);
                    activity.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (active) { known = result; onGlobalLayout(); }
                        }
                    });
                }
            });
        }

        void stop() {
            active = false;
            if (decor.getViewTreeObserver().isAlive()) decor.getViewTreeObserver().removeOnGlobalLayoutListener(this);
            for (Slot slot : slots.values()) slot.remove();
            slots.clear();
        }

        boolean available() {
            View restriction = decor.findViewById(REGULATION);
            return active && mod.enabled() && !activity.isFinishing()
                    && (restriction == null || !restriction.isShown());
        }

        @Override public void onGlobalLayout() {
            View listView = decor.findViewById(LIST);
            ArrayList<View> obsolete = new ArrayList<View>(slots.keySet());
            if (available() && listView instanceof ListView && listView.isShown()) {
                ListView list = (ListView) listView;
                for (int i = 0; i < list.getChildCount(); i++) {
                    View row = list.getChildAt(i);
                    BluetoothDevice device = deviceAt(list, row);
                    if (device == null) continue;
                    int kind = kind(device);
                    if (!eligible(list, row, kind)) continue;
                    if (kind == UNKNOWN) {
                        BluetoothClass phoneClass = device.getBluetoothClass();
                        if (phoneClass == null || phoneClass.getMajorDeviceClass() != BluetoothClass.Device.Major.PHONE) continue;
                    }
                    Slot slot = slots.get(row);
                    if (slot != null && !slot.attached()) {
                        slot.remove();
                        slots.remove(row);
                        obsolete.remove(row);
                        slot = null;
                    }
                    if (slot == null) {
                        slot = Slot.create(row, this);
                        if (slot == null) continue;
                        slots.put(row, slot);
                    }
                    slot.bind(device, kind, row.findViewById(OEM_PROJECTION).getVisibility() == View.VISIBLE);
                    obsolete.remove(row);
                }
            }
            for (View row : obsolete) slots.remove(row).remove();
        }

        private int kind(BluetoothDevice device) {
            String address = device.getAddress().toUpperCase(Locale.US);
            Boolean isApple = vendors.get(address);
            if (isApple == null) {
                isApple = apple(device);
                vendors.put(address, isApple);
            }
            Integer value = known.get(address);
            return type(value == null ? UNKNOWN : value.intValue(), isApple);
        }

        private static BluetoothDevice deviceAt(ListView list, View row) {
            int position = list.getPositionForView(row);
            if (position < 0 || position >= list.getCount()) return null;
            Object item = list.getItemAtPosition(position);
            if (!(item instanceof BluetoothDevice)) return null;
            BluetoothDevice device = (BluetoothDevice) item;
            return device.getBondState() == BluetoothDevice.BOND_BONDED && device.getAddress() != null ? device : null;
        }

        // The stock adapter uses different PNGs for connected and disconnected profiles.
        // Resources can create different BitmapDrawable instances backed by the same bitmap.
        private static boolean showsIcon(ImageButton button, int resource) {
            Drawable displayed = button.getDrawable();
            if (!(displayed instanceof BitmapDrawable)) return false;
            try {
                Drawable expected = button.getResources().getDrawable(resource);
                return expected instanceof BitmapDrawable && ((BitmapDrawable) displayed).getBitmap() != null
                        && ((BitmapDrawable) displayed).getBitmap() == ((BitmapDrawable) expected).getBitmap();
            } catch (android.content.res.Resources.NotFoundException unavailable) {
                return false;
            }
        }

        private boolean eligible(ListView list, View row, int kind) {
            View projection = row.findViewById(OEM_PROJECTION);
            View progress = row.findViewById(PROGRESS);
            View phone = row.findViewById(PHONE);
            if (!(projection instanceof ImageButton) || progress == null || progress.getVisibility() != View.GONE
                    || !(phone instanceof ImageButton) || !phone.isShown() || !phone.isEnabled()
                    || !phone.hasOnClickListeners()) return false;
            if (projection.getVisibility() == View.GONE) return true;
            // A separate retry action is available only beside a positively identified idle CarPlay button.
            // The OEM button still handles normal projection switching, permissions and disconnect.
            if (kind != CARPLAY || !projection.isShown() || !projection.isEnabled() || !projection.isClickable()
                    || !projection.hasOnClickListeners() || projection.isSelected()
                    || !showsIcon((ImageButton) projection, CP_ICON) || decor.findViewById(REGULATION) == null
                    || list.getChildCount() != list.getCount()) return false;
            for (int i = 0; i < list.getChildCount(); i++) {
                View peer = list.getChildAt(i);
                if (peer == row) continue;
                View peerProgress = peer.findViewById(PROGRESS), peerIcon = peer.findViewById(OEM_PROJECTION);
                if (peerProgress == null || peerProgress.getVisibility() != View.GONE || !(peerIcon instanceof ImageButton)) return false;
                if (peerIcon.isShown() && !showsIcon((ImageButton) peerIcon, CP_ICON)
                        && !showsIcon((ImageButton) peerIcon, AA_ICON)) return false;
            }
            return true;
        }

        private boolean same(Slot slot, BluetoothDevice target) {
            View list = decor.findViewById(LIST);
            return target != null && available() && activity.hasWindowFocus() && list instanceof ListView
                    && slots.get(slot.row) == slot && slot.attached()
                    && target.equals(slot.device) && target.equals(deviceAt((ListView) list, slot.row)) && slot.kind == kind(target)
                    && eligible((ListView) list, slot.row, slot.kind)
                    && slot.alongside == (slot.row.findViewById(OEM_PROJECTION).getVisibility() == View.VISIBLE);
        }

        void click(final Slot slot) {
            final BluetoothDevice target = slot.device;
            if (!same(slot, target) || decor.findViewById(LIST).isLayoutRequested()) return;
            if (slot.kind != CARPLAY) {
                try {
                    Intent intent = new Intent().setClassName(PROJECTION, PROJECTION + ".wireless.WPPSettingsActivity");
                    activity.startActivity(intent);
                } catch (RuntimeException unavailable) {
                    slot.feedback("다시 열기", "폰 프로젝션 설정 다시 열기");
                }
                return;
            }
            if (pending != null) {
                if (pending != slot) slot.feedback("연결 대기", "다른 연결 요청을 확인하고 있습니다.");
                return;
            }
            pending = slot;
            slot.feedback("연결 중", "CarPlay 연결 요청 중");
            CarPlayRowRequest.request(activity, target, new CarPlayRowRequest.Callback() {
                @Override public void onResult(int status) {
                    pending = null;
                    if (!same(slot, target) || slot.kind != CARPLAY) return;
                    if (status == CarPlayRowRequest.PHONE_REQUIRED) {
                        View phone = slot.row.findViewById(PHONE);
                        slot.feedback("전화 연결", "먼저 이 기기의 전화 버튼으로 연결해 주세요.");
                        if (!slot.alongside && !phone.isSelected() && phone.isClickable()
                                && !decor.findViewById(LIST).isLayoutRequested()) phone.performClick();
                    } else if (status == CarPlayRowRequest.BUSY) {
                        slot.feedback("연결 대기", "다른 연결이 진행 중입니다.");
                    } else if (status == CarPlayRowRequest.TIMED_OUT) {
                        slot.feedback("응답 없음", "CarPlay 연결 서비스가 응답하지 않았습니다.");
                    } else if (status == CarPlayRowRequest.ACCEPTED) {
                        slot.feedback("요청 보냄", "CarPlay 연결을 요청했습니다.");
                    } else if (status == CarPlayRowRequest.CONNECTED) {
                        slot.feedback("연결됨", "CarPlay가 연결되어 있습니다.");
                    } else {
                        slot.feedback("연결 실패", "CarPlay 연결 상태를 확인할 수 없습니다.");
                    }
                }
            });
        }

    }

    /** The stock profile button, its listener and the OEM progress indicator belong to the adapter. */
    private static final class Slot implements View.OnClickListener, Runnable {
        final View row;
        final Screen screen;
        final LinearLayout group;
        final FrameLayout cell;
        final ImageButton extra;
        final Button message;
        final View[] resized;
        final int[] base = new int[3], applied = new int[3];
        final int delta;
        BluetoothDevice device;
        int kind = -1;
        boolean alongside;

        static Slot create(View row, Screen screen) {
            View label = row.findViewById(LABEL), buttons = row.findViewById(BUTTONS), profiles = row.findViewById(PROFILES);
            ImageButton original = (ImageButton) row.findViewById(OEM_PROJECTION);
            if (!(profiles instanceof LinearLayout) || label == null || buttons == null
                    || original.getParent() != profiles || !(original.getLayoutParams() instanceof LinearLayout.LayoutParams)) return null;
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams((LinearLayout.LayoutParams) original.getLayoutParams());
            int delta = size.width + size.leftMargin + size.rightMargin;
            if (size.width <= 0 || delta <= 0 || label.getLayoutParams().width <= delta
                    || buttons.getLayoutParams().width <= 0 || profiles.getLayoutParams().width <= 0) return null;
            return new Slot(row, screen, (LinearLayout) profiles, label, buttons, original, size, delta);
        }

        Slot(View row, Screen screen, LinearLayout profiles, View label, View buttons,
                ImageButton original, LinearLayout.LayoutParams size, int delta) {
            this.row = row;
            this.screen = screen;
            this.group = profiles;
            this.delta = delta;
            resized = new View[]{label, buttons, profiles};
            for (int i = 0; i < resized.length; i++) applied[i] = Integer.MIN_VALUE;
            extra = new ImageButton(screen.activity);
            if (original.getBackground() != null && original.getBackground().getConstantState() != null) {
                extra.setBackground(original.getBackground().getConstantState().newDrawable(original.getResources()));
            }
            extra.setScaleType(original.getScaleType());
            extra.setPadding(original.getPaddingLeft(), original.getPaddingTop(), original.getPaddingRight(), original.getPaddingBottom());
            extra.setOnClickListener(this);
            message = new Button(screen.activity);
            message.setTextSize(14);
            message.setSingleLine();
            message.setPadding(0, 0, 0, 0);
            message.setOnClickListener(this);
            cell = new FrameLayout(screen.activity);
            cell.addView(extra, new FrameLayout.LayoutParams(-1, -1));
            cell.addView(message, new FrameLayout.LayoutParams(-1, -1));
            profiles.addView(cell, size);
        }

        void bind(BluetoothDevice device, int kind, boolean alongside) {
            if (this.kind != kind || this.alongside != alongside || !device.equals(this.device)) {
                this.device = device;
                this.kind = kind;
                this.alongside = alongside;
                cell.removeCallbacks(this);
                extra.setImageResource(kind == CARPLAY ? CP_ICON : kind == ANDROID_AUTO ? AA_ICON : GENERAL_ICON);
                extra.setContentDescription(kind == CARPLAY ? "CarPlay 연결" : kind == ANDROID_AUTO ? "Android Auto 설정" : "폰 프로젝션 설정");
                run();
            }
            for (int i = 0; i < resized.length; i++) {
                ViewGroup.LayoutParams params = resized[i].getLayoutParams();
                if (params.width == applied[i]) continue;
                base[i] = params.width;
                applied[i] = base[i] + (i == 0 ? -delta : delta);
                params.width = applied[i];
                resized[i].setLayoutParams(params);
            }
        }

        void feedback(String text, String description) {
            cell.removeCallbacks(this);
            message.setText(text);
            message.setContentDescription(description);
            extra.setVisibility(View.INVISIBLE);
            message.setVisibility(View.VISIBLE);
            cell.postDelayed(this, 4500);
        }

        @Override public void run() {
            message.setText("다시 연결");
            message.setContentDescription("이 기기의 CarPlay 다시 연결");
            extra.setVisibility(alongside ? View.INVISIBLE : View.VISIBLE);
            message.setVisibility(alongside ? View.VISIBLE : View.INVISIBLE);
        }

        @Override public void onClick(View view) {
            if ((view == extra || view == message) && view.isShown() && view.isEnabled()) screen.click(this);
        }

        boolean attached() {
            return cell.getParent() == group && row.findViewById(PROFILES) == group;
        }

        void remove() {
            extra.setOnClickListener(null);
            message.setOnClickListener(null);
            cell.removeCallbacks(this);
            group.removeView(cell);
            for (int i = 0; i < resized.length; i++) {
                ViewGroup.LayoutParams params = resized[i].getLayoutParams();
                if (params.width == applied[i]) {
                    params.width = base[i];
                    resized[i].setLayoutParams(params);
                }
            }
        }
    }
}
