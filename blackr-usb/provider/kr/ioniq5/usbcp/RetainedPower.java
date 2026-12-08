// SPDX-License-Identifier: AGPL-3.0-or-later
package kr.ioniq5.usbcp;

/** BCM ignition and front-left door events for the left-hand-drive NEEV. */
final class RetainedPower {
    String state = "ON", reason = "INPUT_UNCONFIRMED";
    long decisionNanos;
    private Boolean ignition, driverDoorOpen;
    private long lastInput;
    private boolean previousBoot;

    void restore(String saved, long nanos, String why) {
        if (nanos <= 0) return;
        if ("OFF".equals(saved) && "IGN_OFF_DRIVER_DOOR".equals(why)) {
            ignition = false;
        } else if ("ON".equals(saved) && "IGN_OFF_WAIT_DOOR".equals(why)) {
            ignition = false;
        } else if ("ON".equals(saved) && "IGN_ON".equals(why)) {
            ignition = true;
        } else return;
        state = saved;
        reason = why;
        decisionNanos = lastInput = nanos;
    }

    void restorePreviousBoot(String saved, String why, long now) {
        if (!("IGN_OFF_DRIVER_DOOR".equals(why) || "IGN_OFF_WAIT_DOOR".equals(why))) return;
        restore(saved, now, why);
        previousBoot = reason.equals(why);
    }

    private void decide(String next, String why, long time) {
        state = next;
        reason = why;
        decisionNanos = time;
    }

    void ignition(boolean on, boolean live, long time) {
        if (time < lastInput) return;
        lastInput = time;
        // The BCM's default unknown (-1) maps to false. A new OS boot discards
        // the prior BCM cache, so its positive initial ignition is current-trip
        // evidence even when the key was turned on before our listener registered.
        if (!live) {
            if (previousBoot && on) {
                previousBoot = false;
                ignition = true;
                decide("ON", "IGN_ON", time);
            } else if ("INPUT_UNCONFIRMED".equals(reason)) ignition = on;
            return;
        }
        previousBoot = false;
        Boolean before = ignition;
        ignition = on;
        if (on) {
            if (!"IGN_ON".equals(reason)) decide("ON", "IGN_ON", time);
        } else if (Boolean.TRUE.equals(before) && !"OFF".equals(state)) {
            decide("ON", "IGN_OFF_WAIT_DOOR", time);
        }
    }

    void door(int which, int opened, boolean live, long time) {
        if (which != 1 || (opened != 0 && opened != 1) || time < lastInput) return;
        lastInput = time;
        Boolean before = driverDoorOpen;
        driverDoorOpen = opened == 1;
        if (live && opened == 1 && !Boolean.TRUE.equals(before)
                && "IGN_OFF_WAIT_DOOR".equals(reason) && time > decisionNanos) {
            decide("OFF", "IGN_OFF_DRIVER_DOOR", time);
        }
    }
}
