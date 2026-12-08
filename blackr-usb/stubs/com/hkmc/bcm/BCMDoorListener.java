// SPDX-License-Identifier: AGPL-3.0-or-later
package com.hkmc.bcm;

/** Compile-time signatures for the two callbacks used by HeadUnitPower. */
public class BCMDoorListener {
    public void onDoorStateChanged(int which, int state) {}
    public void onDoorStateChanged(int which, boolean opened) {}
}
