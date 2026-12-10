package hmgapi.mods.wireless.dipo;

/**
 * ApCheck 시험(1.7.2 P-7 모드 부분): Bridge.ensureHotspot이 순정 AP 켜기를 부를지. 실제 WifiManager·NetworkInterface 호출은
 * 안드로이드에 묶여 있어 시험하지 않고, 그 값으로 정하는 부분만 본다.
 */
public final class ApCheckTest {
    static int fail;

    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) fail = 1;
    }

    public static void main(String[] a) {
        check("P-7: stock AP already on in mode 2: skipped as before",
                ApCheck.decide(true, 2, "", null) == ApCheck.SKIP_STOCK_ON);
        check("P-7: our AP address on wlan0 (package hotspot.sh AP_IP): stock AP-on skipped (wifi_ap_on not rewritten)",
                ApCheck.decide(false, 0, "", new String[] { "192.168.43.1" }) == ApCheck.SKIP_OURS);
        check("P-7: sys.kp.aa_ap=1 (the package saw our AP): skipped even if wlan0 can't be read",
                ApCheck.decide(false, 0, "1", null) == ApCheck.SKIP_OURS);
        check("P-7: no AP of ours (another address, aa_ap 0, nothing on wlan0): the stock AP-on is called as before",
                ApCheck.decide(false, 0, "0", new String[] { "192.168.0.1" }) == ApCheck.CALL
                        && ApCheck.decide(false, -1, "", new String[0]) == ApCheck.CALL
                        && ApCheck.decide(false, 0, "", null) == ApCheck.CALL);
        check("P-7: stock AP on but not mode 2 and nothing of ours: called (as before)",
                ApCheck.decide(true, 1, "", null) == ApCheck.CALL);
        check("review 6: the framework knows an AP that isn't mode 2 (e.g. a stock hotspot on the same default address): called as before, not skipped",
                ApCheck.decide(true, 1, "", new String[] { "192.168.43.1" }) == ApCheck.CALL
                        && ApCheck.decide(true, 0, "1", new String[] { "192.168.43.1" }) == ApCheck.CALL);
        check("P-7: the address matches the package's AP_IP", "192.168.43.1".equals(ApCheck.OUR_AP_IP) && "sys.kp.aa_ap".equals(ApCheck.AA_AP_PROP));
        // F-2(2.4.11, #231 모하비 HM22, triage.md 5장): 동글 설정 차가 이번 부팅을 내비 Wi-Fi로 넘겼는데(sys.kp.dongle=0) 내장 칩이 없어 wlan0이 없으면
        // 순정 AP 켜기를 부르지 않는다. 부르면 순정이 wifi_ap_on을 1로 다시 저장해 다음 부팅에도 bcmdhd가 먼저 올라 동글을 못 쓴다
        check("F-2 #231: dongle setting 1, this boot fell back (sys.kp.dongle 0), no wlan0: stock AP-on skipped",
                ApCheck.dongleNoChip("1", "0", false, true));
        check("F-2: dongle setting 1, the boot property not set yet, no wlan0: skipped too",
                ApCheck.dongleNoChip("1", "", false, true));
        check("F-2: dongle setting 1, fell back, wlan0 there (the built-in chip works, stock AP path cars): called as before",
                !ApCheck.dongleNoChip("1", "0", true, true));
        check("F-2: no dongle setting (0 or empty): called as before, with or without wlan0",
                !ApCheck.dongleNoChip("0", "0", false, true) && !ApCheck.dongleNoChip("", "", false, true) && !ApCheck.dongleNoChip(null, null, false, true));
        check("F-2: a dongle boot (sys.kp.dongle 1) is the existing skip, not this one",
                !ApCheck.dongleNoChip("1", "1", false, true));
        // 2차 리뷰 1: 동글 차는 순정 Wi-Fi 저장값을 0으로 두어 bcmdhd가 안 올라오면 칩이 돼도 wlan0이 없다. 칩 없음은 "bcmdhd는 올라왔는데 wlan0 없음"
        // (패키지 dg_bcm_harmless와 같은 짝, #231). bcmdhd가 없으면 순정 AP 켜기가 드라이버를 올려 AP가 뜨는 차가 있으므로 예전처럼 부른다
        check("F-2 review 2: no bcmdhd loaded (wlan0 missing only because the saved Wi-Fi values are 0): called as before",
                !ApCheck.dongleNoChip("1", "0", false, false));
        check("F-2: the property names are the package's (hotspot.sh DG_PROP persist.kp.wifi_dongle, DG_KPROP sys.kp.dongle)",
                "persist.kp.wifi_dongle".equals(ApCheck.DONGLE_SET_PROP) && "sys.kp.dongle".equals(ApCheck.DONGLE_BOOT_PROP));
        System.exit(fail);
    }
}
