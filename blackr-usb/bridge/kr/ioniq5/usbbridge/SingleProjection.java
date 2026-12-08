// SPDX-License-Identifier: AGPL-3.0-or-later
package kr.ioniq5.usbbridge;

import hmgapi.hook.LoadedApp;
import hmgapi.hook.ModContext;
import hmgapi.hook.ModEntry;
import hmgapi.mods.wireless.Wireless;

/** Keeps the two existing hook entries under the same HMG settings and enable state. */
public final class SingleProjection extends ModEntry {
    private final ModEntry[] entries = {new Wireless(), new UsbWifiBridge()};

    @Override public void zygoteInit(ModContext mod) {
        for (ModEntry entry : entries) {
            try { entry.zygoteInit(mod); }
            catch (Throwable failure) { mod.error(entry.getClass().getSimpleName() + " zygoteInit", failure); }
        }
    }

    @Override public void appLoaded(ModContext mod, LoadedApp app) {
        for (ModEntry entry : entries) {
            try { entry.appLoaded(mod, app); }
            catch (Throwable failure) { mod.error(entry.getClass().getSimpleName() + " appLoaded", failure); }
        }
    }

    @Override public void onSettingsChanged(ModContext mod) {
        for (ModEntry entry : entries) {
            try { entry.onSettingsChanged(mod); }
            catch (Throwable failure) { mod.error(entry.getClass().getSimpleName() + " onSettingsChanged", failure); }
        }
    }

    @Override public void onEnabled(ModContext mod, boolean enabled) {
        for (ModEntry entry : entries) {
            try { entry.onEnabled(mod, enabled); }
            catch (Throwable failure) { mod.error(entry.getClass().getSimpleName() + " onEnabled", failure); }
        }
    }
}
