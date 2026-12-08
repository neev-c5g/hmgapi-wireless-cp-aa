package kr.ioniq5.usbcp;

public final class IgnitionDoorTest {
    private static final String BOOT = "abcdef12-3456-789a-bcde-123456789abc";

    private static void expect(RetainedPower p, String state, String reason, long decision) {
        if (!p.state.equals(state) || !p.reason.equals(reason) || p.decisionNanos != decision) {
            throw new AssertionError(p.state + " " + p.reason + " " + p.decisionNanos);
        }
    }
    private static PowerLatch.Event evidence(String value) {
        return PowerReaderEvidence.parse("5 " + value.replace("BOOT", BOOT),
                BOOT, 5000000000L, true);
    }
    public static void main(String[] args) {
        RetainedPower p = new RetainedPower();
        p.ignition(false, false, 1);
        p.door(1, 1, false, 2);
        p.ignition(false, true, 3);
        expect(p, "ON", "INPUT_UNCONFIRMED", 0);
        p.ignition(true, true, 4);
        p.door(1, 0, true, 5);
        p.door(1, 1, true, 6);
        expect(p, "ON", "IGN_ON", 4);
        p.ignition(false, true, 7);
        p.door(1, 1, true, 8); // duplicate open after opening before key-off
        p.door(2, 1, true, 9);
        p.door(1, -1, true, 10);
        expect(p, "ON", "IGN_OFF_WAIT_DOOR", 7);
        p.door(1, 0, true, 11);
        p.door(1, 1, true, 12);
        p.door(1, 0, true, 13);
        p.ignition(false, true, 14);
        p.ignition(true, true, 9); // an out-of-order callback
        expect(p, "OFF", "IGN_OFF_DRIVER_DOOR", 12);

        RetainedPower restart = new RetainedPower();
        restart.restore(p.state, p.decisionNanos, p.reason);
        restart.ignition(true, false, 15);
        restart.door(1, 0, false, 16);
        expect(restart, "OFF", "IGN_OFF_DRIVER_DOOR", 12);
        restart.ignition(true, true, 17);
        restart.door(1, 1, true, 18);
        expect(restart, "ON", "IGN_ON", 17);

        RetainedPower waiting = new RetainedPower();
        waiting.restore("ON", 30, "IGN_OFF_WAIT_DOOR");
        waiting.door(1, 1, false, 31); // registration replay is never a new opening
        waiting.door(1, 0, true, 32);
        waiting.door(1, 1, true, 33);
        expect(waiting, "OFF", "IGN_OFF_DRIVER_DOOR", 33);

        RetainedPower installedWhileDriving = new RetainedPower();
        installedWhileDriving.ignition(true, false, 40);
        installedWhileDriving.door(1, 0, false, 41);
        installedWhileDriving.ignition(false, true, 42);
        installedWhileDriving.door(1, 1, true, 43);
        expect(installedWhileDriving, "OFF", "IGN_OFF_DRIVER_DOOR", 43);

        RetainedPower parkedReboot = new RetainedPower();
        parkedReboot.restorePreviousBoot("OFF", "IGN_OFF_DRIVER_DOOR", 1);
        parkedReboot.ignition(false, false, 2);
        parkedReboot.door(1, 0, false, 3);
        expect(parkedReboot, "OFF", "IGN_OFF_DRIVER_DOOR", 1);
        parkedReboot.ignition(true, true, 4);
        expect(parkedReboot, "ON", "IGN_ON", 4);
        RetainedPower newTrip = new RetainedPower();
        newTrip.restorePreviousBoot("OFF", "IGN_OFF_DRIVER_DOOR", 1);
        newTrip.ignition(true, false, 2);
        expect(newTrip, "ON", "IGN_ON", 2);

        if (evidence("OFF unknown BOOT 7 MICOM_OFF") != null
                || evidence("OFF unknown BOOT 7 BCM_OFF") != null
                || evidence("ON unknown BOOT 7 MICOM_ACC_ON") != null
                || evidence("OFF unknown BOOT 7 IGN_OFF_DRIVER_DOOR") == null
                || evidence("ON unknown BOOT 8 IGN_ON") == null) {
            throw new AssertionError("unexpected evidence from the provider reader");
        }
    }
}
