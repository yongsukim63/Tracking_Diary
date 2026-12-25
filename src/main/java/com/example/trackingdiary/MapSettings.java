package com.example.trackingdiary;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 사용자가 고른 지도.
 *
 * @param offline 마지막으로 연 Mapsforge 지도. 연 적이 없으면 null
 */
record MapSettings(MapSource base, boolean contours, boolean hillshade, OfflineMap.Choice offline) {
    static final MapSettings DEFAULT = new MapSettings(MapSource.OPENFREEMAP, true, false);
    /** 위치를 찍는 지도의 기본값. */
    static final MapSettings PLACES = new MapSettings(MapSource.OSM_STANDARD, true, false);

    MapSettings(MapSource base, boolean contours, boolean hillshade) {
        this(base, contours, hillshade, null);
    }

    MapSettings withBase(MapSource next) {
        return new MapSettings(next, contours, hillshade, offline);
    }

    MapSettings withOverlays(boolean contours, boolean hillshade) {
        return new MapSettings(base, contours, hillshade, offline);
    }

    MapSettings withOffline(OfflineMap.Choice next) {
        return new MapSettings(MapSource.MAPSFORGE, contours, hillshade, next);
    }

    String label() {
        return base == MapSource.MAPSFORGE ? offline.name() : base.label;
    }

    /** 다 그려진 지도에는 등고선과 음영이 이미 있거나 글자를 가리므로 겹치지 않는다. */
    boolean showsContours() {
        return contours && !base.raster();
    }

    boolean showsHillshade() {
        return hillshade && !base.raster();
    }

    static MapSettings load(Path file) {
        return load(file, DEFAULT);
    }

    /** @param fallback 저장한 적이 없을 때의 지도. 이 지도는 목록에 없어도 바탕이 될 수 있다. */
    static MapSettings load(Path file, MapSettings fallback) {
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(file)) {
            p.load(in);
            MapSource base = MapSource.valueOf(p.getProperty("map", ""));
            String map = p.getProperty("mapsforge.map"), theme = p.getProperty("mapsforge.theme");
            OfflineMap.Choice offline = map == null ? null : new OfflineMap.Choice(Path.of(map),
                    theme == null ? null : Path.of(theme), p.getProperty("mapsforge.style"));
            boolean usable = base == MapSource.MAPSFORGE ? offline != null : base == fallback.base || MapSource.BASES.contains(base);
            if (!usable) return fallback;
            return new MapSettings(base, Boolean.parseBoolean(p.getProperty("contours")),
                    Boolean.parseBoolean(p.getProperty("hillshade")), offline);
        } catch (IOException | IllegalArgumentException e) {
            return fallback; // 아직 저장한 적이 없거나 알 수 없는 값
        }
    }

    void save(Path file) throws IOException {
        Properties p = new Properties();
        p.setProperty("map", base.name());
        p.setProperty("contours", String.valueOf(contours));
        p.setProperty("hillshade", String.valueOf(hillshade));
        if (offline != null) {
            p.setProperty("mapsforge.map", offline.map().toString());
            if (offline.theme() != null) p.setProperty("mapsforge.theme", offline.theme().toString());
            if (offline.style() != null) p.setProperty("mapsforge.style", offline.style());
        }
        Files.createDirectories(file.getParent());
        try (Writer out = Files.newBufferedWriter(file)) {
            p.store(out, null);
        }
    }
}
