package hmgapi.mods.wireless;

import android.content.ComponentName;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;

import hmgapi.hook.Car;
import hmgapi.hook.Hooks;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import hmgapi.hook.ModEntry;
import hmgapi.hook.Points;

/**
 * The Wireless mod's hooks (the rest of the mod is file changes in patches.json).
 *
 * Phone Projection menu (setting "menu"): with the wireless CarPlay/AA features
 * on, HKMC_BtSettings opens the wireless projection page for Settings > Phone
 * Projection (no split screen, and only phones the stock wireless service paired).
 * Stock US/Canada opens Device Connections. On US/Canada units the hook on the
 * "open the wireless page" call does what the non-wireless branch does instead.
 * Through HMG-API's hook points (btsettings.projection_helper.*): HMG-API's map for
 * this car says what they are in this build.
 *
 * The car's "connect a phone" popup (same setting "menu"): Mobis_SystemPopup
 * (com.mobis.system) reads the wireless CarPlay/AA features when it starts, and with
 * either on its Settings button opens com.daudio.app.deviceconnections, an app only the
 * builds that ship wireless projection have. This mod turns those features on, so on the
 * US/Canadian builds that button crashed com.mobis.system (ActivityNotFoundException).
 * The hook on Activity.startActivityForResult in that app sends it to Phone Projection's
 * own Device Connections page (what the button opens with the features off), only when
 * the unit has no such activity (hook point framework.activity.start_activity_for_result).
 *
 * USB drives (setting "usb_drives"): the Android Auto app (HKMC_GPM) starts a wired
 * session for every USB_DEVICE_ATTACHED, so a USB drive (install stick, music) leaves
 * GalConnectionManager "Already AA Starting" with a wired start that never connects, and
 * wireless Android Auto is refused until the head unit restarts. The hook on
 * Context.startService in that app drops a wired start (startMode 1) for a device whose
 * interfaces are all mass storage (8) or hub (9). Phones and devices with no interfaces
 * start as before (hook point framework.context_impl.start_service).
 */
public final class Wireless extends ModEntry {
    private final IdentityRegistry identity = new IdentityRegistry();
    private final java.io.File aaLibrary;
    private Boolean aaTbtSupported;

    public Wireless() {
        this(new java.io.File("/system/lib/libautoreceiver_infobank.so"));
    }

    /** Allows off-car tests to exercise the same capability check with private stock or fixtures. */
    Wireless(java.io.File aaLibrary) {
        this.aaLibrary = aaLibrary;
    }

    private boolean aaTbtSupported() {
        if (aaTbtSupported == null) aaTbtSupported = AaTbtSupport.supports(aaLibrary);
        return aaTbtSupported;
    }

    static final String BTSETTINGS = "com.android.btsettings";
    static final String SYSTEM_POPUP = "com.mobis.system";
    /** what the popup's Settings button opens with the wireless features on: not on US/Canadian builds */
    static final String INTEGRATED_PKG = "com.daudio.app.deviceconnections",
            INTEGRATED_CLASS = "com.daudio.app.deviceconnections.ui.connectivitySettings.PhoneProjectionSettingsActivity";
    /** what it opens with them off: Phone Projection's Device Connections page, on every build.
     *  Names, not ComponentNames: a static ComponentName would run Android code when the class loads */
    static final String PROJECTION_PKG = "com.daudio.app.phoneprojection",
            PROJECTION_CLASS = "com.daudio.app.phoneprojection.settings.ui.DeviceConnectionSettings";
    static final String GPM = "com.google.android.projection.sink";
    static final String GAL_SERVICE = "com.google.android.projection.service.GalReceiverService";
    static final int USB_CLASS_MASS_STORAGE = 8, USB_CLASS_HUB = 9;
    static final String HELPER = "btsettings.projection_helper";

    static final String NAVIGATION = "com.mnsoft.navi";
    static final String DIPO = "com.daudio.app.dipo";
    static final String IAP2 = "com.tcc.iap2server";
    /** from DiPO's CarPlay Bluetooth bridge: start / stop an iAP2 session over Bluetooth */
    static final String BT_ATTACHED = "com.ev6.cpwl.BT_ATTACHED", BT_DETACHED = "com.ev6.cpwl.BT_DETACHED";
    static final String USB_CARPLAY = "android.hardware.usb.action.CARPLAY_DEVICE_ATTACHED";
    static final String USB_DIGITAL_AUDIO = "android.hardware.usb.action.DIGITAL_AUDIO_DEVICE_ATTACHED";
    /** the iAP2 component of the Bluetooth session we asked for (0: none) */
    static volatile int btComponent;
    /** NavigationCluster's turn-by-turn calls: the car navigation's own guidance, off while a phone guides */
    static final String[] NAVI_TBT = { "update_tbt_info", "update_tbt_sub_info", "update_tbt_sub_info_b", "update_tbt_sub_info2",
        "update_tbt_sub_info2_b", "update_tbt_sub_info_2c", "update_remain_dis", "update_tp_crossroad_name",
        "update_tp_destination_name", "update_tp_turn_list", "update_tp_turn_list_new", "update_tp_lane_info", "update_lane_info" };

    @Override
    public void zygoteInit(final ModContext mod) {
        identity.logger(new IdentityRegistry.Logger() {
            @Override public void log(String message) { mod.log("CarPlay identity " + message); }
        });
        mod.publish(hmgapi.mods.wireless.api.CarPlayIdentification.SERVICE, identity);
    }

    @Override
    public void appLoaded(final ModContext mod, LoadedApp app) {
        if (NAVIGATION.equals(app.packageName)) navigation(mod, app);
        if (IAP2.equals(app.packageName)) iap2(mod, app);
        if (GPM.equals(app.packageName) && mod.settingBoolean("usb_drives", true)) usbDrives(mod, app);
        if (GPM.equals(app.packageName) && mod.settingBoolean("tbt", true)) gpmTurnByTurn(mod, app);
        // NEEV dongle build (from Korea Projection's korea-build): these menu points aren't declared, because a
        // declared point a Korean car's map lacks turns off every hook of this mod there (HookPlan).
        if (BTSETTINGS.equals(app.packageName) && mod.settingBoolean("menu", true) && MENU_DECLARED) phoneProjectionMenu(mod, app);
        if (SYSTEM_POPUP.equals(app.packageName) && mod.settingBoolean("menu", true) && MENU_DECLARED) popupSettings(mod, app);
        // Korea Projection port: wireless Android Auto uses the AP the dongle package runs (AaWifi, only while sys.kp.aa_ap=1)
        if ((GPM.equals(app.packageName) || AaWifi.PHONEPROJ.equals(app.packageName)) && mod.settingBoolean("aa_ap", true)) AaWifi.hook(mod, app);
        // Korea Projection port: resend wireless AA "ready" dropped while Phone Projection started late (AaReady)
        if (GPM.equals(app.packageName)) aaReady(mod, app, mod.settingBoolean("aa_ready_resend", true));
        if (DIPO.equals(app.packageName) && (mod.settingBoolean("tbt", true) || mod.settingBoolean("bridge", true) || mod.settingBoolean("audio", true))) dipo(mod, app);
    }

    /**
     * DiPO (CarPlay): turn-by-turn, the Bluetooth bridge and Wi-Fi audio, in the mod's DiPO part
     * (hmgapi.mods.wireless.dipo.Dipo), which links against DiPO's iAP2 and Bluetooth
     * libraries.
     */
    private void dipo(ModContext mod, LoadedApp app) {
        try {
            mod.appPart(app, "hmgapi.mods.wireless.dipo.Dipo").getMethod("start", ModContext.class, LoadedApp.class).invoke(null, mod, app);
        } catch (Throwable t) {
            mod.error("DiPO part", t instanceof java.lang.reflect.InvocationTargetException ? t.getCause() : t);
        }
    }

    /**
     * In the car navigation app, while a phone guides (Android Auto or CarPlay): its own
     * turn-by-turn calls to the cluster and HUD are skipped, so they don't fight the
     * phone's. Its speed limit, cameras, traps, warning distances and driver-assist data
     * still go through (phones carry none of that). Its lanes (updateLaneInfo) don't: with
     * no route it sends the lanes of every intersection it passes, none marked, in the
     * same 0xF1 frame as the phone's lanes for the next turn, which it overwrote (US
     * Ioniq 5, 2026-11-03). Framework calls only: no app names.
     */
    private void navigation(final ModContext mod, final LoadedApp app) {
        if (!mod.settingBoolean("tbt", true)) return;
        // Keep stock navigation available when this mod cannot supply AA turns. CarPlay
        // and cars with GPM's own turn-by-turn retain their existing arbitration.
        final boolean aaGuidance = Car.stepOfSpec() >= 999 || aaTbtSupported();
        MethodHook skip = new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param p) {
                if (Car.carPlayGuiding(app.context) || (aaGuidance && Car.androidAutoGuiding(app.context))) p.setResult(null);
            }
        };
        for (String m : NAVI_TBT) mod.hook(null, "framework.navigation_cluster." + m, skip);
        mod.log("navigation: turn-by-turn yields to " + (aaGuidance ? "Android Auto and CarPlay" : "CarPlay")
                + " in " + app.processName);
    }

    /**
     * The iAP2 server. Turn-by-turn ("tbt"): it offers RouteGuidance to the iPhone only
     * when the car's stepofspec is 999 or more (US/Canada: 105), so HMG-API sets that one
     * flag after it decides. Bluetooth bridge ("bridge"): DiPO's bridge asks for an iAP2
     * session over Bluetooth (BT_ATTACHED / BT_DETACHED, from apps holding
     * BLUETOOTH_PRIVILEGED); a USB CarPlay attach ends it first, before the server's own
     * receiver handles that attach.
     */
    private void iap2(final ModContext mod, LoadedApp app) {
        final ClassLoader cl = app.classLoader;
        // NEEV dongle build: the shared identity API hooks iap2.init_info.* points this build doesn't declare
        // (see MENU_DECLARED), so it stays off here.
        mod.log("CarPlay identity sharing: not in the NEEV dongle build");
        if (mod.settingBoolean("tbt", true)) {
            // Korea Projection 2.4.11 (F-8): hooked only when this car's map has it, not declared
            hookIfMapped(mod, cl, "iap2.init_info.check_supports_features", new After() {
                @Override
                public void after(MethodHook.Param p) {
                    try {
                        Points.field(cl, "iap2.init_info.route_guidance").setInt(null, 1);
                    } catch (Exception e) {
                        mod.error("route guidance flag", e);
                    }
                }
            });
        }
        if (!mod.settingBoolean("bridge", true)) return;
        mod.hook(cl, "iap2.service.on_create", new MethodHook() {
            @Override
            protected void afterHookedMethod(Param p) {
                final Object svc = p.thisObject;
                IntentFilter f = new IntentFilter();
                f.addAction(BT_ATTACHED);
                f.addAction(BT_DETACHED);
                ((Context) svc).registerReceiver(new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent i) {
                        try {
                            if (BT_ATTACHED.equals(i.getAction())) btAttach(mod, cl, svc, i);
                            else stopBt(mod, cl, svc, "detach");
                        } catch (Throwable t) {
                            mod.error("bridge " + i.getAction(), t);
                        }
                    }
                }, f, "android.permission.BLUETOOTH_PRIVILEGED", null);
                mod.log("bridge: iAP2 listens for DiPO's Bluetooth sessions");
            }
        });
        mod.hook(cl, "iap2.service_receiver.on_receive", new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param p) {
                Intent i = (Intent) p.args[1];
                String a = i == null ? null : i.getAction();
                if (!USB_CARPLAY.equals(a) && !USB_DIGITAL_AUDIO.equals(a)) return;
                try {
                    stopBt(mod, cl, Points.get(cl, "iap2.service_receiver.service", p.thisObject), "usb attach");
                } catch (Throwable t) {
                    mod.error("bridge: usb attach", t);
                }
            }
        });
    }

    static void btAttach(ModContext mod, ClassLoader cl, Object svc, Intent i) {
        int comp = i.getIntExtra("component", 4);
        if (comp < 3 || comp > 5) comp = 4;
        String serial = i.getStringExtra("serial");
        if (btComponent == 0 && Boolean.TRUE.equals(Points.call(cl, "iap2.service.is_connected", null))) {
            mod.log("bridge: attach ignored, another iAP2 session is up (component "
                    + Points.call(cl, "iap2.service.get_component", null) + ")");
            return;
        }
        stopBt(mod, cl, svc, "re-attach");
        btComponent = comp;
        Points.call(cl, "iap2.service.set_device_serial", svc, serial);
        Points.call(cl, "iap2.service.receive_connect", svc, comp);
        mod.log("bridge: Bluetooth iAP2 session requested, component " + comp + " serial " + serial);
    }

    static void stopBt(ModContext mod, ClassLoader cl, Object svc, String why) {
        int c = btComponent;
        if (c == 0) return;
        btComponent = 0;
        Points.call(cl, "iap2.service.set_device_serial", svc, (Object) null);
        Points.call(cl, "iap2.service.receive_disconnect", svc, c);
        mod.log("bridge: Bluetooth iAP2 session stopped, component " + c + " (" + why + ")");
    }

    /**
     * Android Auto turn-by-turn (GPM). GPM's own turn-by-turn manager only exists when
     * the car's stepofspec is 999 or more (US/Canada: 105), and it claims the cluster in a
     * way these cars don't give back. HMG-API leaves GPM's manager off and runs its own
     * (AaTurns) from the AA library's callbacks, sending through HMG-API's Cluster API.
     * GPM tells the phone its cluster takes pictures (IMAGE); HMG-API says ENUM, so the
     * phone sends turn data the cluster can show. One AaTurns per connection (GalReceiver),
     * all on one thread.
     */
    private void gpmTurnByTurn(final ModContext mod, final LoadedApp app) {
        final ClassLoader cl = app.classLoader;
        if (Car.stepOfSpec() >= 999) {
            mod.log("Android Auto: stepofspec is 999 or more, GPM's own turn-by-turn runs (HMG-API's stays off)");
            return;
        }
        // nativePatch is asynchronous and returns no success result. Do not install
        // its dependent Java hooks on an unknown library,
        // even if an owner saved tbt=true. CarPlay and the USB-drive hook are separate.
        if (!aaTbtSupported()) {
            mod.log("Android Auto: cluster/HUD turn-by-turn off; stock library has no verified recipe or could not be read");
            return;
        }
        // the AA library: protocol 1.6 and the turn-by-turn extras packed into its callbacks, in memory (file stays stock)
        mod.nativePatch(app, "libautoreceiver_infobank.so");
        mod.hook(cl, "gpm.navigation_status.init", new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param p) {
                if (p.args[3] == Points.get(cl, "gpm.cluster_type.image", null)) p.args[3] = Points.get(cl, "gpm.cluster_type.enum", null);
            }
        });
        final java.util.Map<Object, AaTurns> turns = new java.util.WeakHashMap<Object, AaTurns>();
        final android.os.HandlerThread thread = new android.os.HandlerThread("hmgapi-aa-tbt");
        thread.start();
        final android.os.Handler handler = new android.os.Handler(thread.getLooper());
        abstract class OnTurns extends MethodHook {
            abstract void run(AaTurns t, Object[] a);

            /** receiver: the GalReceiver; create: make its AaTurns if there's none yet */
            void post(final Object receiver, final boolean create, final Object[] args) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            AaTurns t;
                            synchronized (turns) {
                                t = turns.get(receiver);
                                if (t == null && create) {
                                    hmgapi.hook.Cluster c = hmgapi.hook.Cluster.of(app.context);
                                    if (c == null) return;
                                    turns.put(receiver, t = new AaTurns(app.context, c, handler));
                                    t.standardTurns = mod.settingBoolean("tbt_standard", false);
                                    mod.log("Android Auto: navigation callback received; cluster bridge created"
                                            + (t.standardTurns ? " (standard turns)" : ""));
                                }
                            }
                            if (t != null) OnTurns.this.run(t, args);
                        } catch (Throwable x) {
                            mod.error("Android Auto turn-by-turn", x);
                        }
                    }
                });
            }

            @Override
            protected void afterHookedMethod(Param p) {
                post(Points.get(cl, "gpm.navigation_status.receiver", p.thisObject), true, p.args.clone());
            }
        }
        mod.hook(cl, "gpm.navigation_status.next_turn", new OnTurns() {
            @Override
            void run(AaTurns t, Object[] a) {
                t.nextTurn((String) a[0], (Integer) a[1], (Integer) a[2], (Integer) a[4], (Integer) a[5]);
            }
        });
        mod.hook(cl, "gpm.navigation_status.next_turn_distance", new OnTurns() {
            @Override
            void run(AaTurns t, Object[] a) {
                t.nextTurnDistance((Integer) a[0], (Integer) a[1], (Integer) a[2], (Integer) a[3]);
            }
        });
        mod.hook(cl, "gpm.navigation_status.status", new OnTurns() {
            @Override
            void run(AaTurns t, Object[] a) {
                t.status((Integer) a[0]);
            }
        });
        mod.hook(cl, "gpm.receiver.send_navigation_focus", new OnTurns() {
            @Override
            void run(AaTurns t, Object[] a) {
                if (a[0].equals(Points.get(cl, "gpm.receiver.focus_native", null))) t.stop();
            }

            @Override
            protected void afterHookedMethod(Param p) {
                post(p.thisObject, false, p.args.clone());
            }
        });
        mod.hook(cl, "gpm.receiver.destroy", new OnTurns() {
            @Override
            void run(AaTurns t, Object[] a) {
                t.end();
                synchronized (turns) {
                    turns.values().remove(t);
                }
            }

            @Override
            protected void beforeHookedMethod(Param p) {
                post(p.thisObject, false, new Object[0]);
            }

            @Override
            protected void afterHookedMethod(Param p) {}
        });
    }

    private void usbDrives(final ModContext mod, LoadedApp app) {
        mod.hook(null, "framework.context_impl.start_service", new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param p) {
                Intent i = (Intent) p.args[0];
                ComponentName c = i == null ? null : i.getComponent();
                if (c == null || !GAL_SERVICE.equals(c.getClassName()) || i.getIntExtra("startMode", -1) != 1) return;
                UsbDevice d = i.getParcelableExtra("device");
                if (!notPhone(d)) return;
                p.setResult(null);
                mod.log("USB drive or hub (" + d.getDeviceName() + "), not starting wired Android Auto");
            }
        });
        mod.log("USB drive hook in " + app.processName);
    }

    /** true when the device has interfaces and every one is mass storage or a hub */
    static boolean notPhone(UsbDevice d) {
        if (d == null || d.getInterfaceCount() == 0) return false;
        for (int k = 0; k < d.getInterfaceCount(); k++) {
            int cls = d.getInterface(k).getInterfaceClass();
            if (cls != USB_CLASS_MASS_STORAGE && cls != USB_CLASS_HUB) return false;
        }
        return true;
    }

    /** the "connect a phone" popup's Settings button: Phone Projection's page when this build lacks the other */
    private void popupSettings(final ModContext mod, LoadedApp app) {
        mod.hook(null, "framework.activity.start_activity_for_result", new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param p) {
                Intent i = (Intent) p.args[0];
                ComponentName to = i == null ? null : i.getComponent();
                if (to == null || !INTEGRATED_PKG.equals(to.getPackageName()) || !INTEGRATED_CLASS.equals(to.getClassName())) return;
                Context c = (Context) p.thisObject;
                if (c.getPackageManager().resolveActivity(i, 0) != null) return;   // a build with that app: as stock
                i.setClassName(PROJECTION_PKG, PROJECTION_CLASS);
                mod.log("Phone Projection: the car's popup opens Phone Projection's settings (no Device Connections app on this build)");
            }
        });
        mod.log("Phone Projection popup hook in " + app.processName);
    }

    private void phoneProjectionMenu(final ModContext mod, LoadedApp app) {
        final ClassLoader cl = app.classLoader;
        mod.hook(cl, HELPER + ".open_wireless_page", new MethodHook() {
            @Override
            protected void beforeHookedMethod(Param p) {
                int region = Car.region();
                if (region != Car.REGION_US && region != Car.REGION_CANADA) return;   // other regions: stock choice
                Context c = (Context) p.args[0];
                if (Boolean.TRUE.equals(Points.call(cl, HELPER + ".device_connections_available", null))) {
                    Points.call(cl, HELPER + ".open_device_connections", null, c, 1);
                } else {
                    Points.call(cl, HELPER + ".open_other_page", null, c);
                }
                p.setResult(null);
                mod.log("Phone Projection: Device Connections (US/Canada), not the wireless page");
            }
        });
        mod.log("Phone Projection menu hook in " + app.processName);
    }

    // ---- Ported from Korea Projection's HMG-API korea-build (StopDragon/HMG-API, wireless-carplay-aa 2.4.11, AGPL-3.0) ----

    /** NEEV dongle build: the Settings menu points stay undeclared (Korea Projection 2.4.11) */
    static final boolean MENU_DECLARED = false;

    /** 2.4.11(F-8): 선언하지 않은 지점의 "원래 메서드 뒤" 할 일. hookIfMapped가 mod.enabled()를 먼저 본다(ModContext.Guard와 같게) */
    interface After {
        void after(MethodHook.Param p);
    }

    static boolean hookIfMapped(final ModContext mod, ClassLoader cl, String id, final After after) {
        if (!Points.has(id)) {
            mod.log(id + " isn't mapped on this car: not hooked, that part off (others on)");
            return false;
        }
        try {
            java.lang.reflect.Method m = Points.method(cl, id);
            Class<?>[] t = m.getParameterTypes();
            Object[] a = new Object[t.length + 1];
            System.arraycopy(t, 0, a, 0, t.length);
            // 선언한 지점의 Guard처럼 모드가 꺼져 있으면 그대로 통과한다
            a[t.length] = new MethodHook() {
                @Override
                protected void afterHookedMethod(Param p) {
                    if (!mod.enabled()) return;
                    after.after(p);
                }
            };
            Hooks.findAndHookMethod(m.getDeclaringClass(), m.getName(), a);
            return true;
        } catch (Throwable e) {
            mod.log(id + ": not hooked (" + e.getClass().getSimpleName() + "), that part off");
            return false;
        }
    }

    /** AaReady 훅이 이 프로세스에 걸렸다(한 번만) */
    private static boolean aaReadyHooked;

    /**
     * 1.7.3(A-1): GPM의 GalReceiverService$PPActionListener.runningPP() 뒤에, 패키지 신호(sys.kp.aa_ap=1, AaWifi.on)가
     * 있으면 0.5초 뒤 GPM 메인 스레드에서 한 번 AaReady.resend를 부른다(PPService의 binder 호출을 붙잡지 않게, GPM의 다른
     * 처리와 같은 스레드에서). 신호가 아직 0이면 1초마다 최대 60초 다시 보고 1이 되면 한 번 부른다(B-1, 1.7.4). 반복 타이머는 남지 않는다. 설정 aa_ready_resend가 꺼져 있으면 훅을 걸지 않는다
     * (AaReady.install). HMG-API 지도에 없는 메서드라 Hooks로 직접 건다. 없으면 한 줄 남기고 넘어간다.
     * 리뷰 반영: GalReceiverService.requestWLDeviceReadyStatusUpdate 앞에서 기기별 준비(1) 시각을 적어(AaReady.noteReady),
     * PP가 뜬 뒤 순정이 이미 보낸 기기는 다시 보내지 않는다. 이 훅을 못 걸면 전처럼 모두 보낸다.
     */
    private static synchronized void aaReady(final ModContext mod, final LoadedApp app, boolean setting) {
        if (aaReadyHooked) return;
        aaReadyHooked = true;
        try {
            AaReady.install(setting, new AaReady.Installer() {
                @Override
                public void install() {
                    aaReadyHooks(mod, app);
                }
            });
        } catch (Throwable t) {
            mod.log(AaReady.LINE + "훅 없음 (" + t.getClass().getSimpleName() + ")");
        }
    }

    /** aaReady의 두 훅(설정이 켜졌을 때만 불림) */
    private static void aaReadyHooks(final ModContext mod, final LoadedApp app) {
        final AaReady.Log log = new AaReady.Log() {
            @Override
            public void line(String s) {
                mod.log(s);
            }
        };
        try {
            Class<?> gal = Class.forName(AaReady.GAL_SERVICE, false, app.classLoader);
            Hooks.findAndHookMethod(gal, "requestWLDeviceReadyStatusUpdate", "android.phoneprojection.WLDeviceInfo", int.class, new MethodHook() {
                @Override
                protected void beforeHookedMethod(Param p) {
                    // 2.4.10(I-3): 그때의 신호도 넘긴다. 신호 0에서 온 준비(1)는 PP가 버렸으므로 "이미 보냄"으로 세지 않는다
                    AaReady.noteReady(p.args[0], p.args[1], android.os.SystemClock.elapsedRealtime(), AaWifi.on(mod));
                }
            });
        } catch (Throwable t) {
            mod.log(AaReady.LINE + "준비 시각 훅 없음, 모두 다시 보냄 (" + t.getClass().getSimpleName() + ")");
        }
        try {
            final Class<?> c = Class.forName(AaReady.PP_LISTENER, false, app.classLoader);
            Hooks.findAndHookMethod(c, "runningPP", new MethodHook() {
                @Override
                protected void afterHookedMethod(Param p) {
                    final Object listener = p.thisObject;
                    final long since = android.os.SystemClock.elapsedRealtime();
                    // B-1(1.7.4): 신호가 아직 0이면 AaReady가 1초마다 최대 60초 다시 본다(그 뒤 반드시 끝남)
                    AaReady.onRunningPP(new AaReady.Signal() {
                        @Override
                        public boolean on() {
                            return AaWifi.on(mod);
                        }

                        @Override
                        public boolean modOff() {
                            return !mod.enabled();
                        }
                    }, new AaReady.Scheduler() {
                        @Override
                        public void postDelayed(Runnable r, long ms) {
                            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(r, ms);
                        }
                    }, new Runnable() {
                        @Override
                        public void run() {
                            try {
                                AaReady.resend(app.classLoader, listener, log, since, android.os.SystemClock.elapsedRealtime());
                            } catch (Throwable t) {
                                mod.log(AaReady.LINE + "못 함 (" + t.getClass().getSimpleName() + ")");
                            }
                        }
                    }, log);
                }
            });
            mod.log("Android Auto: ready resend hook in " + app.processName + " (active only while " + AaWifi.PROP + "=1)");
        } catch (Throwable t) {
            mod.log(AaReady.LINE + "훅 없음: GPM 구조가 다름 (" + t.getClass().getSimpleName() + ")");
        }
    }


}
