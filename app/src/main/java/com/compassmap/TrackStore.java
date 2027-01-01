package com.compassmap;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

// Saves / loads tracks in SharedPreferences as JSON (v1.32),
// mirroring SpotStore. Saved tracks live under tracks_json;
// the in-progress recording is kept under recording_json
// (rewritten throttled, flushed on pause, v1.33), so if
// Android kills the app mid-recording the points so far
// survive and are restored as a saved track on the next
// start. Points are compact [lat, lon, ele, time] arrays
// (ele null = unknown), with a fifth element 1 marking a
// segment start (v1.33; older rows simply lack it).
public class TrackStore {
    private static final String PREFS = "compassmap_tracks";
    private static final String KEY_TRACKS = "tracks_json";
    private static final String KEY_RECORDING = "recording_json";

    public static ArrayList<Track> load(Context ctx) {
        ArrayList<Track> list = new ArrayList<Track>();
        SharedPreferences sp = ctx.getSharedPreferences(
                PREFS, Context.MODE_PRIVATE);
        String s = sp.getString(KEY_TRACKS, null);
        if (s == null || s.length() == 0) return list;
        try {
            JSONArray arr = new JSONArray(s);
            for (int i = 0; i < arr.length(); i++) {
                try {
                    Track track = fromJson(arr.getJSONObject(i));
                    if (track != null && track.points.size() >= 2) {
                        list.add(track);
                    }
                } catch (Exception e) {
                    // Skip this entry, keep the others.
                }
            }
        } catch (Exception e) {
            list.clear();
        }
        return list;
    }

    public static void save(Context ctx, ArrayList<Track> list) {
        if (ctx == null || list == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < list.size(); i++) {
                try {
                    JSONObject o = toJson(list.get(i));
                    if (o != null) arr.put(o);
                } catch (Exception e) {
                    // Skip this entry, keep the others.
                }
            }
            SharedPreferences sp = ctx.getSharedPreferences(
                    PREFS, Context.MODE_PRIVATE);
            sp.edit().putString(KEY_TRACKS, arr.toString()).apply();
        } catch (Exception e) {
            // Saving a track must never crash the app.
        }
    }

    public static void saveRecording(Context ctx, Track track) {
        if (ctx == null || track == null) return;
        try {
            JSONObject o = toJson(track);
            if (o == null) return;
            SharedPreferences sp = ctx.getSharedPreferences(
                    PREFS, Context.MODE_PRIVATE);
            sp.edit().putString(KEY_RECORDING, o.toString()).apply();
        } catch (Exception e) {
            // Ignore: recording continues in memory.
        }
    }

    // The interrupted recording, or null. Does not clear it;
    // the caller clears after restoring/discarding.
    public static Track loadRecording(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(
                    PREFS, Context.MODE_PRIVATE);
            String s = sp.getString(KEY_RECORDING, null);
            if (s == null || s.length() == 0) return null;
            return fromJson(new JSONObject(s));
        } catch (Exception e) {
            return null;
        }
    }

    // Stop-recording write (v1.33): saved tracks and the
    // recording clear land in ONE editor transaction, so a
    // kill between two async writes can neither lose the
    // finished track nor resurrect it as a recovered one.
    public static void saveTracksAndClearRecording(
            Context ctx, ArrayList<Track> list) {
        if (ctx == null || list == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < list.size(); i++) {
                try {
                    JSONObject o = toJson(list.get(i));
                    if (o != null) arr.put(o);
                } catch (Exception e) {
                    // Skip this entry, keep the others.
                }
            }
            SharedPreferences sp = ctx.getSharedPreferences(
                    PREFS, Context.MODE_PRIVATE);
            sp.edit().putString(KEY_TRACKS, arr.toString())
                    .remove(KEY_RECORDING).apply();
        } catch (Exception e) {
            // Saving a track must never crash the app.
        }
    }

    public static void clearRecording(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(
                    PREFS, Context.MODE_PRIVATE);
            sp.edit().remove(KEY_RECORDING).apply();
        } catch (Exception e) {
            // Ignore.
        }
    }

    private static JSONObject toJson(Track track) throws Exception {
        if (track == null) return null;
        JSONObject o = new JSONObject();
        String name = track.name == null ? "Track" : track.name;
        if (name.length() > 60) name = name.substring(0, 60);
        o.put("name", name);
        o.put("start", track.startTime);
        if (!track.shown) o.put("shown", false);
        if (track.recordedDurationMillis > 0) {
            o.put("duration", track.recordedDurationMillis);
        }
        JSONArray pts = new JSONArray();
        for (int i = 0; i < track.points.size(); i++) {
            Track.Point p = track.points.get(i);
            if (Double.isNaN(p.lat) || Double.isNaN(p.lon)
                    || p.lat < -90 || p.lat > 90
                    || p.lon < -180 || p.lon > 180) {
                continue;
            }
            JSONArray row = new JSONArray();
            row.put(p.lat);
            row.put(p.lon);
            if (Double.isNaN(p.ele) || Double.isInfinite(p.ele)) {
                row.put(JSONObject.NULL);
            } else {
                row.put(p.ele);
            }
            row.put(p.time);
            if (p.segmentStart) row.put(1);
            pts.put(row);
        }
        o.put("points", pts);
        return o;
    }

    private static Track fromJson(JSONObject o) {
        String name = o.optString("name", "Track");
        if (name.length() > 60) name = name.substring(0, 60);
        Track track = new Track(name, o.optLong("start", 0));
        track.shown = o.optBoolean("shown", true);
        track.recordedDurationMillis =
                Math.max(0, o.optLong("duration", 0));
        JSONArray pts = o.optJSONArray("points");
        if (pts == null) return track;
        for (int i = 0; i < pts.length(); i++) {
            try {
                JSONArray row = pts.getJSONArray(i);
                double lat = row.optDouble(0, Double.NaN);
                double lon = row.optDouble(1, Double.NaN);
                if (Double.isNaN(lat) || Double.isNaN(lon)
                        || lat < -90 || lat > 90
                        || lon < -180 || lon > 180) {
                    continue;
                }
                double ele = row.isNull(2)
                        ? Double.NaN : row.optDouble(2, Double.NaN);
                long time = row.optLong(3, 0);
                Track.Point point =
                        new Track.Point(lat, lon, ele, time);
                point.segmentStart = row.optInt(4, 0) == 1;
                track.points.add(point);
            } catch (Exception e) {
                // Skip this point, keep the rest.
            }
        }
        if (track.startTime <= 0 && !track.points.isEmpty()) {
            track.startTime = track.points.get(0).time;
        }
        return track;
    }
}
