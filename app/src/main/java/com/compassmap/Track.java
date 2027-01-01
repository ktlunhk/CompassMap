package com.compassmap;

import java.util.ArrayList;

// A recorded or imported GPS track (v1.32). Pure Java (no
// Android imports) so GPX export/import can be sanity-tested
// on a desktop JVM. Points keep elevation NaN when the fix or
// file did not carry one.
public class Track {

    public static class Point {
        public double lat;
        public double lon;
        public double ele; // metres, NaN = unknown
        public long time; // epoch millis, 0 = unknown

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
    public final ArrayList<Point> points = new ArrayList<Point>();

    public Track(String name, long startTime) {
        this.name = name == null ? "Track" : name;
        this.startTime = startTime;
    }

    // Total path length in metres (haversine, mean Earth radius).
    public double distanceMetres() {
        double total = 0;
        for (int i = 1; i < points.size(); i++) {
            Point a = points.get(i - 1);
            Point b = points.get(i);
            total += haversineMetres(a.lat, a.lon, b.lat, b.lon);
        }
        return total;
    }

    // Last point time - first point time; falls back to the
    // start time for a single-point track. 0 when unknown.
    public long durationMillis() {
        if (points.isEmpty()) return 0;
        long first = points.get(0).time;
        long last = points.get(points.size() - 1).time;
        if (first <= 0) first = startTime;
        if (last <= first) return 0;
        return last - first;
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
