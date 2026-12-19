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
                    list.add(new Spot(name, lat, lon,
                            o.optLong("time", 0)));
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

    public static void save(Context ctx, ArrayList<Spot> list) {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < list.size(); i++) {
                Spot spot = list.get(i);
                JSONObject o = new JSONObject();
                o.put("name", spot.name);
                o.put("lat", spot.lat);
                o.put("lon", spot.lon);
                o.put("time", spot.time);
                arr.put(o);
            }
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            sp.edit().putString(KEY, arr.toString()).apply();
        } catch (Exception e) {
            // Ignore: saving a spot must never crash the app.
        }
    }
}
