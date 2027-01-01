package com.compassmap;

// One saved place. Plain data holder, plain Java, no lambdas.
public class Spot {
    public String name;
    public double lat;
    public double lon;
    public long time; // millis when saved
    public boolean hidden; // pin hidden on map (v1.30), still saved

    public Spot(String name, double lat, double lon, long time) {
        this.name = name;
        this.lat = lat;
        this.lon = lon;
        this.time = time;
    }
}
