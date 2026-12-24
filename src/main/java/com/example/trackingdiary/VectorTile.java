package com.example.trackingdiary;

import java.awt.geom.Path2D;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Mapbox Vector Tile(protobuf) 해석기. 좌표는 타일 왼쪽 위가 0, 오른쪽 아래가 1이다. */
final class VectorTile {
    static final int POINT = 1;
    static final int LINE = 2;
    static final int POLYGON = 3;

    record Feature(int type, Map<String, Object> tags, Path2D path) {
        String text(String key) {
            return tags.get(key) instanceof String s ? s : "";
        }

        double number(String key, double fallback) {
            return tags.get(key) instanceof Number n ? n.doubleValue() : fallback;
        }
    }

    private final Map<String, List<Feature>> layers;

    private VectorTile(Map<String, List<Feature>> layers) {
        this.layers = layers;
    }

    List<Feature> layer(String name) {
        return layers.getOrDefault(name, List.of());
    }

    static VectorTile of(Map<String, List<Feature>> layers) {
        return new VectorTile(layers);
    }

    static VectorTile parse(byte[] bytes) throws IOException {
        try {
            Map<String, List<Feature>> layers = new HashMap<>();
            Reader in = new Reader(bytes, 0, bytes.length);
            while (in.next()) {
                if (in.field == 3) parseLayer(in.message(), layers);
            }
            return new VectorTile(layers);
        } catch (RuntimeException e) {
            throw new IOException("지도 타일을 해석하지 못했습니다.", e);
        }
    }

    private static void parseLayer(Reader in, Map<String, List<Feature>> layers) {
        String name = "";
        double extent = 4096;
        List<String> keys = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        List<Reader> features = new ArrayList<>();
        while (in.next()) {
            switch (in.field) {
                case 1 -> name = in.string();
                case 2 -> features.add(in.message());
                case 3 -> keys.add(in.string());
                case 4 -> values.add(parseValue(in.message()));
                case 5 -> extent = in.number;
                default -> { }
            }
        }
        // 키, 값, extent가 피처보다 뒤에 올 수 있으므로 마지막에 해석한다.
        List<Feature> result = new ArrayList<>();
        for (Reader feature : features) result.add(parseFeature(feature, keys, values, extent));
        layers.put(name, result);
    }

    private static Object parseValue(Reader in) {
        Object value = "";
        while (in.next()) {
            value = switch (in.field) {
                case 1 -> in.string();
                case 2 -> Float.intBitsToFloat((int) in.number);
                case 3 -> Double.longBitsToDouble(in.number);
                case 6 -> zigzag(in.number);
                case 7 -> in.number != 0;
                default -> in.number;
            };
        }
        return value;
    }

    private static Feature parseFeature(Reader in, List<String> keys, List<Object> values, double extent) {
        int type = 0;
        Map<String, Object> tags = new HashMap<>();
        Path2D path = new Path2D.Float(Path2D.WIND_EVEN_ODD);
        while (in.next()) {
            switch (in.field) {
                case 2 -> {
                    Reader t = in.message();
                    while (t.hasMore()) tags.put(keys.get((int) t.varint()), values.get((int) t.varint()));
                }
                case 3 -> type = (int) in.number;
                case 4 -> parseGeometry(in.message(), path, extent);
                default -> { }
            }
        }
        return new Feature(type, tags, path);
    }

    private static void parseGeometry(Reader in, Path2D path, double extent) {
        long x = 0, y = 0;
        while (in.hasMore()) {
            long command = in.varint();
            int id = (int) (command & 7);
            if (id == 7) {
                path.closePath();
                continue;
            }
            for (long i = command >> 3; i > 0; i--) {
                x += zigzag(in.varint());
                y += zigzag(in.varint());
                if (id == 1) path.moveTo(x / extent, y / extent);
                else path.lineTo(x / extent, y / extent);
            }
        }
    }

    private static long zigzag(long n) {
        return (n >>> 1) ^ -(n & 1);
    }

    /** protobuf 메시지를 필드 단위로 읽는다. */
    private static final class Reader {
        private final byte[] bytes;
        private final int end;
        private int position;
        private int start;
        int field;
        long number;

        Reader(byte[] bytes, int position, int end) {
            if (end > bytes.length || position > end) throw new IllegalArgumentException("잘린 데이터");
            this.bytes = bytes;
            this.position = position;
            this.end = end;
        }

        boolean hasMore() {
            return position < end;
        }

        boolean next() {
            if (!hasMore()) return false;
            long tag = varint();
            field = (int) (tag >>> 3);
            switch ((int) (tag & 7)) {
                case 0 -> number = varint();
                case 1 -> number = fixed(8);
                case 2 -> {
                    int length = Math.toIntExact(varint());
                    if (length < 0 || length > end - position) throw new IllegalArgumentException("잘린 데이터");
                    start = position;
                    position += length;
                }
                case 5 -> number = fixed(4);
                default -> throw new IllegalArgumentException("알 수 없는 형식");
            }
            return true;
        }

        Reader message() {
            return new Reader(bytes, start, position);
        }

        String string() {
            return new String(bytes, start, position - start, StandardCharsets.UTF_8);
        }

        long varint() {
            long result = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                byte b = bytes[position++];
                result |= (long) (b & 0x7f) << shift;
                if (b >= 0) return result;
            }
            throw new IllegalArgumentException("잘못된 숫자");
        }

        private long fixed(int size) {
            long result = 0;
            for (int i = 0; i < size; i++) result |= (bytes[position++] & 0xffL) << (8 * i);
            return result;
        }
    }
}
