package com.example.trackingdiary;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 벡터 타일(OpenMapTiles 스키마)을 어떤 색과 굵기로 그릴지 정한다. */
final class MapStyle {
    static final Color LAND = new Color(0xF7F5EF);
    private static final Color WATER = new Color(0xA9CFE8);
    private static final Color STREAM = new Color(0x86B7DA);
    private static final Color PATH = new Color(0x96602C);

    private static final Map<String, Color> LANDCOVER = Map.of(
            "wood", new Color(0xD3E6C8), "grass", new Color(0xE3EFD6), "farmland", new Color(0xF3F0E0),
            "rock", new Color(0xDEDAD3), "wetland", new Color(0xDCEBE4), "sand", new Color(0xF5ECCB),
            "ice", new Color(0xEEF6FA));
    private static final Map<String, Color> LANDUSE = Map.of(
            "residential", new Color(0xEFEBE6), "industrial", new Color(0xEBE8EE), "commercial", new Color(0xF3E9E6),
            "school", new Color(0xF3EBD9), "cemetery", new Color(0xDAE3D0), "hospital", new Color(0xF8E6E6),
            "military", new Color(0xEFE3DE), "pitch", new Color(0xCFE5C4));

    private record Road(Color fill, Color casing, double width, int minZoom) {}

    /** 먼저 적은 것이 아래에 깔린다. */
    private static final List<Map.Entry<String, Road>> ROADS = List.of(
            Map.entry("service", new Road(Color.WHITE, new Color(0xD3CEC6), 1.6, 13)),
            Map.entry("minor", new Road(Color.WHITE, new Color(0xCBC5BC), 2.6, 12)),
            Map.entry("tertiary", new Road(Color.WHITE, new Color(0xBDB6AB), 3.6, 10)),
            Map.entry("secondary", new Road(new Color(0xFFF0B8), new Color(0xD3B96C), 4.2, 9)),
            Map.entry("primary", new Road(new Color(0xFFE08F), new Color(0xCDA24B), 4.8, 7)),
            Map.entry("trunk", new Road(new Color(0xFBC98B), new Color(0xCB8B45), 5.2, 5)),
            Map.entry("motorway", new Road(new Color(0xF5AE80), new Color(0xC4713F), 5.6, 4)));

    /** 지도 위 글자. x, y는 0~1 세계 좌표이고, priority가 작을수록 먼저 자리를 잡는다. */
    record Label(String text, double x, double y, double angle, double length, int priority,
                 int minZoom, Color color, int fontStyle, float size, boolean peak) {}

    private MapStyle() {}

    /**
     * 타일과, 타일 좌표(0~1)를 화면 픽셀로 바꾸는 변환.
     * 겹치는 지도는 제공 배율이 달라 변환도 다를 수 있다.
     */
    record Layer(VectorTile tile, AffineTransform toPixels) {}

    /**
     * @param hillshade 음영기복. 없으면 null
     * @param contours  등고선. 없으면 null
     */
    static void paint(Graphics2D g, Layer base, Layer hillshade, Layer contours, int zoom) {
        VectorTile tile = base.tile;
        AffineTransform toPixels = base.toPixels;
        fill(g, tile.layer("landcover"), LANDCOVER, toPixels);
        fill(g, tile.layer("landuse"), LANDUSE, toPixels);
        if (hillshade != null) paintHillshade(g, hillshade);

        g.setColor(WATER);
        for (VectorTile.Feature f : tile.layer("water")) {
            if (f.type() == VectorTile.POLYGON) g.fill(f.path().createTransformedShape(toPixels));
        }
        g.setColor(STREAM);
        for (VectorTile.Feature f : tile.layer("waterway")) {
            double width = f.text("class").equals("river") ? 2.2 : 1.1;
            g.setStroke(round(width * scale(zoom)));
            g.draw(f.path().createTransformedShape(toPixels));
        }
        if (contours != null) paintContours(g, contours, zoom);
        if (zoom >= 13) {
            for (VectorTile.Feature f : tile.layer("building")) {
                Shape s = f.path().createTransformedShape(toPixels);
                g.setColor(new Color(0xE2DCD3));
                g.fill(s);
                if (zoom >= 15) {
                    g.setColor(new Color(0xC9C1B6));
                    g.setStroke(new BasicStroke(0.8f));
                    g.draw(s);
                }
            }
        }
        paintBoundaries(g, tile, toPixels);
        paintRoads(g, tile, toPixels, zoom);
    }

    private static void paintHillshade(Graphics2D g, Layer layer) {
        for (VectorTile.Feature f : layer.tile.layer("hillshade-vectors")) {
            g.setColor(f.text("shade").equals("dark") ? new Color(40, 50, 70, 32) : new Color(255, 255, 255, 60));
            g.fill(f.path().createTransformedShape(layer.toPixels));
        }
    }

    private static void paintContours(Graphics2D g, Layer layer, int zoom) {
        if (zoom < 11) return; // 너무 빽빽해 읽을 수 없다.
        for (VectorTile.Feature f : layer.tile.layer("contours")) {
            boolean major = f.number("ele", 0) % 100 == 0;
            if (!major && zoom < 13) continue;
            g.setColor(new Color(160, 110, 60, major ? 150 : 85));
            g.setStroke(new BasicStroke(major ? 1.2f : 0.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(f.path().createTransformedShape(layer.toPixels));
        }
    }

    private static void fill(Graphics2D g, List<VectorTile.Feature> features, Map<String, Color> colors,
                             AffineTransform toPixels) {
        for (VectorTile.Feature f : features) {
            Color color = colors.get(f.text("class"));
            if (color == null || f.type() != VectorTile.POLYGON) continue;
            g.setColor(color);
            g.fill(f.path().createTransformedShape(toPixels));
        }
    }

    private static void paintBoundaries(Graphics2D g, VectorTile tile, AffineTransform toPixels) {
        g.setColor(new Color(0xA99BB5));
        for (VectorTile.Feature f : tile.layer("boundary")) {
            double level = f.number("admin_level", 99);
            if (level > 6 || f.number("maritime", 0) == 1) continue;
            g.setStroke(new BasicStroke(level <= 2 ? 1.8f : 1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND,
                    1, new float[] {7, 3, 2, 3}, 0));
            g.draw(f.path().createTransformedShape(toPixels));
        }
    }

    private static void paintRoads(Graphics2D g, VectorTile tile, AffineTransform toPixels, int zoom) {
        double scale = scale(zoom);
        for (VectorTile.Feature f : tile.layer("transportation")) {
            if (f.type() != VectorTile.LINE || f.text("subclass").equals("platform")) continue;
            float s = (float) scale;
            switch (f.text("class")) {
                case "path" -> dashed(g, PATH, 1.5f * s, 5 * s, 3 * s);
                case "track" -> dashed(g, new Color(0xA98A5F), 2f * s, 9 * s, 3 * s);
                case "rail", "transit" -> dashed(g, new Color(0x8C8C92), 1.8f * s, 8 * s, 2 * s);
                case "aerialway" -> dashed(g, new Color(0x6B6B75), 1.2f * s, 12 * s, 4 * s);
                default -> {
                    continue;
                }
            }
            g.draw(f.path().createTransformedShape(toPixels));
        }
        // 교차로에서 테두리가 길을 가르지 않도록 테두리를 모두 그린 뒤 안쪽을 칠한다.
        for (boolean casing : new boolean[] {true, false}) {
            for (Map.Entry<String, Road> entry : ROADS) {
                Road road = entry.getValue();
                if (zoom < road.minZoom) continue;
                g.setColor(casing ? road.casing : road.fill);
                g.setStroke(round(road.width * scale + (casing ? 1.6 : 0)));
                for (VectorTile.Feature f : tile.layer("transportation")) {
                    if (f.type() == VectorTile.LINE && f.text("class").equals(entry.getKey())) {
                        g.draw(f.path().createTransformedShape(toPixels));
                    }
                }
            }
        }
    }

    /** 등산로 자료가 들어 있는 가장 넓은 배율. */
    static final int TRAIL_ZOOM = 13;

    /** 등산로와 임도를 어느 바탕지도에서나 눈에 띄게 그린다. 빨간 경로와 헷갈리지 않게 파란색을 쓴다. */
    static void paintTrails(Graphics2D g, List<Layer> layers, int zoom) {
        float width = (float) Math.min(4, 2.4 * scale(zoom));
        for (boolean halo : new boolean[] {true, false}) { // 만나는 길의 테두리가 다른 길을 가리지 않게 한다.
            if (halo) {
                g.setColor(new Color(255, 255, 255, 215));
                g.setStroke(round(width * 2));
            } else {
                dashed(g, new Color(0x1D4ED8), width, width * 3.2f, width * 1.4f);
            }
            for (Layer layer : layers) {
                for (VectorTile.Feature f : layer.tile.layer("transportation")) {
                    String kind = f.text("class");
                    if (f.type() != VectorTile.LINE || !kind.equals("path") && !kind.equals("track")) continue;
                    if (f.text("kind").equals("footway") && zoom < 14) continue; // 시내 보도로 뒤덮이지 않게 한다.
                    g.draw(f.path().createTransformedShape(layer.toPixels));
                }
            }
        }
    }

    private static double scale(int zoom) {
        return Math.max(0.35, Math.pow(1.35, zoom - 14));
    }

    private static BasicStroke round(double width) {
        return new BasicStroke((float) width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    }

    private static void dashed(Graphics2D g, Color color, float width, float on, float off) {
        g.setColor(color);
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, new float[] {on, off}, 0));
    }

    /** 타일에 담긴 이름표를 모은다. */
    static List<Label> labels(VectorTile tile, TileKey key) {
        List<Label> result = new ArrayList<>();
        for (VectorTile.Feature f : tile.layer("mountain_peak")) {
            boolean peak = !f.text("class").equals("saddle");
            String name = name(f);
            if (name.isEmpty()) continue;
            double ele = f.number("ele", Double.NaN);
            if (peak && !Double.isNaN(ele)) name += " " + Math.round(ele) + "m";
            int rank = (int) f.number("rank", 5);
            point(result, f, key, name, (peak ? 20 : 45) + rank, peak ? (rank <= 1 ? 10 : 12) : 13,
                    new Color(0x6B4423), Font.BOLD, 12, true);
        }
        for (VectorTile.Feature f : tile.layer("place")) {
            int rank = (int) f.number("rank", 10);
            switch (f.text("class")) {
                case "country", "state", "province" -> point(result, f, key, name(f), rank, 4, new Color(0x59506B), Font.BOLD, 15, false);
                case "city" -> point(result, f, key, name(f), 5 + rank, 6, Theme.TEXT, Font.BOLD, 15, false);
                case "town" -> point(result, f, key, name(f), 18 + rank, 10, Theme.TEXT, Font.BOLD, 13, false);
                default -> point(result, f, key, name(f), 40 + rank, 13, new Color(0x4F5853), Font.PLAIN, 12, false);
            }
        }
        for (String layer : List.of("water_name", "waterway")) {
            for (VectorTile.Feature f : tile.layer(layer)) {
                if (f.type() == VectorTile.LINE) line(result, f, key, name(f), 60, 12, new Color(0x2F6F9F), 11);
                else point(result, f, key, name(f), 35, 11, new Color(0x2F6F9F), Font.PLAIN, 12, false);
            }
        }
        for (VectorTile.Feature f : tile.layer("park")) {
            if (f.type() == VectorTile.POINT) {
                point(result, f, key, name(f), 50, 12, new Color(0x3C7A3C), Font.PLAIN, 12, false);
            }
        }
        for (VectorTile.Feature f : tile.layer("transportation_name")) {
            boolean path = f.text("class").equals("path") || f.text("class").equals("track");
            line(result, f, key, name(f), path ? 72 : 70, path ? 15 : 13, path ? PATH : new Color(0x5C564D), 11);
        }
        for (VectorTile.Feature f : tile.layer("poi")) {
            point(result, f, key, name(f), 80 + (int) f.number("rank", 20), 15, new Color(0x6A6480), Font.PLAIN, 11, false);
        }
        return result;
    }

    static List<Label> contourLabels(VectorTile tile, TileKey key) {
        List<Label> result = new ArrayList<>();
        for (VectorTile.Feature f : tile.layer("contours")) {
            long ele = Math.round(f.number("ele", 0));
            if (ele != 0 && ele % 100 == 0) line(result, f, key, String.valueOf(ele), 78, 13, new Color(0x94663A), 10);
        }
        return result;
    }

    private static String name(VectorTile.Feature f) {
        String korean = f.text("name:ko");
        return (korean.isEmpty() ? f.text("name") : korean).replaceAll("\\s+", " ").strip();
    }

    private static void point(List<Label> out, VectorTile.Feature f, TileKey key, String text, int priority, int minZoom,
                              Color color, int fontStyle, float size, boolean peak) {
        if (text.isEmpty() || f.type() != VectorTile.POINT || f.path().getCurrentPoint() == null) return;
        double[] c = new double[6];
        f.path().getPathIterator(null).currentSegment(c);
        if (c[0] < 0 || c[0] >= 1 || c[1] < 0 || c[1] >= 1) return; // 이웃 타일이 맡는다.
        double n = 1L << key.z();
        out.add(new Label(text, (key.x() + c[0]) / n, (key.y() + c[1]) / n, 0, Double.MAX_VALUE,
                priority, minZoom, color, fontStyle, size, peak));
    }

    /** 선에서 가장 긴 구간의 가운데에 선 방향으로 이름을 놓는다. */
    private static void line(List<Label> out, VectorTile.Feature f, TileKey key, String text, int priority, int minZoom,
                             Color color, float size) {
        if (text.isEmpty()) return;
        double[] c = new double[6];
        double total = 0, best = 0, px = 0, py = 0, x = 0, y = 0, angle = 0;
        for (PathIterator i = f.path().getPathIterator(null); !i.isDone(); i.next()) {
            if (i.currentSegment(c) == PathIterator.SEG_LINETO) {
                double d = Math.hypot(c[0] - px, c[1] - py);
                total += d;
                if (d > best) {
                    best = d;
                    x = (c[0] + px) / 2;
                    y = (c[1] + py) / 2;
                    angle = Math.atan2(c[1] - py, c[0] - px);
                }
            }
            px = c[0];
            py = c[1];
        }
        if (best == 0) return;
        if (angle > Math.PI / 2) angle -= Math.PI;
        if (angle < -Math.PI / 2) angle += Math.PI;
        double n = 1L << key.z();
        out.add(new Label(text, (key.x() + x) / n, (key.y() + y) / n, angle, total / n,
                priority, minZoom, color, Font.PLAIN, size, false));
    }
}
