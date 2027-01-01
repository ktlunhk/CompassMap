package com.compassmap;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

// Saves / loads spots in SharedPreferences as JSON (org.json is built into Android).
public class SpotStore {
    private static final String PREFS = "compassmap_spots";
    private static final String KEY = "spots_json";

    public static ArrayList<Spot> load(Context ctx) {
        ArrayList<Spot> list = new ArrayList<Spot>();
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String s = sp.getString(KEY, null);
        if (s == null || s.length() == 0) return list;
        try {
            JSONArray arr = new JSONArray(s);
            for (int i = 0; i < arr.length(); i++) {
                // One bad entry must not wipe the rest.
                try {
                    JSONObject o = arr.getJSONObject(i);
                    String name = o.optString("name", "Spot");
                    if (name.length() > 40) name = name.substring(0, 40);
                    double lat = o.optDouble("lat", Double.NaN);
                    double lon = o.optDouble("lon", Double.NaN);
                    if (Double.isNaN(lat) || Double.isNaN(lon)
                            || lat < -90 || lat > 90
                            || lon < -180 || lon > 180) {
                        continue;
                    }
                    Spot spot = new Spot(name, lat, lon,
                            o.optLong("time", 0));
                    // v1.30: absent in older saves = visible.
                    spot.hidden = o.optBoolean("hidden", false);
                    // v1.31: absent in older saves = red, no note.
                    spot.color = Spot.clampColor(o.optInt("color", 0));
                    String note = o.optString("note", "");
                    if (note.length() > 200) {
                        note = note.substring(0, 200);
                    }
                    spot.note = note;
                    list.add(spot);
                } catch (Exception e) {
                    // Skip this entry, keep the others.
                }
            }
        } catch (Exception e) {
            // Corrupt data: start empty rather than crash.
            list.clear();
        }
        return list;
    }

    // Signature unchanged (void). Each entry is validated and written
    // independently: one invalid spot (null, NaN / out-of-range
    // coordinates -- JSONObject.put throws on NaN) is skipped instead
    // of silently discarding the whole save.
    public static void save(Context ctx, ArrayList<Spot> list) {
        if (ctx == null || list == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < list.size(); i++) {
                try {
                    Spot spot = list.get(i);
                    if (spot == null
                            || Double.isNaN(spot.lat) || Double.isNaN(spot.lon)
                            || Double.isInfinite(spot.lat)
                            || Double.isInfinite(spot.lon)
                            || spot.lat < -90 || spot.lat > 90
                            || spot.lon < -180 || spot.lon > 180) {
                        continue; // skip this entry, keep the others
                    }
                    String name = spot.name == null ? "Spot" : spot.name;
                    if (name.length() > 40) name = name.substring(0, 40);
                    JSONObject o = new JSONObject();
                    o.put("name", name);
                    o.put("lat", spot.lat);
                    o.put("lon", spot.lon);
                    o.put("time", spot.time);
                    if (spot.hidden) o.put("hidden", true);
                    int color = Spot.clampColor(spot.color);
                    if (color != 0) o.put("color", color);
                    String note = spot.note == null ? "" : spot.note;
                    if (note.length() > 200) {
                        note = note.substring(0, 200);
                    }
                    if (note.length() > 0) o.put("note", note);
                    arr.put(o);
                } catch (Exception e) {
                    // Skip this entry, keep the others.
                }
            }
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            sp.edit().putString(KEY, arr.toString()).apply();
        } catch (Exception e) {
            // Ignore: saving a spot must never crash the app.
        }
    }
}
