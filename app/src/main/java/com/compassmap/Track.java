package com.compassmap;

import java.util.ArrayList;

// A recorded or imported GPS track (v1.32). Pure Java (no
// Android imports) so GPX export/import can be sanity-tested
// on a desktop JVM. Points keep elevation NaN when the fix or
// file did not carry one.
//
// Segments (v1.33): a point with segmentStart=true begins a
// new segment; no distance, duration or drawn line crosses
// the break before it. GPX import sets it at <trkseg>/<trk>
// boundaries and the recorder sets it after a background/GPS
// gap, so neither inflates the stats with a straight leg
// across the gap. The first point is implicitly a start.
public class Track {

    public static class Point {
        public double lat;
        public double lon;
        public double ele; // metres, NaN = unknown
        public long time; // epoch millis, 0 = unknown
        public boolean segmentStart = false;

        public Point(double lat, double lon, double ele, long time) {
            this.lat = lat;
            this.lon = lon;
            this.ele = ele;
            this.time = time;
        }
    }

    public String name;
    public long startTime; // epoch millis
    public boolean shown = true; // drawn on the map
    // Active recording time captured at Stop (v1.34), so the
    // saved duration equals the REC elapsed readout the user
    // just saw. 0 = unknown (imported/recovered track):
    // durationMillis() then sums point times as before.
    public long recordedDurationMillis = 0;
    public final ArrayList<Point> points = new ArrayList<Point>();

    public Track(String name, long startTime) {
        this.name = name == null ? "Track" : name;
        this.startTime = startTime;
    }

    public static boolean validLatLon(double lat, double lon) {
        return !Double.isNaN(lat) && !Double.isNaN(lon)
                && !Double.isInfinite(lat) && !Double.isInfinite(lon)
                && lat >= -90 && lat <= 90
                && lon >= -180 && lon <= 180;
    }

    // Total path length in metres (haversine, mean Earth
    // radius), summed within segments only.
    public double distanceMetres() {
        double total = 0;
        for (int i = 1; i < points.size(); i++) {
            Point a = points.get(i - 1);
            Point b = points.get(i);
            if (b.segmentStart) continue;
            if (!validLatLon(a.lat, a.lon)
                    || !validLatLon(b.lat, b.lon)) {
                continue;
            }
            total += haversineMetres(a.lat, a.lon, b.lat, b.lon);
        }
        return total;
    }

    // Recorded tracks report the active elapsed captured at
    // Stop (v1.34): point-time sums disagreed with the live
    // readout by the seed age, stationary tail, and short
    // background gaps. Imported/recovered tracks sum
    // within-segment point times, so GPX segment gaps do
    // not count. 0 when times unknown.
    public long durationMillis() {
        if (recordedDurationMillis > 0) {
            return recordedDurationMillis;
        }
        long total = 0;
        for (int i = 1; i < points.size(); i++) {
            Point a = points.get(i - 1);
            Point b = points.get(i);
            if (b.segmentStart) continue;
            if (a.time > 0 && b.time > a.time) {
                total += b.time - a.time;
            }
        }
        return total;
    }

    public static double haversineMetres(double lat1, double lon1,
                                         double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double sLat = Math.sin(dLat / 2.0);
        double sLon = Math.sin(dLon / 2.0);
        double a = sLat * sLat
                + Math.cos(Math.toRadians(lat1))
                        * Math.cos(Math.toRadians(lat2))
                        * sLon * sLon;
        if (a > 1.0) a = 1.0;
        return 6371000.0 * 2.0 * Math.atan2(Math.sqrt(a),
                Math.sqrt(1.0 - a));
    }
}
