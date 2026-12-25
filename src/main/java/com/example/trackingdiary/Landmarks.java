package com.example.trackingdiary;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 만든 경로가 지나는 봉우리, 고개, 이름 있는 갈림길을 지도 자료에서 찾는다. */
final class Landmarks {
    /** 경로에서 이만큼 안에 있으면 지나간 것으로 본다. */
    private static final double RANGE_M = 50;
    /** 이름이 같고 이보다 가까우면 같은 곳이다. 이정표와 문이 따로 그려진 곳이 많다. */
    private static final double SAME_M = 300;
    private static final int ZOOM = 14;
    /** 아주 긴 자전거길에서 지도를 너무 많이 받지 않게 한다. */
    private static final int MAX_TILES = 150;
    private static final Pattern POINT = Pattern.compile("<trkpt lon=\"([-0-9.]+)\" lat=\"([-0-9.]+)\"");
    /** 이정표와 지명 가운데 지점으로 삼을 이름. 이정표에는 방향이나 거리만 적힌 것도 많다. */
    private static final Pattern JUNCTION = Pattern.compile(".*([삼사오육]거리|갈림길|고개|안부|[가-힣]재|[가-힣]령|[가-힣]문|[가-힣]봉)$");
    private static final Pattern GATE = Pattern.compile(".*(?<![정후앞뒷])문$");

    /** 위치를 찍을 때 이름을 가져올 만한 곳. 가게나 식당은 넣지 않는다. */
    private static final Set<String> SPOTS = Set.of("castle", "monument", "attraction", "shelter", "campsite", "picnic_site",
            "parking", "drinking_water", "park", "gate", "museum", "information", "cemetery");

    private Landmarks() {}

    /** 찍은 곳 가까이에 있는 이름. 없으면 빈 글. 봉우리나 갈림길이 있으면 조금 더 멀어도 먼저 고른다. */
    static String nearby(double lat, double lon, double rangeM, TileSource tiles) throws IOException, InterruptedException {
        double n = 1 << ZOOM, x = TileKey.worldX(lon) * n, y = TileKey.worldY(lat) * n;
        double reach = rangeM / (40_075_017 * Math.cos(Math.toRadians(lat)) / n);
        String best = "";
        double nearest = Double.MAX_VALUE;
        for (int ty = (int) Math.floor(y - reach); ty <= y + reach; ty++) {
            for (int tx = (int) Math.floor(x - reach); tx <= x + reach; tx++) {
                TileKey key = new TileKey(ZOOM, tx, ty);
                for (Spot s : spots(tiles.load(MapSource.OPENFREEMAP, key), key)) {
                    double d = meters(new double[] {lat, lon}, new double[] {s.place.lat(), s.place.lon()});
                    if (d > rangeM || d * s.weight >= nearest) continue;
                    nearest = d * s.weight;
                    best = s.place.name();
                }
            }
        }
        return best;
    }

    /** @param weight 거리에 곱해, 클수록 다른 이름에 자리를 내준다. */
    record Spot(TrackPath.Place place, int weight) {}

    static List<Spot> spots(VectorTile tile, TileKey key) {
        List<Spot> result = new ArrayList<>(named(tile, key).stream().map(p -> new Spot(p, 1)).toList());
        for (VectorTile.Feature f : tile.layer("poi")) {
            String name = MapStyle.name(f), kind = f.text("class");
            boolean bus = f.text("subclass").equals("bus_stop");
            boolean wanted = SPOTS.contains(kind) || bus || kind.equals("railway") || f.text("subclass").equals("buddhist")
                    || name.endsWith("탐방지원센터");
            // "정상 1.2km"처럼 방향을 적은 이정표는 이름이 아니다.
            if (!wanted || name.contains("/") || name.matches(".*\\d\\s*(km|m)\\b.*") || !name.matches(".*[가-힣A-Za-z].*")) continue;
            if (kind.equals("railway") && name.matches(".*[가-힣]") && !name.endsWith("역")) name += "역";
            List<TrackPath.Place> at = new ArrayList<>();
            add(at, f, name, key);
            for (TrackPath.Place p : at) result.add(new Spot(p, bus ? 4 : 2));
        }
        return result;
    }

    /** 경로 GPX에 지나는 지점을 넣는다. 지도를 받지 못하면 받은 곳까지만 넣는다. */
    static String add(String gpx, List<TrackPath.Place> places, TileSource tiles) throws InterruptedException {
        List<double[]> line = line(gpx);
        List<TrackPath.Place> found = new ArrayList<>();
        try {
            for (TileKey key : tilesAlong(line)) found.addAll(named(tiles.load(MapSource.OPENFREEMAP, key), key));
        } catch (IOException e) {
            // 지점 이름이 없어도 경로는 쓸 수 있다.
        }
        return withPoints(gpx, passed(found, line, places));
    }

    static List<double[]> line(String gpx) {
        List<double[]> line = new ArrayList<>();
        for (Matcher m = POINT.matcher(gpx); m.find();) {
            line.add(new double[] {Double.parseDouble(m.group(2)), Double.parseDouble(m.group(1))});
        }
        return line;
    }

    private static Set<TileKey> tilesAlong(List<double[]> line) {
        Set<TileKey> keys = new LinkedHashSet<>();
        double n = 1 << ZOOM;
        for (int i = 0; i < line.size(); i++) {
            double[] to = line.get(i), from = i == 0 ? to : line.get(i - 1);
            int parts = (int) Math.ceil(meters(from, to) / 500) + 1;
            for (int k = 1; k <= parts; k++) {
                double lat = from[0] + (to[0] - from[0]) * k / parts, lon = from[1] + (to[1] - from[1]) * k / parts;
                double x = TileKey.worldX(lon) * n, y = TileKey.worldY(lat) * n;
                // 이웃 조각의 가장자리에 있는 지점도 찾는다. 한 조각은 약 2km다.
                for (double dx : new double[] {-0.03, 0.03}) {
                    for (double dy : new double[] {-0.03, 0.03}) {
                        if (keys.size() < MAX_TILES) keys.add(new TileKey(ZOOM, (int) (x + dx), (int) (y + dy)));
                    }
                }
            }
        }
        return keys;
    }

    /** 타일에 든 봉우리, 고개, 이름 있는 갈림길과 산성 문. */
    static List<TrackPath.Place> named(VectorTile tile, TileKey key) {
        List<TrackPath.Place> result = new ArrayList<>();
        for (VectorTile.Feature f : tile.layer("mountain_peak")) {
            String name = MapStyle.name(f);
            if (!name.startsWith("삼각점")) add(result, f, name, key);
        }
        for (VectorTile.Feature f : tile.layer("poi")) {
            String name = MapStyle.name(f);
            boolean wanted = f.text("subclass").equals("guidepost") ? JUNCTION.matcher(name).matches()
                    : List.of("castle", "monument", "attraction").contains(f.text("class")) && GATE.matcher(name).matches();
            if (wanted) add(result, f, name, key);
        }
        for (VectorTile.Feature f : tile.layer("place")) {
            String name = MapStyle.name(f);
            if (name.matches(".*([삼사오육]거리|갈림길|고개|안부)$")) add(result, f, name, key);
        }
        return result;
    }

    private static void add(List<TrackPath.Place> out, VectorTile.Feature f, String name, TileKey key) {
        if (name.isEmpty() || f.type() != VectorTile.POINT || f.path().getCurrentPoint() == null) return;
        double[] c = new double[6];
        f.path().getPathIterator(null).currentSegment(c);
        double n = 1L << key.z(), x = (key.x() + c[0]) / n, y = (key.y() + c[1]) / n;
        out.add(new TrackPath.Place(name, Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * y)))), x * 360 - 180));
    }

    /** 경로가 지나는 지점을 지나는 차례로 고른다. 직접 찍은 위치와 겹치는 곳은 뺀다. */
    static List<TrackPath.Place> passed(List<TrackPath.Place> found, List<double[]> line, List<TrackPath.Place> places) {
        record Visit(TrackPath.Place place, double at) {}
        List<Visit> visits = new ArrayList<>();
        for (TrackPath.Place p : found) {
            double[] point = {p.lat(), p.lon()};
            boolean known = places.stream().anyMatch(o -> meters(point, new double[] {o.lat(), o.lon()}) < (o.name().equals(p.name()) ? SAME_M : RANGE_M))
                    || visits.stream().anyMatch(v -> v.place.name().equals(p.name()) && meters(point, new double[] {v.place.lat(), v.place.lon()}) < SAME_M);
            double at = known ? Double.NaN : firstPassed(point, line);
            if (!Double.isNaN(at)) visits.add(new Visit(p, at));
        }
        visits.sort(Comparator.comparingDouble(Visit::at));
        return visits.stream().map(Visit::place).toList();
    }

    /** 처음 가까이 지나갈 때 경로에서의 자리. 지나지 않으면 NaN. */
    private static double firstPassed(double[] p, List<double[]> line) {
        double best = Double.NaN, nearest = RANGE_M;
        for (int i = 1; i < line.size(); i++) {
            double[] a = line.get(i - 1), b = line.get(i);
            double cos = Math.cos(Math.toRadians(p[0]));
            double bx = (b[1] - a[1]) * cos, by = b[0] - a[0], px = (p[1] - a[1]) * cos, py = p[0] - a[0];
            double length = bx * bx + by * by, t = length == 0 ? 0 : Math.max(0, Math.min(1, (px * bx + py * by) / length));
            double d = meters(p, new double[] {a[0] + by * t, a[1] + (b[1] - a[1]) * t});
            // 되돌아올 때 조금 더 가까워도 처음 지난 때로 본다.
            if (d > (Double.isNaN(best) ? nearest : nearest - 5)) {
                if (!Double.isNaN(best) && d > RANGE_M) break; // 처음 지나간 다음 멀어졌다.
                continue;
            }
            nearest = d;
            best = i - 1 + t;
        }
        return best;
    }

    /** GPX에 지점을 더한다. 지점은 경로 앞에 적어야 한다. */
    static String withPoints(String gpx, List<TrackPath.Place> points) {
        String text = points.stream().map(p -> String.format(Locale.ROOT, "<wpt lat=\"%.6f\" lon=\"%.6f\"><name>%s</name></wpt>\n ",
                p.lat(), p.lon(), p.name().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))).collect(Collectors.joining());
        return gpx.replaceFirst("<trk>", Matcher.quoteReplacement(text + "<trk>"));
    }

    private static double meters(double[] a, double[] b) {
        double y = Math.toRadians(a[0] - b[0]), x = Math.toRadians(a[1] - b[1]) * Math.cos(Math.toRadians(a[0]));
        return Math.hypot(x, y) * 6_371_009;
    }
}
