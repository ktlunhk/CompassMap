package com.compassmap;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// GPX 1.1 export and tolerant import (v1.32). Pure Java, no
// Android imports and no XML library: import is a regex scan
// for <trkpt> elements (lat/lon attributes in either order,
// optional <ele>/<time> children), which copes with the
// pretty-printed and minified files real recorders produce.
// Waypoints are counted but never imported as tracks.
// Segment boundaries (<trkseg>/<trk>, v1.33) are preserved
// as Track.Point.segmentStart so multi-segment files do not
// merge into an inflated straight-line distance, and NaN /
// out-of-range coordinates are rejected.
public class Gpx {

    // Import cap: beyond this many track points the rest are
    // dropped and the caller toasts that it truncated.
    public static final int MAX_POINTS = 50000;

    public static class Result {
        public Track track = null; // null when no usable trkpt
        public int waypointCount = 0;
        public boolean truncated = false;
    }

    public static String export(Track track) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"Compass Map\"")
                .append(" xmlns=\"http://www.topografix.com/GPX/1/1\"")
                .append(" xmlns:xsi=\"http://www.w3.org/2001/")
                .append("XMLSchema-instance\"")
                .append(" xsi:schemaLocation=\"http://www.topografix.com")
                .append("/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd\">")
                .append("\n");
        sb.append("  <metadata>\n    <name>")
                .append(escapeXml(track.name))
                .append("</name>\n");
        if (track.startTime > 0) {
            sb.append("    <time>")
                    .append(formatTime(track.startTime))
                    .append("</time>\n");
        }
        sb.append("  </metadata>\n  <trk>\n    <name>")
                .append(escapeXml(track.name))
                .append("</name>\n");
        boolean segmentOpen = false;
        for (int i = 0; i < track.points.size(); i++) {
            Track.Point p = track.points.get(i);
            if (!Track.validLatLon(p.lat, p.lon)) continue;
            if (!segmentOpen || p.segmentStart) {
                if (segmentOpen) sb.append("    </trkseg>\n");
                sb.append("    <trkseg>\n");
                segmentOpen = true;
            }
            sb.append(String.format(Locale.US,
                    "      <trkpt lat=\"%.6f\" lon=\"%.6f\">",
                    p.lat, p.lon));
            boolean hasEle = !Double.isNaN(p.ele)
                    && !Double.isInfinite(p.ele);
            if (hasEle) {
                sb.append(String.format(Locale.US,
                        "<ele>%.1f</ele>", p.ele));
            }
            if (p.time > 0) {
                sb.append("<time>").append(formatTime(p.time))
                        .append("</time>");
            }
            sb.append("</trkpt>\n");
        }
        if (!segmentOpen) sb.append("    <trkseg>\n");
        sb.append("    </trkseg>\n  </trk>\n</gpx>\n");
        return sb.toString();
    }

    // Parse a GPX document. All <trkpt> points (every track and
    // segment) merge into one track, in file order, with
    // segmentStart set at each <trkseg>/<trk> boundary after
    // the first point (v1.33). Returns a Result whose track
    // is null when fewer than two usable track points were
    // found.
    public static Result parse(String text, String fallbackName) {
        Result result = new Result();
        if (text == null) return result;
        result.waypointCount = countOccurrences(text, "<wpt");
        String name = trackName(text);
        if (name == null || name.length() == 0) name = fallbackName;
        Track track = new Track(name, 0);
        // Segment/track boundaries and points, in file order.
        // <trkpt ...> ... </trkpt> or self-closing <trkpt .../>.
        Pattern tokenPattern = Pattern.compile(
                "<trkseg(?=[\\s>])[^>]*>|</trkseg\\s*>"
                        + "|<trk(?=[\\s>])[^>]*>|</trk\\s*>"
                        + "|<trkpt\\b([^>]*?)(/>|>(.*?)</trkpt\\s*>)",
                Pattern.DOTALL);
        Matcher matcher = tokenPattern.matcher(text);
        boolean pendingBreak = false;
        while (matcher.find()) {
            String token = matcher.group();
            if (!token.startsWith("<trkpt")) {
                if (!track.points.isEmpty()) pendingBreak = true;
                continue;
            }
            if (track.points.size() >= MAX_POINTS) {
                result.truncated = true;
                break;
            }
            String attrs = matcher.group(1);
            String body = matcher.group(3);
            Double lat = attribute(attrs, "lat");
            Double lon = attribute(attrs, "lon");
            if (lat == null || lon == null
                    || !Track.validLatLon(lat.doubleValue(),
                            lon.doubleValue())) {
                continue;
            }
            double ele = Double.NaN;
            long time = 0;
            if (body != null) {
                String eleText = childText(body, "ele");
                if (eleText != null) {
                    try {
                        ele = Double.parseDouble(eleText.trim());
                        if (Double.isInfinite(ele)) ele = Double.NaN;
                    } catch (NumberFormatException e) {
                        ele = Double.NaN;
                    }
                }
                String timeText = childText(body, "time");
                if (timeText != null) time = parseTime(timeText.trim());
            }
            Track.Point point = new Track.Point(lat.doubleValue(),
                    lon.doubleValue(), ele, time);
            point.segmentStart = pendingBreak
                    && !track.points.isEmpty();
            pendingBreak = false;
            track.points.add(point);
        }
        if (track.points.size() < 2) return result;
        long first = track.points.get(0).time;
        track.startTime = first > 0 ? first : System.currentTimeMillis();
        result.track = track;
        return result;
    }

    private static String trackName(String text) {
        // Prefer the <name> inside the first <trk>, then any
        // metadata name. Names may be CDATA-wrapped.
        int trk = text.indexOf("<trk");
        String scope = trk >= 0 ? text.substring(trk) : text;
        String name = childText(scope, "name");
        if (name == null && trk >= 0) name = childText(text, "name");
        if (name == null) return null;
        name = unescapeXml(name.trim());
        if (name.length() > 60) name = name.substring(0, 60);
        return name;
    }

    private static Double attribute(String attrs, String key) {
        if (attrs == null) return null;
        Pattern pattern = Pattern.compile(
                "\\b" + key + "\\s*=\\s*\"([^\"]*)\""
                        + "|\\b" + key + "\\s*=\\s*'([^']*)'");
        Matcher matcher = pattern.matcher(attrs);
        if (!matcher.find()) return null;
        String value = matcher.group(1) != null
                ? matcher.group(1) : matcher.group(2);
        try {
            return Double.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String childText(String body, String tag) {
        Pattern pattern = Pattern.compile(
                "<" + tag + "\\b[^>]*>(.*?)</" + tag + "\\s*>",
                Pattern.DOTALL);
        Matcher matcher = pattern.matcher(body);
        if (!matcher.find()) return null;
        String value = matcher.group(1).trim();
        if (value.startsWith("<![CDATA[")
                && value.endsWith("]]>")) {
            value = value.substring(9, value.length() - 3);
        }
        return value;
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int from = 0;
        while (true) {
            int at = text.indexOf(needle, from);
            if (at < 0) return count;
            count++;
            from = at + needle.length();
        }
    }

    // ISO 8601 UTC, as GPX requires.
    private static String formatTime(long millis) {
        SimpleDateFormat fmt = new SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date(millis));
    }

    // Accepts the ISO forms recorders emit: optional fractional
    // seconds (any digit count, normalised to millis, v1.33),
    // Z or a numeric offset. 0 when unparseable.
    static long parseTime(String text) {
        Matcher frac = Pattern.compile(
                "^(.*T\\d{2}:\\d{2}:\\d{2})\\.(\\d+)(.*)$")
                .matcher(text);
        if (frac.matches()) {
            String digits = frac.group(2);
            if (digits.length() > 3) {
                digits = digits.substring(0, 3);
            }
            while (digits.length() < 3) digits = digits + "0";
            text = frac.group(1) + "." + digits + frac.group(3);
        }
        String[] patterns = new String[]{
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
                "yyyy-MM-dd'T'HH:mm:ssXXX",
                "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
                "yyyy-MM-dd'T'HH:mm:ssZ"};
        for (int i = 0; i < patterns.length; i++) {
            try {
                SimpleDateFormat fmt = new SimpleDateFormat(
                        patterns[i], Locale.US);
                if (patterns[i].endsWith("'Z'")) {
                    fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
                }
                fmt.setLenient(false);
                return fmt.parse(text).getTime();
            } catch (Exception e) {
                // Try the next shape.
            }
        }
        return 0;
    }

    private static String escapeXml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static String unescapeXml(String text) {
        return text.replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&amp;", "&");
    }
}
