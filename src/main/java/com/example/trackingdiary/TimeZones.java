package com.example.trackingdiary;

import com.github.luben.zstd.ZstdInputStream;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.SoftReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.iakovlev.timeshape.TimeZoneEngine;
import net.iakovlev.timeshape.proto.Geojson;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;

/**
 * 좌표가 속한 나라(지역)의 시간대를 찾는다. 경계 자료는 프로그램에 들어 있어 인터넷이 필요 없다.
 * 찾지 못하면 PC의 시간대로 짐작하지 않고 예외를 던진다. 틀린 시각이 일지에 남지 않게 하기 위해서다.
 */
final class TimeZones {
    private static final int TRIES = 3;
    private static final Map<List<Double>, ZoneId> FOUND = new HashMap<>();
    /** 찾은 시간대를 적어 두는 파일. 정하지 않았으면 null. */
    private static Path file;
    /** 읽는 데 2초쯤 걸리므로 메모리가 넉넉한 동안 남겨 둔다. */
    private static SoftReference<List<Area>> loaded = new SoftReference<>(null);

    /** 시간대 하나에 속한 땅 한 덩이. 고리마다 경도와 위도를 번갈아 담고, 첫 고리 다음은 구멍이다. */
    private record Area(String zone, float[][] rings, float west, float south, float east, float north) {
        boolean contains(double lat, double lon) {
            if (lon < west || lon > east || lat < south || lat > north) return false;
            boolean inside = false;
            for (float[] ring : rings) {
                for (int i = 0, j = ring.length - 2; i < ring.length; j = i, i += 2) {
                    double y = ring[i + 1], before = ring[j + 1];
                    if (y > lat != before > lat && lon < (ring[j] - (double) ring[i]) * (lat - y) / (before - y) + ring[i]) inside = !inside;
                }
            }
            return inside;
        }
    }

    private TimeZones() {}

    /** 한 번 찾은 시간대를 이 파일에 적어 두고, 다음부터는 그대로 쓴다. */
    static synchronized void remember(Path next) {
        file = next;
        FOUND.clear();
        List<String> lines;
        try {
            lines = Files.readAllLines(next);
        } catch (IOException e) {
            return; // 아직 찾은 적이 없거나 읽을 수 없으면 다시 찾는다.
        }
        for (String line : lines) {
            String[] parts = line.split("\t");
            if (parts.length != 3) continue;
            try {
                FOUND.put(List.of(Double.valueOf(parts[0]), Double.valueOf(parts[1])), ZoneId.of(parts[2]));
            } catch (NumberFormatException | DateTimeException e) {
                // 알아볼 수 없는 줄은 다시 찾는다.
            }
        }
    }

    /** 처음 찾는 곳은 2초쯤 걸리므로 작업 스레드에서 부른다. */
    static synchronized ZoneId at(double lat, double lon) throws IOException {
        List<Double> key = List.of(lat, lon);
        ZoneId zone = FOUND.get(key);
        if (zone != null) return zone;
        zone = find(lat, lon);
        FOUND.put(key, zone);
        if (file != null) {
            try {
                Files.writeString(file, lat + "\t" + lon + "\t" + zone + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                // 적어 두지 못하면 다음에 다시 찾는다.
            }
        }
        return zone;
    }

    static synchronized ZoneId find(double lat, double lon) throws IOException {
        String name = null;
        for (Area area : areas()) {
            if (area.contains(lat, lon)) {
                name = area.zone;
                break;
            }
        }
        String where = String.format("(위도 %.4f, 경도 %.4f)", lat, lon);
        if (name == null) throw new IOException("출발한 곳" + where + "의 시간대를 찾지 못했습니다.");
        try {
            return ZoneId.of(name);
        } catch (DateTimeException e) {
            throw new IOException("출발한 곳" + where + "의 시간대 " + name + "를 이 Java가 알지 못합니다. 앱을 새 버전으로 바꿔 주세요.", e);
        }
    }

    /** 메모리가 모자라 읽지 못하면 비우고 다시 해 본다. */
    private static List<Area> areas() throws IOException {
        List<Area> areas = loaded.get();
        Throwable reason = null;
        for (int i = 0; areas == null && i < TRIES; i++) {
            try {
                if (i > 0) {
                    System.gc();
                    Thread.sleep(500);
                }
                areas = read();
                loaded = new SoftReference<>(areas);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (IOException | RuntimeException | OutOfMemoryError | LinkageError e) {
                reason = e;
            }
        }
        if (areas == null) {
            throw new IOException("시간대 자료를 읽지 못해 현지 시각을 알 수 없습니다. PC의 메모리가 모자랄 수 있으니 다른 프로그램을 닫고 다시 해 주세요.", reason);
        }
        return areas;
    }

    /** timeshape의 경계 자료를 읽는다. 그 라이브러리로 찾으면 메모리를 세 배쯤 쓰고, 일부만 읽게 하면 큰 시간대가 빠진다. */
    private static List<Area> read() throws IOException {
        List<Area> areas = new ArrayList<>();
        InputStream data = TimeZoneEngine.class.getResourceAsStream("/data.tar.zstd");
        if (data == null) throw new IOException("시간대 자료가 없습니다.");
        try (data; TarArchiveInputStream in = new TarArchiveInputStream(new BufferedInputStream(new ZstdInputStream(data)))) {
            for (TarArchiveEntry entry; (entry = in.getNextEntry()) != null;) {
                byte[] body = in.readNBytes((int) entry.getSize());
                if (body.length != entry.getSize()) throw new IOException("시간대 자료가 잘렸습니다.");
                Geojson.Geometry shape = Geojson.Feature.parseFrom(body).getGeometry();
                if (shape.hasPolygon()) areas.add(area(entry.getName(), shape.getPolygon()));
                for (Geojson.Polygon part : shape.getMultiPolygon().getCoordinatesList()) areas.add(area(entry.getName(), part));
            }
        }
        if (areas.isEmpty()) throw new IOException("시간대 자료가 비어 있습니다.");
        return areas;
    }

    private static Area area(String zone, Geojson.Polygon polygon) {
        float[][] rings = new float[polygon.getCoordinatesCount()][];
        float west = 180, south = 90, east = -180, north = -90;
        for (int r = 0; r < rings.length; r++) {
            Geojson.LineString line = polygon.getCoordinates(r);
            float[] ring = rings[r] = new float[line.getCoordinatesCount() * 2];
            for (int i = 0; i < ring.length; i += 2) {
                float lon = ring[i] = line.getCoordinates(i / 2).getLon(), lat = ring[i + 1] = line.getCoordinates(i / 2).getLat();
                west = Math.min(west, lon);
                east = Math.max(east, lon);
                south = Math.min(south, lat);
                north = Math.max(north, lat);
            }
        }
        return new Area(zone, rings, west, south, east, north);
    }
}
