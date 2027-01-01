package com.compassmap;

// One saved place. Plain data holder, plain Java, no lambdas.
public class Spot {
    // Pin colour palette (v1.31). Index 0 is the original red pin;
    // stored per spot in the spots JSON, absent = 0.
    public static final int[] PIN_COLORS = new int[]{
            0xFFD32F2F, // red (original)
            0xFF1463D8, // blue
            0xFF16A34A, // green
            0xFFEA580C, // orange
            0xFF7C3AED, // purple
            0xFF0D9488}; // teal
    public static final String[] PIN_COLOR_NAMES = new String[]{
            "Red", "Blue", "Green", "Orange", "Purple", "Teal"};

    public String name;
    public double lat;
    public double lon;
    public long time; // millis when saved
    public boolean hidden; // pin hidden on map (v1.30), still saved
    public int color; // PIN_COLORS index (v1.31), 0 = red
    public String note = ""; // free-text note (v1.31), may be empty

    public static int clampColor(int color) {
        if (color < 0 || color >= PIN_COLORS.length) return 0;
        return color;
    }

    public Spot(String name, double lat, double lon, long time) {
        this.name = name;
        this.lat = lat;
        this.lon = lon;
        this.time = time;
    }
}
