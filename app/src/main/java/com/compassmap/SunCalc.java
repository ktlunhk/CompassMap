package com.compassmap;

import java.util.Calendar;
import java.util.TimeZone;

// Offline sun position and sunrise/sunset (v1.28), standard NOAA
// solar calculations. No network, no API key: everything comes
// from latitude, longitude and the clock. Accuracy is about a
// degree of azimuth and a couple of minutes of time, plenty for
// a compass marker and a sunrise/sunset readout. Plain Java with
// no Android dependencies so the maths can be checked anywhere.
public class SunCalc {

    private SunCalc() {
    }

    private static double norm360(double degrees) {
        double d = degrees % 360.0;
        if (d < 0) d += 360.0;
        return d;
    }

    // True azimuth of the sun in degrees (0 = north, clockwise)
    // at the given place and moment, for the dial marker.
    public static double sunAzimuth(double lat, double lon,
                                    long timeMillis) {
        double[] pos = sunPosition(lat, lon, timeMillis);
        return pos[0];
    }

    // Sun altitude in degrees above the horizon (negative at
    // night) at the given place and moment.
    public static double sunAltitude(double lat, double lon,
                                     long timeMillis) {
        double[] pos = sunPosition(lat, lon, timeMillis);
        return pos[1];
    }

    // Returns {azimuthDegrees, altitudeDegrees}.
    private static double[] sunPosition(double lat, double lon,
                                        long timeMillis) {
        // Julian centuries since J2000.0.
        double jd = timeMillis / 86400000.0 + 2440587.5;
        double t = (jd - 2451545.0) / 36525.0;

        double meanLong = norm360(280.46646
                + t * (36000.76983 + 0.0003032 * t));
        double meanAnomaly = 357.52911
                + t * (35999.05029 - 0.0001537 * t);
        double ecc = 0.016708634
                - t * (0.000042037 + 0.0000001267 * t);
        double mRad = Math.toRadians(meanAnomaly);
        double eqCenter = Math.sin(mRad)
                * (1.914602 - t * (0.004817 + 0.000014 * t))
                + Math.sin(2 * mRad) * (0.019993 - 0.000101 * t)
                + Math.sin(3 * mRad) * 0.000289;
        double trueLong = meanLong + eqCenter;
        double omega = 125.04 - 1934.136 * t;
        double apparentLong = trueLong - 0.00569
                - 0.00478 * Math.sin(Math.toRadians(omega));
        double meanObliq = 23.0 + (26.0
                + ((21.448 - t * (46.815 + t * (0.00059
                        - t * 0.001813))) / 60.0)) / 60.0;
        double obliqCorr = meanObliq + 0.00256
                * Math.cos(Math.toRadians(omega));
        double decl = Math.toDegrees(Math.asin(
                Math.sin(Math.toRadians(obliqCorr))
                        * Math.sin(Math.toRadians(apparentLong))));

        double varY = Math.tan(Math.toRadians(obliqCorr) / 2.0);
        varY = varY * varY;
        double eqTime = 4.0 * Math.toDegrees(
                varY * Math.sin(2 * Math.toRadians(meanLong))
                        - 2.0 * ecc * Math.sin(mRad)
                        + 4.0 * ecc * varY * Math.sin(mRad)
                                * Math.cos(2 * Math.toRadians(meanLong))
                        - 0.5 * varY * varY
                                * Math.sin(4 * Math.toRadians(meanLong))
                        - 1.25 * ecc * ecc * Math.sin(2 * mRad));

        // True solar time in minutes of the UTC day.
        double utcMinutes = (timeMillis % 86400000L) / 60000.0;
        if (utcMinutes < 0) utcMinutes += 1440.0;
        double solarTime = utcMinutes + eqTime + 4.0 * lon;
        double hourAngle = solarTime / 4.0 - 180.0;
        if (hourAngle < -180.0) hourAngle += 360.0;

        double latRad = Math.toRadians(lat);
        double declRad = Math.toRadians(decl);
        double haRad = Math.toRadians(hourAngle);
        double cosZenith = Math.sin(latRad) * Math.sin(declRad)
                + Math.cos(latRad) * Math.cos(declRad)
                        * Math.cos(haRad);
        if (cosZenith > 1.0) cosZenith = 1.0;
        if (cosZenith < -1.0) cosZenith = -1.0;
        double altitude = 90.0 - Math.toDegrees(Math.acos(cosZenith));

        double azimuth = Math.toDegrees(Math.atan2(Math.sin(haRad),
                Math.cos(haRad) * Math.sin(latRad)
                        - Math.tan(declRad) * Math.cos(latRad)))
                + 180.0;
        return new double[]{norm360(azimuth), altitude};
    }

    // Sunrise and sunset epoch millis for the local day that
    // contains dayMillis, in the given time zone. Either entry
    // is -1 when the sun does not rise/set that day (polar day
    // or night). Zenith 90.833 degrees (refraction + disc).
    public static long[] sunriseSunset(double lat, double lon,
                                       long dayMillis, TimeZone tz) {
        Calendar local = Calendar.getInstance(tz);
        local.setTimeInMillis(dayMillis);
        int year = local.get(Calendar.YEAR);
        int month = local.get(Calendar.MONTH);
        int day = local.get(Calendar.DAY_OF_MONTH);
        int dayOfYear = local.get(Calendar.DAY_OF_YEAR);

        Calendar dayStart = Calendar.getInstance(tz);
        dayStart.set(year, month, day, 0, 0, 0);
        dayStart.set(Calendar.MILLISECOND, 0);
        long localDayStart = dayStart.getTimeInMillis();

        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        utc.set(year, month, day, 0, 0, 0);
        utc.set(Calendar.MILLISECOND, 0);
        long utcMidnight = utc.getTimeInMillis();

        long[] result = new long[]{-1L, -1L};
        for (int i = 0; i < 2; i++) {
            boolean sunrise = (i == 0);
            double utHours = sunEventUtcHours(lat, lon, dayOfYear,
                    sunrise);
            if (Double.isNaN(utHours)) continue;
            long event = utcMidnight
                    + Math.round(utHours * 3600000.0);
            // The raw UT hour can belong to the neighbouring UTC
            // date; shift whole days so the event lands on the
            // intended local date.
            while (event < localDayStart) event += 86400000L;
            while (event >= localDayStart + 86400000L) {
                event -= 86400000L;
            }
            result[i] = event;
        }
        return result;
    }

    // Almanac sunrise/sunset: UT hour (not normalised, may fall
    // outside 0-24) or NaN when the sun never crosses the
    // horizon that day.
    private static double sunEventUtcHours(double lat, double lon,
                                           int dayOfYear,
                                           boolean sunrise) {
        double lngHour = lon / 15.0;
        double t = dayOfYear
                + ((sunrise ? 6.0 : 18.0) - lngHour) / 24.0;
        double meanAnomaly = 0.9856 * t - 3.289;
        double trueLong = norm360(meanAnomaly
                + 1.916 * Math.sin(Math.toRadians(meanAnomaly))
                + 0.020 * Math.sin(Math.toRadians(2 * meanAnomaly))
                + 282.634);
        double rightAsc = Math.toDegrees(Math.atan(
                0.91764 * Math.tan(Math.toRadians(trueLong))));
        rightAsc = norm360(rightAsc);
        rightAsc += Math.floor(trueLong / 90.0) * 90.0
                - Math.floor(rightAsc / 90.0) * 90.0;
        rightAsc /= 15.0;

        double sinDecl = 0.39782
                * Math.sin(Math.toRadians(trueLong));
        double cosDecl = Math.cos(Math.asin(sinDecl));
        double cosHour = (Math.cos(Math.toRadians(90.833))
                - sinDecl * Math.sin(Math.toRadians(lat)))
                / (cosDecl * Math.cos(Math.toRadians(lat)));
        if (cosHour > 1.0 || cosHour < -1.0) return Double.NaN;
        double hour = sunrise
                ? 360.0 - Math.toDegrees(Math.acos(cosHour))
                : Math.toDegrees(Math.acos(cosHour));
        hour /= 15.0;

        double localMeanTime = hour + rightAsc - 0.06571 * t - 6.622;
        return localMeanTime - lngHour;
    }
}
