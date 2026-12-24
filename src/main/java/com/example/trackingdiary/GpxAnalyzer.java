package com.example.trackingdiary;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** GPX 파일을 읽어 거리, 시간, 고도 등을 계산한다. */
public final class GpxAnalyzer {
    /** 이보다 느리면(약 1km/h) 멈춘 것으로 본다. */
    private static final double MIN_MOVING_MPS = 0.3;
    /** GPS 고도 오차가 누적 상승에 쌓이지 않도록, 이보다 작은 변화는 무시한다. */
    private static final double ELEVATION_NOISE_M = 5;
    /** 경로에서 이보다 멀리 있는 웨이포인트는 지나가지 않은 곳으로 본다. */
    private static final double WAYPOINT_RANGE_M = 200;
    /** GPS 오차로 속도가 튀지 않도록 앞뒤로 이만큼의 이동을 평균 낸다. */
    private static final long SPEED_WINDOW_MS = 30_000;
    private static final int MAX_ROUTE_POINTS = 600;
    private static final double EARTH_RADIUS_M = 6_371_008.8;

    private record Point(double lat, double lon, Double ele, Instant time) {}

    private record Waypoint(String name, Point point) {}

    private static final class Gpx {
        final List<Waypoint> waypoints = new ArrayList<>();
        final List<List<Point>> segments = new ArrayList<>();
        final List<List<Point>> routes = new ArrayList<>();
        String metadataName;
        String trackName;
        String routeName;
        String type;
    }

    private GpxAnalyzer() {}

    public static TrackSummary analyze(Path file) throws IOException {
        String fallbackName = file.getFileName().toString().replaceFirst("(?i)\\.gpx$", "");
        return summarize(read(file), fallbackName);
    }

    /** 지도에 그릴 수 있도록 모든 좌표와 웨이포인트를 읽는다. */
    public static TrackPath readPath(Path file) throws IOException {
        Gpx gpx = read(file);
        List<List<double[]>> lines = new ArrayList<>();
        List<List<Point>> segments = drawable(gpx);
        for (List<Point> segment : segments) {
            lines.add(segment.stream().map(p -> new double[] {p.lat, p.lon}).toList());
        }
        return new TrackPath(lines, gpx.waypoints.stream()
                .map(w -> new TrackPath.Place(oneLine(w.name), w.point.lat, w.point.lon)).toList(),
                profile(gpx.waypoints, segments));
    }

    private static Profile profile(List<Waypoint> waypoints, List<List<Point>> segments) {
        List<Profile.Sample> samples = new ArrayList<>();
        Point start = segments.get(0).get(0);
        boolean hasTime = segments.stream().flatMap(List::stream).anyMatch(p -> p.time != null);
        ZoneId zone = hasTime ? TimeZones.at(start.lat, start.lon) : null;
        double total = 0;
        for (List<Point> segment : segments) {
            double[] meters = new double[segment.size()];
            for (int i = 0; i < meters.length; i++) {
                if (i > 0) total += distance(segment.get(i - 1), segment.get(i));
                meters[i] = total;
            }
            double[] speeds = speeds(segment, meters);
            for (int i = 0; i < meters.length; i++) {
                Point p = segment.get(i);
                samples.add(new Profile.Sample(meters[i], p.lat, p.lon, p.ele == null ? Double.NaN : p.ele,
                        speeds[i], p.time == null ? null : p.time.atZone(zone), i == 0));
            }
        }
        List<Point> track = segments.stream().flatMap(List::stream).toList();
        List<Profile.Mark> marks = new ArrayList<>();
        for (Waypoint w : waypoints) {
            int index = indexOnTrack(w.point, track);
            if (index >= 0) marks.add(new Profile.Mark(oneLine(w.name), samples.get(index)));
        }
        return new Profile(samples, marks);
    }

    /** 점마다 앞뒤 구간의 평균 속도(km/h). 시각이 없거나 거꾸로 간 점은 NaN. */
    private static double[] speeds(List<Point> segment, double[] meters) {
        double[] result = new double[meters.length];
        Arrays.fill(result, Double.NaN);
        List<Integer> timed = new ArrayList<>();
        for (int i = 0; i < meters.length; i++) {
            Instant time = segment.get(i).time;
            if (time == null) continue;
            if (timed.isEmpty() || time.isAfter(segment.get(timed.get(timed.size() - 1)).time)) timed.add(i);
        }
        if (timed.size() < 2) return result;
        long[] at = timed.stream().mapToLong(i -> segment.get(i).time.toEpochMilli()).toArray();
        int from = 0, to = 0;
        for (int i = 0; i < at.length; i++) {
            while (at[i] - at[from] > SPEED_WINDOW_MS) from++;
            while (to + 1 < at.length && at[to + 1] - at[i] <= SPEED_WINDOW_MS) to++;
            // 기록 간격이 넓으면 적어도 바로 앞뒤 점과 비교한다.
            int a = Math.min(from, Math.max(0, i - 1)), b = Math.max(to, Math.min(at.length - 1, i + 1));
            result[timed.get(i)] = (meters[timed.get(b)] - meters[timed.get(a)]) / (at[b] - at[a]) * 3600;
        }
        return result;
    }

    private static Gpx read(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return parse(in);
        } catch (XMLStreamException e) {
            throw new IOException("올바른 GPX 파일이 아닙니다.", e);
        }
    }

    private static Gpx parse(InputStream in) throws XMLStreamException, IOException {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        // 외부에서 받은 파일이므로 DTD와 외부 엔티티를 막는다.
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        XMLStreamReader xml = factory.createXMLStreamReader(in);

        Gpx gpx = new Gpx();
        boolean rootSeen = false;
        List<Point> current = null;
        while (xml.hasNext()) {
            if (xml.next() != XMLStreamConstants.START_ELEMENT) continue;
            String tag = xml.getLocalName();
            if (!rootSeen) {
                if (!tag.equals("gpx")) throw new IOException("올바른 GPX 파일이 아닙니다.");
                rootSeen = true;
                continue;
            }
            switch (tag) {
                case "metadata" -> gpx.metadataName = readChildren(xml).name;
                case "trk", "rte" -> {
                    current = new ArrayList<>();
                    (tag.equals("trk") ? gpx.segments : gpx.routes).add(current);
                }
                case "trkseg" -> {
                    current = new ArrayList<>();
                    gpx.segments.add(current);
                }
                case "trkpt", "rtept" -> {
                    Point p = readPoint(xml);
                    if (p != null && current != null) current.add(p);
                }
                case "name" -> {
                    String name = xml.getElementText().strip();
                    if (name.isEmpty()) break;
                    if (!gpx.routes.isEmpty() && gpx.routeName == null) gpx.routeName = name;
                    if (!gpx.segments.isEmpty() && gpx.trackName == null) gpx.trackName = name;
                    if (gpx.routes.isEmpty() && gpx.segments.isEmpty()) gpx.metadataName = name; // GPX 1.0
                }
                case "type" -> {
                    String type = xml.getElementText().strip();
                    if (gpx.type == null && !gpx.segments.isEmpty()) gpx.type = type;
                }
                case "wpt" -> {
                    Waypoint w = readWaypoint(xml);
                    if (w.point != null && w.name != null && !w.name.isBlank()) gpx.waypoints.add(w);
                }
                case "extensions" -> readChildren(xml); // 통째로 건너뛴다
                default -> { }
            }
        }
        return gpx;
    }

    private static Point readPoint(XMLStreamReader xml) throws XMLStreamException {
        return readWaypoint(xml).point;
    }

    private static Waypoint readWaypoint(XMLStreamReader xml) throws XMLStreamException {
        Double lat = number(xml.getAttributeValue(null, "lat"));
        Double lon = number(xml.getAttributeValue(null, "lon"));
        Children c = readChildren(xml);
        if (lat == null || lon == null || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
            return new Waypoint(c.name, null);
        }
        return new Waypoint(c.name, new Point(lat, lon, number(c.ele), time(c.time)));
    }

    private static final class Children {
        String name;
        String ele;
        String time;
    }

    /** 현재 요소의 끝까지 읽으면서 바로 아래 자식 값만 모은다(확장 요소 안의 같은 이름은 무시). */
    private static Children readChildren(XMLStreamReader xml) throws XMLStreamException {
        Children c = new Children();
        int depth = 1;
        while (depth > 0) {
            int event = xml.next();
            if (event == XMLStreamConstants.END_ELEMENT) {
                depth--;
            } else if (event == XMLStreamConstants.START_ELEMENT) {
                String tag = xml.getLocalName();
                if (depth == 1 && tag.equals("name")) c.name = xml.getElementText().strip();
                else if (depth == 1 && tag.equals("ele")) c.ele = xml.getElementText();
                else if (depth == 1 && tag.equals("time")) c.time = xml.getElementText();
                else depth++;
            }
        }
        return c;
    }

    private static Double number(String s) {
        if (s == null) return null;
        try {
            double d = Double.parseDouble(s.strip());
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Instant time(String s) {
        if (s == null) return null;
        String text = s.strip();
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (DateTimeParseException e) {
            try {
                return LocalDateTime.parse(text).toInstant(ZoneOffset.UTC); // GPX 시각은 UTC가 기본
            } catch (DateTimeParseException e2) {
                return null;
            }
        }
    }

    private static TrackSummary summarize(Gpx gpx, String fallbackName) throws IOException {
        List<List<Point>> segments = drawable(gpx);
        String name = nonEmpty(gpx.segments).isEmpty() ? gpx.routeName : gpx.trackName;
        if (name == null) name = gpx.metadataName;
        if (name == null || name.isBlank()) name = fallbackName;

        double distance = 0, timedDistance = 0, ascent = 0, descent = 0;
        Double minEle = null, maxEle = null;
        Instant start = null, end = null;
        Duration moving = Duration.ZERO;

        for (List<Point> segment : segments) {
            Point previous = null;
            Point timed = null;          // 마지막으로 시각이 있던 점
            double sinceTimed = 0;       // 그 점 이후 이동 거리
            Double elevationRef = null;
            for (Point p : segment) {
                if (previous != null) {
                    double step = distance(previous, p);
                    distance += step;
                    sinceTimed += step;
                }
                if (p.time != null) {
                    if (start == null || p.time.isBefore(start)) start = p.time;
                    if (end == null || p.time.isAfter(end)) end = p.time;
                    if (timed != null && p.time.isAfter(timed.time)) {
                        Duration d = Duration.between(timed.time, p.time);
                        if (sinceTimed / (d.toMillis() / 1000.0) >= MIN_MOVING_MPS) {
                            moving = moving.plus(d);
                            timedDistance += sinceTimed;
                        }
                    }
                    timed = p;
                    sinceTimed = 0;
                }
                if (p.ele != null) {
                    minEle = minEle == null ? p.ele : Math.min(minEle, p.ele);
                    maxEle = maxEle == null ? p.ele : Math.max(maxEle, p.ele);
                    if (elevationRef == null) {
                        elevationRef = p.ele;
                    } else if (Math.abs(p.ele - elevationRef) >= ELEVATION_NOISE_M) {
                        double change = p.ele - elevationRef;
                        if (change > 0) ascent += change;
                        else descent -= change;
                        elevationRef = p.ele;
                    }
                }
                previous = p;
            }
        }

        Activity activity = Activity.of(gpx.type, TrackSummary.kmh(timedDistance, moving), distance, ascent);
        return new TrackSummary(oneLine(name), activity, start, end, moving,
                distance, ascent, descent, minEle, maxEle, passed(gpx.waypoints, segments), thin(segments));
    }

    private static String oneLine(String s) {
        return s.replaceAll("\\s+", " ").strip();
    }

    /** 경로 가까이에 있는 웨이포인트 이름을 지나간 순서대로 돌려준다. */
    private static List<String> passed(List<Waypoint> waypoints, List<List<Point>> segments) {
        record Visit(String name, int index) {}
        List<Point> track = segments.stream().flatMap(List::stream).toList();
        List<Visit> visits = new ArrayList<>();
        for (Waypoint w : waypoints) {
            int index = indexOnTrack(w.point, track);
            if (index >= 0) visits.add(new Visit(oneLine(w.name), index));
        }
        visits.sort(Comparator.comparingInt(Visit::index));
        return visits.stream().map(Visit::name).toList();
    }

    private static int indexOnTrack(Point w, List<Point> track) {
        int nearest = -1, sameTime = -1;
        double nearestM = WAYPOINT_RANGE_M;
        long smallestGap = 60_000;
        for (int i = 0; i < track.size(); i++) {
            Point p = track.get(i);
            double d = distance(w, p);
            if (d > WAYPOINT_RANGE_M) continue;
            if (nearest < 0 || d < nearestM) {
                nearest = i;
                nearestM = d;
            }
            if (w.time != null && p.time != null) {
                long gap = Math.abs(Duration.between(w.time, p.time).toMillis());
                if (gap < smallestGap) {
                    sameTime = i;
                    smallestGap = gap;
                }
            }
        }
        // 같은 곳을 두 번 지나는 코스에서는 찍은 시각이 더 정확하다.
        return sameTime >= 0 ? sameTime : nearest;
    }

    /** 기록된 궤적. 없으면 계획 경로(rte)를 대신 쓴다. */
    private static List<List<Point>> drawable(Gpx gpx) throws IOException {
        List<List<Point>> segments = nonEmpty(gpx.segments);
        if (segments.isEmpty()) segments = nonEmpty(gpx.routes);
        if (segments.isEmpty()) throw new IOException("경로 좌표가 없는 GPX 파일입니다.");
        return segments;
    }

    private static List<List<Point>> nonEmpty(List<List<Point>> segments) {
        return segments.stream().filter(s -> !s.isEmpty()).toList();
    }

    private static List<List<double[]>> thin(List<List<Point>> segments) {
        int total = segments.stream().mapToInt(List::size).sum();
        int stride = Math.max(1, (total + MAX_ROUTE_POINTS - 1) / MAX_ROUTE_POINTS);
        List<List<double[]>> route = new ArrayList<>();
        for (List<Point> segment : segments) {
            List<double[]> line = new ArrayList<>();
            for (int i = 0; i < segment.size(); i++) {
                if (i % stride == 0 || i == segment.size() - 1) {
                    line.add(new double[] {segment.get(i).lat, segment.get(i).lon});
                }
            }
            route.add(line);
        }
        return route;
    }

    /** 하버사인 공식으로 구한 두 점 사이 거리(m). */
    private static double distance(Point a, Point b) {
        double dLat = Math.toRadians(b.lat - a.lat);
        double dLon = Math.toRadians(b.lon - a.lon);
        double h = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(a.lat)) * Math.cos(Math.toRadians(b.lat)) * Math.pow(Math.sin(dLon / 2), 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(h)));
    }
}
