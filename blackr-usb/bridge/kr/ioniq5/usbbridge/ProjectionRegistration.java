// SPDX-License-Identifier: AGPL-3.0-or-later
package kr.ioniq5.usbbridge;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Reads the stock wireless projection registrations for the active driver. */
public final class ProjectionRegistration {
    static final int UNKNOWN = 0, CARPLAY = 1, ANDROID_AUTO = 2;
    private static final Uri DEVICES = Uri.parse(
            "content://com.daudio.app.phoneprojection.wireless.provider.WPPDBProvider/device_list");
    private static final Pattern ADDRESS = Pattern.compile("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}");

    private ProjectionRegistration() {}

    public static boolean validAddress(String address) {
        return address != null && ADDRESS.matcher(address).matches()
                && !"00:00:00:00:00:00".equals(address) && !"02:00:00:00:00:00".equals(address)
                && !"FF:FF:FF:FF:FF:FF".equalsIgnoreCase(address);
    }

    static Map<String, Integer> registrations(Context context) {
        Map<String, Integer> result = new HashMap<String, Integer>();
        if (context == null) return result;
        try {
            Class<?> cls = context.getClassLoader().loadClass("com.hkmc.userprofile.UserProfileManager");
            Object profile = cls.getConstructor(Context.class).newInstance(context);
            Method activeDriver = cls.getMethod("getUserType");
            int user = (Integer) activeDriver.invoke(profile);
            if (user < 0) return result;
            Cursor cursor = context.getContentResolver().query(DEVICES,
                    new String[]{"bt_address", "pp_type", "user_type"},
                    "user_type=?", new String[]{String.valueOf(user)}, null);
            if (cursor == null) return result;
            try {
                while (cursor.moveToNext()) {
                    if (cursor.isNull(2) || cursor.getInt(2) != user) continue;
                    String address = cursor.getString(0);
                    if (!validAddress(address)) continue;
                    String key = address.toUpperCase(Locale.US);
                    int kind = cursor.getInt(1);
                    if (result.containsKey(key) || (kind != CARPLAY && kind != ANDROID_AUTO)) kind = UNKNOWN;
                    result.put(key, kind);
                }
            } finally {
                cursor.close();
            }
            if (user != (Integer) activeDriver.invoke(profile)) result.clear();
        } catch (Exception unavailable) {
            result.clear();
        }
        return result;
    }

    public static boolean isCarPlay(Context context, String address) {
        return validAddress(address) && Integer.valueOf(CARPLAY).equals(
                registrations(context).get(address.toUpperCase(Locale.US)));
    }
}
