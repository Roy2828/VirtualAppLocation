package io.virtualapp.location;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Stores friendly location names and recent mock location history in SharedPreferences.
 */
public final class LocationStorage {

    private static final String PREF_NAME = "virtual_location_meta";
    private static final String KEY_GLOBAL_LABEL = "label_global";
    private static final String KEY_APP_LABEL_PREFIX = "label_app_";
    private static final String KEY_HISTORY = "location_history";
    private static final int MAX_HISTORY = 15;

    public static class SavedLocation {
        public final String label;
        public final double latitude;
        public final double longitude;
        public final double altitude;
        public final float accuracy;

        public SavedLocation(String label, double latitude, double longitude, double altitude, float accuracy) {
            this.label = label;
            this.latitude = latitude;
            this.longitude = longitude;
            this.altitude = altitude;
            this.accuracy = accuracy;
        }

        public String getDisplayText() {
            String coords = String.format(Locale.US, "%.6f, %.6f", latitude, longitude);
            if (!TextUtils.isEmpty(label)) {
                return label + " (" + coords + ")";
            }
            return coords;
        }
    }

    private LocationStorage() {
    }

    private static SharedPreferences getPrefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static void setGlobalLabel(Context context, String label) {
        getPrefs(context).edit().putString(KEY_GLOBAL_LABEL, label == null ? "" : label).apply();
    }

    public static String getGlobalLabel(Context context) {
        return getPrefs(context).getString(KEY_GLOBAL_LABEL, "");
    }

    public static void setAppLabel(Context context, int userId, String pkg, String label) {
        getPrefs(context).edit().putString(appKey(userId, pkg), label == null ? "" : label).apply();
    }

    public static String getAppLabel(Context context, int userId, String pkg) {
        return getPrefs(context).getString(appKey(userId, pkg), "");
    }

    private static String appKey(int userId, String pkg) {
        return KEY_APP_LABEL_PREFIX + userId + "_" + pkg;
    }

    public static void addHistory(Context context, SavedLocation item) {
        if (item == null) {
            return;
        }
        List<SavedLocation> list = getHistory(context);
        List<SavedLocation> updated = new ArrayList<>();
        updated.add(item);
        for (SavedLocation old : list) {
            if (Math.abs(old.latitude - item.latitude) < 1e-5 && Math.abs(old.longitude - item.longitude) < 1e-5) {
                continue;
            }
            updated.add(old);
            if (updated.size() >= MAX_HISTORY) {
                break;
            }
        }
        JSONArray array = new JSONArray();
        for (SavedLocation entry : updated) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("label", entry.label == null ? "" : entry.label);
                obj.put("lat", entry.latitude);
                obj.put("lng", entry.longitude);
                obj.put("alt", entry.altitude);
                obj.put("acc", entry.accuracy);
                array.put(obj);
            } catch (Throwable ignored) {
            }
        }
        getPrefs(context).edit().putString(KEY_HISTORY, array.toString()).apply();
    }

    public static List<SavedLocation> getHistory(Context context) {
        List<SavedLocation> result = new ArrayList<>();
        String raw = getPrefs(context).getString(KEY_HISTORY, "");
        if (TextUtils.isEmpty(raw)) {
            return result;
        }
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null) {
                    continue;
                }
                result.add(new SavedLocation(
                        obj.optString("label", ""),
                        obj.optDouble("lat", 0.0),
                        obj.optDouble("lng", 0.0),
                        obj.optDouble("alt", 0.0),
                        (float) obj.optDouble("acc", 8.0)
                ));
            }
        } catch (Throwable ignored) {
        }
        return result;
    }
}
