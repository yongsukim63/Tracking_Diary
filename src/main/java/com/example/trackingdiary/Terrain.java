package com.example.trackingdiary;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

/**
 * 고도 자료로 세운 땅에 지도를 입혀 비스듬히 내려다본 그림을 그린다.
 *
 * <p>좌표는 가운데를 원점으로 한 미터이며 x는 동쪽, y는 남쪽, 높이는 {@link #RAISE}배로 과장한 값이다.
 * 경로 둘레는 자세한 자료, 그 바깥 먼 산은 거친 자료로 그린다.
 */
final class Terrain {
    /** 멀리서도 산세가 보이게 높이를 키우는 배수. */
    static final double RAISE = 1.4;
    private static final double EARTH = 40_075_016.7;
    private static final int TILE = 256;
    private static final int HAZE = 0xC9D8E4, SKY = 0x6FA3D0;

    /** 한쪽 끝에서 다른 쪽 끝까지 고르게 놓인 값. left와 top은 첫 값의 좌표, step은 간격(m)이다. */
    private record Heights(float[] values, int w, int h, double left, double top, double step) {
        double at(double x, double y) {
            double px = Math.max(0, Math.min(w - 1.001, (x - left) / step)), py = Math.max(0, Math.min(h - 1.001, (y - top) / step));
            int ix = (int) px, iy = (int) py, i = iy * w + ix;
            double fx = px - ix, fy = py - iy;
            double a = values[i] + (values[i + 1] - values[i]) * fx;
            double b = values[i + w] + (values[i + w + 1] - values[i + w]) * fx;
            return a + (b - a) * fy;
        }
    }

    /** 점점 반으로 줄인 그림들. 먼 곳은 작은 그림을 써서 화면이 자글거리지 않게 한다. */
    private record Picture(int[][] levels, int w, int h, double left, double top, double step) {
        int at(double x, double y, double size) {
            int level = 0;
            double pitch = step;
            while (level < levels.length - 1 && pitch * 1.5 < size) {
                level++;
                pitch *= 2;
            }
            int lw = Math.max(2, w >> level), lh = Math.max(2, h >> level);
            double px = Math.max(0, Math.min(lw - 1.001, (x - left) / pitch - 0.5)), py = Math.max(0, Math.min(lh - 1.001, (y - top) / pitch - 0.5));
            int ix = (int) px, iy = (int) py, i = iy * lw + ix;
            int fx = (int) ((px - ix) * 256), fy = (int) ((py - iy) * 256);
            int[] c = levels[level];
            return mix(mix(c[i], c[i + 1], fx), mix(c[i + lw], c[i + lw + 1], fx), fy);
        }
    }

    /** @param half 가운데에서 가장자리까지의 거리(m) */
    private record Layer(Heights heights, Picture picture, double half) {}

    /** 보는 자리. 가운데 세로줄에서 앞으로 distance만큼 떨어진 (x, y, z)가 화면의 row 높이에 온다. */
    static final class Camera {
        final double x, y, z, forwardX, forwardY, focal, horizon;

        Camera(double targetX, double targetY, double targetZ, double heading, double distance, double rise, double focal, double row) {
            forwardX = Math.sin(heading);
            forwardY = -Math.cos(heading);
            x = targetX - forwardX * distance;
            y = targetY - forwardY * distance;
            z = targetZ + rise;
            this.focal = focal;
            horizon = row - focal * rise / distance;
        }

        /** 앞으로 떨어진 거리. 음수면 뒤에 있다. */
        double depth(double px, double py) {
            return (px - x) * forwardX + (py - y) * forwardY;
        }

        /** 화면 가운데에서 오른쪽으로 떨어진 픽셀 수. */
        double column(double px, double py, double depth) {
            return ((px - x) * -forwardY + (py - y) * forwardX) / depth * focal;
        }

        double row(double pz, double depth) {
            return horizon - (pz - z) / depth * focal;
        }
    }

    private final double originX, originY, meters;
    private final Layer near, far;
    private final double limit;
    private float[] depths;
    private int width;

    /**
     * @param centerX 가운데의 웹 메르카토르 좌표(0~1)
     * @param half    자세히 그릴 범위. 가운데에서 가장자리까지의 거리(m)
     * @param sight   흐려지지 않고 보여야 하는 거리(m)
     */
    Terrain(TileSource tiles, MapSettings settings, double centerX, double centerY, double half, double sight, Runnable step) throws IOException {
        originX = centerX;
        originY = centerY;
        // 웹 메르카토르에서는 위도가 높을수록 같은 길이가 크게 그려진다.
        meters = EARTH / Math.cosh((0.5 - centerY) * 2 * Math.PI);
        limit = Math.max(45_000, Math.max(half * 4, sight * 2.2));
        boolean satellite = settings.base() == MapSource.SATELLITE;
        near = layer(tiles, settings, half, satellite ? 13 : 15, 4096, 13, 1600);
        step.run();
        far = layer(tiles, settings, limit, 11, 1700, 11, 1000);
        step.run();
    }

    double x(double lon) {
        return (TileKey.worldX(lon) - originX) * meters;
    }

    double y(double lat) {
        return (TileKey.worldY(lat) - originY) * meters;
    }

    /** 지도 좌표(0~1)를 미터로 바꾼다. */
    double[] local(double worldX, double worldY) {
        return new double[] {(worldX - originX) * meters, (worldY - originY) * meters};
    }

    private Layer layer(TileSource tiles, MapSettings settings, double half, int maxZoom, int maxPixels,
                        int maxHeightZoom, int maxHeights) throws IOException {
        int zoom = maxZoom;
        while (zoom > 2 && 2 * half / meters * MapView.worldSize(zoom) > maxPixels) zoom--;
        int size = (int) Math.ceil(2 * half / meters * MapView.worldSize(zoom) / 2) * 2;
        Heights heights = heights(tiles, half, maxHeightZoom, maxHeights);
        BufferedImage image = MapView.still(tiles, settings, originX, originY, zoom, size, size, false);
        int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        double step = meters / MapView.worldSize(zoom), left = -size / 2.0 * step;
        // 위성사진은 숲이 많으면 어두워 조금 밝힌다.
        shade(pixels, size, left, step, heights, settings.base() == MapSource.SATELLITE ? 1.4 : 1);
        return new Layer(heights, new Picture(levels(pixels, size), size, size, left, left, step), half);
    }

    private Heights heights(TileSource tiles, double half, int maxZoom, int maxValues) throws IOException {
        int z = maxZoom;
        while (z > 1 && 2 * half / meters * TILE * (1 << z) > maxValues) z--;
        double world = TILE * (double) (1 << z), step = meters / world;
        int left = (int) Math.floor((originX - half / meters) * world) - 1, top = (int) Math.floor((originY - half / meters) * world) - 1;
        int size = (int) Math.ceil(2 * half / step) + 4, count = 1 << z;
        float[] values = new float[size * size];
        ExecutorService workers = Executors.newFixedThreadPool(6);
        try {
            List<Future<?>> parts = new ArrayList<>();
            for (int ty = Math.floorDiv(top, TILE); ty <= Math.floorDiv(top + size - 1, TILE); ty++) {
                if (ty < 0 || ty >= count) continue;
                for (int tx = Math.floorDiv(left, TILE); tx <= Math.floorDiv(left + size - 1, TILE); tx++) {
                    TileKey key = new TileKey(z, Math.floorMod(tx, count), ty);
                    int offsetX = tx * TILE - left, offsetY = ty * TILE - top;
                    parts.add(workers.submit(() -> {
                        BufferedImage tile = tiles.loadImage(MapSource.ELEVATION, key);
                        if (tile == null) return null; // 자료가 없는 바다
                        for (int y = Math.max(0, -offsetY); y < TILE && y + offsetY < size; y++) {
                            for (int x = Math.max(0, -offsetX); x < TILE && x + offsetX < size; x++) {
                                values[(y + offsetY) * size + x + offsetX] = (float) (height(tile.getRGB(x, y)) * RAISE);
                            }
                        }
                        return null;
                    }));
                }
            }
            for (Future<?> part : parts) part.get();
        } catch (InterruptedException e) {
            throw new InterruptedIOException();
        } catch (ExecutionException e) {
            throw new IOException("고도 자료를 받지 못했습니다. 인터넷 연결을 확인하거나 평면 지도로 만들어 주세요.", e.getCause());
        } finally {
            workers.shutdownNow();
        }
        flatten(values, size);
        return new Heights(values, size, size, (left + 0.5) * step - originX * meters, (top + 0.5) * step - originY * meters, step);
    }

    /** 자료 오류로 바늘처럼 솟은 점을 둘레의 가장 높은 값으로 낮춘다. */
    static void flatten(float[] values, int size) {
        float[] before = values.clone();
        for (int y = 2; y < size - 2; y++) {
            for (int x = 2; x < size - 2; x++) {
                int i = y * size + x;
                float around = 0;
                for (int k = -2; k <= 2; k++) { // 두 칸 떨어진 둘레
                    around = Math.max(around, Math.max(Math.max(before[i - 2 * size + k], before[i + 2 * size + k]),
                            Math.max(before[i + k * size - 2], before[i + k * size + 2])));
                }
                if (before[i] > around + 200) values[i] = around;
            }
        }
    }

    /** 빨강, 초록, 파랑에 나눠 적은 고도(m). 바다 밑은 0으로 본다. */
    static double height(int rgb) {
        return Math.max(0, (rgb >> 16 & 255) * 256 + (rgb >> 8 & 255) + (rgb & 255) / 256.0 - 32768);
    }

    /** 북서쪽에서 비추는 빛으로 골짜기와 능선이 드러나게 한다. */
    private static void shade(int[] pixels, int size, double left, double step, Heights heights, double gain) {
        double reach = Math.max(step, heights.step);
        IntStream.range(0, size).parallel().forEach(py -> {
            double y = left + (py + 0.5) * step;
            for (int px = 0; px < size; px++) {
                double x = left + (px + 0.5) * step;
                double dx = (heights.at(x + reach, y) - heights.at(x - reach, y)) / (2 * reach);
                double dy = (heights.at(x, y + reach) - heights.at(x, y - reach)) / (2 * reach);
                double light = (dx * 0.5 + dy * 0.5 + 0.707) / Math.sqrt(1 + dx * dx + dy * dy);
                int by = (int) (256 * gain * Math.max(0.5, Math.min(1.35, 0.45 + 0.78 * light)));
                int c = pixels[py * size + px];
                pixels[py * size + px] = Math.min(255, (c >> 16 & 255) * by >> 8) << 16
                        | Math.min(255, (c >> 8 & 255) * by >> 8) << 8 | Math.min(255, (c & 255) * by >> 8);
            }
        });
    }

    private static int[][] levels(int[] pixels, int size) {
        List<int[]> levels = new ArrayList<>(List.of(pixels));
        for (int w = size; w >= 64; w /= 2) {
            int[] from = levels.get(levels.size() - 1);
            int half = w / 2, full = w;
            int[] to = new int[half * half];
            for (int y = 0; y < half; y++) {
                for (int x = 0; x < half; x++) {
                    int i = y * 2 * full + x * 2;
                    to[y * half + x] = mix(mix(from[i], from[i + 1], 128), mix(from[i + full], from[i + full + 1], 128), 128);
                }
            }
            levels.add(to);
        }
        return levels.toArray(int[][]::new);
    }

    /** a에서 b로 part/256만큼 옮긴 색. */
    private static int mix(int a, int b, int part) {
        int rb = a & 0xFF00FF, g = a & 0xFF00;
        rb += ((b & 0xFF00FF) - rb) * part >> 8;
        g += ((b & 0xFF00) - g) * part >> 8;
        return rb & 0xFF00FF | g & 0xFF00;
    }

    /** 자세한 자료를 쓰는 정도(0~1). 가장자리에서는 거친 자료로 서서히 넘어간다. */
    private double nearness(double x, double y) {
        double inside = near.half - Math.max(Math.abs(x), Math.abs(y));
        return Math.max(0, Math.min(1, inside / (near.half * 0.08)));
    }

    /** 과장한 땅의 높이. */
    double height(double x, double y) {
        double part = nearness(x, y);
        if (part >= 1) return near.heights.at(x, y);
        double base = far.heights.at(x, y);
        return part <= 0 ? base : base + (near.heights.at(x, y) - base) * part;
    }

    private int color(double x, double y, double size, double part) {
        if (part >= 1) return near.picture.at(x, y, size);
        int base = far.picture.at(x, y, size);
        return part <= 0 ? base : mix(base, near.picture.at(x, y, size), (int) (part * 256));
    }

    /** 세로줄마다 가까운 땅부터 멀리 나아가며, 앞의 땅에 가리지 않은 부분만 칠한다. */
    void paint(BufferedImage image, Camera camera) {
        int w = image.getWidth(), h = image.getHeight();
        int[] out = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        if (depths == null || depths.length != w * h) depths = new float[w * h];
        width = w;
        Arrays.fill(depths, Float.MAX_VALUE);
        IntStream.range(0, w).parallel().forEach(column -> paintColumn(out, w, h, column, camera));
    }

    private void paintColumn(int[] out, int w, int h, int column, Camera c) {
        double side = (column + 0.5 - w / 2.0) / c.focal;
        double dirX = c.forwardX - c.forwardY * side, dirY = c.forwardY + c.forwardX * side;
        int bottom = h; // 이 줄부터 아래는 이미 칠했다.
        double beforeRow = h;
        int beforeColor = 0;
        boolean first = true;
        double d = 20;
        while (d < limit && bottom > 0) {
            double x = c.x + dirX * d, y = c.y + dirY * d, ground = height(x, y);
            double row = c.row(ground, d);
            // 땅에서 화면 한 줄만큼 나아간다. 비스듬한 땅이나 먼 산에서 너무 성큼 가지 않게 한다.
            double step = Math.max(d * 0.0012, Math.min(d * 0.007, d * d / (c.focal * Math.max(20, c.z - ground))));
            if (row < bottom) {
                int color = color(x, y, Math.max(d / c.focal, step * 0.6), nearness(x, y));
                color = mix(color, HAZE, (int) (256 * (1 - Math.exp(-Math.pow(d / limit * 1.5, 1.5)))));
                if (first) {
                    beforeColor = color;
                    beforeRow = row;
                }
                int top = Math.max(0, (int) Math.ceil(row - 0.5));
                double span = beforeRow - row;
                for (int r = top; r < bottom; r++) {
                    int part = span < 1 ? 0 : (int) (256 * Math.max(0, Math.min(1, (r + 0.5 - row) / span)));
                    out[r * w + column] = part == 0 ? color : mix(color, beforeColor, part);
                    depths[r * w + column] = (float) d;
                }
                bottom = Math.min(bottom, top);
                beforeColor = color;
                first = false;
            } else if (!first) {
                // 능선 너머로 숨은 땅. 다시 보이는 곳의 색이 앞 능선 색과 섞이지 않게 한다.
                beforeColor = color(x, y, d / c.focal, nearness(x, y));
            }
            beforeRow = row;
            d += row > h * 1.3 ? d * 0.03 : step; // 화면 아래로 벗어난 땅은 성큼 지나간다.
        }
        for (int r = 0; r < bottom; r++) {
            double up = Math.max(0, Math.min(1, (c.horizon - r) / (h * 0.6)));
            out[r * w + column] = mix(HAZE, SKY, (int) (256 * up));
        }
    }

    /** 방금 그린 화면에서 그 점이 땅에 가리지 않고 보이는지. */
    boolean visible(double column, double row, double depth) {
        int x = (int) column, y = (int) row;
        if (x < 0 || y < 0 || x >= width || y >= depths.length / width) return false;
        return depths[y * width + x] * 1.02 + 15 >= depth;
    }
}
