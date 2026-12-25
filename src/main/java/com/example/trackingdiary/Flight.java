package com.example.trackingdiary;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 3D 땅 위에서 경로를 뒤따라가는 카메라와, 땅 위에 겹쳐 그리는 경로와 봉우리 이름. */
final class Flight {
    /** 경로를 촘촘히 나눈 점. 높이는 땅에 살짝 띄운다. */
    private record Spot(double x, double y, double z, double meters, boolean jump) {}

    private static final class Peak {
        final String name;
        final double x, y, z;
        /** 능선에 걸쳐 보였다 숨었다 할 때 깜빡이지 않게 서서히 바꾼다. */
        double alpha;

        Peak(String name, double x, double y, double z) {
            this.name = name;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    final Terrain land;
    private final List<Spot> spots = new ArrayList<>();
    private final List<Peak> peaks = new ArrayList<>();
    private final int w, h;
    private final double focal, row;
    /** 뒤따라갈 때와 전체를 볼 때 떨어지는 거리(m). */
    private final double close, wide;
    private final double gap;

    private Terrain.Camera camera;
    private double targetX, targetY, targetZ, heading, rise, turned;
    private boolean started;

    /** @param step 자료를 받는 사이사이에 부른다. */
    Flight(TileSource tiles, MapSettings settings, double centerX, double centerY, double spanX, double spanY,
           int w, int h, Runnable step) throws IOException {
        this.w = w;
        this.h = h;
        focal = 0.7 * Math.max(w, h);
        row = h * 0.56;
        double meters = 40_075_016.7 / Math.cosh((0.5 - centerY) * 2 * Math.PI);
        double extent = Math.hypot(spanX, spanY) * meters;
        if (extent > 400_000) throw new IOException("경로가 너무 넓어 3D로 만들 수 없습니다. 평면 지도로 만들어 주세요.");
        // 더 가까이 가면 위성사진이 흐려 산을 알아보기 어렵다.
        close = Math.max(1500, Math.min(9000, extent * 0.3));
        // 어느 쪽에서 보든 경로의 가까운 끝까지 아래쪽 그래프 위로 들어오게 물러난다.
        double deep = extent / 2 * (1 + focal * 0.5 / (h * 0.2)) * 1.15;
        wide = Math.max(close * 1.3, Math.max(extent * focal / w / 0.72, deep));
        gap = Math.max(12, extent / 1500);
        double half = Math.max(spanX, spanY) * meters / 2 + close * 1.3;
        land = new Terrain(tiles, settings, centerX, centerY, half, wide, step);
        try {
            readPeaks(tiles, centerX, centerY, half, meters);
        } catch (InterruptedException e) {
            throw new InterruptedIOException();
        } catch (IOException e) {
            // 봉우리 이름이 없어도 영상은 만든다.
        }
    }

    private void readPeaks(TileSource tiles, double centerX, double centerY, double half, double meters)
            throws IOException, InterruptedException {
        int z = 12;
        while (z > 8 && 2 * half / meters * (1 << z) > 4) z--;
        double count = 1 << z, reach = half / meters;
        List<MapStyle.Label> found = new ArrayList<>();
        for (int y = (int) Math.max(0, (centerY - reach) * count); y <= Math.min(count - 1, (centerY + reach) * count); y++) {
            for (int x = (int) Math.floor((centerX - reach) * count); x <= (centerX + reach) * count; x++) {
                TileKey key = new TileKey(z, Math.floorMod(x, (int) count), y);
                for (MapStyle.Label label : MapStyle.labels(tiles.load(MapSource.OPENFREEMAP, key), key)) {
                    if (label.peak() && label.priority() < 45 && !label.text().startsWith("삼각점")) found.add(label);
                }
            }
        }
        found.sort(Comparator.comparingInt(MapStyle.Label::priority));
        Set<String> names = new HashSet<>();
        for (MapStyle.Label label : found) {
            if (peaks.size() >= 60 || !names.add(label.text())) continue;
            double[] at = land.local(label.x(), label.y());
            peaks.add(new Peak(label.text(), at[0], at[1], land.height(at[0], at[1])));
        }
    }

    /** 경로의 다음 점. 사이를 촘촘히 나눠 땅의 굴곡을 따라가게 한다. */
    void add(double x, double y, double meters, boolean jump) {
        if (!jump && !spots.isEmpty()) {
            Spot last = spots.get(spots.size() - 1);
            int parts = (int) Math.min(2000, Math.ceil(Math.hypot(x - last.x, y - last.y) / gap));
            for (int i = 1; i < parts; i++) {
                double part = i / (double) parts;
                put(last.x + (x - last.x) * part, last.y + (y - last.y) * part, last.meters + (meters - last.meters) * part, false);
            }
        }
        put(x, y, meters, jump);
    }

    private void put(double x, double y, double meters, boolean jump) {
        spots.add(new Spot(x, y, land.height(x, y) + 4, meters, jump));
    }

    /** 그 거리에 있는 점. */
    private Spot at(double meters) {
        int from = 0, to = spots.size() - 1;
        while (from < to) {
            int middle = (from + to) >>> 1;
            if (spots.get(middle).meters < meters) from = middle + 1;
            else to = middle;
        }
        return spots.get(from);
    }

    /** 다음 화면의 카메라를 정한다. 한 화면에 한 번씩 부른다.
     *  @param part 0이면 전체를 보고 1이면 바로 뒤를 따라간다. */
    void look(double meters, double part) {
        Spot now = at(meters), behind = at(meters - close * 0.5), ahead = at(meters + close * 0.7);
        double dx = ahead.x - behind.x, dy = ahead.y - behind.y;
        double wanted = Math.hypot(dx, dy) > close * 0.25 ? Math.atan2(dx, -dy) : heading; // 되돌아서는 곳에서는 방향을 지킨다.
        if (!started) {
            targetX = now.x;
            targetY = now.y;
            targetZ = now.z;
            heading = wanted;
        }
        double off = Math.IEEEremainder(wanted - heading, 2 * Math.PI);
        heading += Math.max(-0.02, Math.min(0.02, off * 0.03));
        targetX += (now.x - targetX) * 0.12;
        targetY += (now.y - targetY) * 0.12;
        targetZ += (now.z - targetZ) * 0.08;
        if (part < 1) turned += 0.0025 * (1 - part); // 전체를 보는 동안 천천히 돈다.

        double t = part * part * (3 - 2 * part);
        double distance = wide * Math.pow(close / wide, t);
        // 배율이 바뀌는 만큼 가운데도 옮겨야 화면에서 고르게 움직인다.
        double k = wide == close ? t : (wide - distance) / (wide - close);
        double middle = land.height(0, 0);
        double x = targetX * k, y = targetY * k, z = middle + (targetZ - middle) * k, direction = heading + turned * (1 - t);
        double needed = clear(x, y, z, direction, distance, 0.5 + (0.3 - 0.5) * t);
        rise = started ? rise + (needed - rise) * 0.07 : needed;
        started = true;
        camera = new Terrain.Camera(x, y, z, direction, distance, distance * rise, focal, row);
    }

    /** 카메라와 보는 곳 사이의 산에 가리지 않는 기울기. 너무 가파르게 내려다보지는 않는다. */
    private double clear(double x, double y, double z, double direction, double distance, double least) {
        double needed = least;
        for (int i = 1; i <= 16; i++) {
            double away = distance * i / 14;
            double ground = land.height(x - Math.sin(direction) * away, y + Math.cos(direction) * away);
            needed = Math.max(needed, (ground - z + distance * 0.05) / away);
        }
        return Math.min(1.5, needed);
    }

    /** 땅과 경로, 봉우리 이름을 그린다.
     *  @return 지금 있는 곳의 화면 좌표 */
    double[] paint(Graphics2D g, BufferedImage frame, double x, double y, double meters) {
        land.paint(frame, camera);
        Path2D seen = new Path2D.Double(), hidden = new Path2D.Double(), walked = new Path2D.Double(), walkedHidden = new Path2D.Double();
        double beforeX = 0, beforeY = 0;
        boolean joined = false;
        Path2D last = null;
        for (Spot s : spots) {
            double depth = camera.depth(s.x, s.y);
            if (depth < 40) {
                joined = false;
                continue;
            }
            double px = w / 2.0 + camera.column(s.x, s.y, depth), py = camera.row(s.z, depth);
            if (px < -w || px > 2 * w || py < -h || py > 2 * h) {
                joined = false;
                continue;
            }
            // 화면 밖은 가린 것으로 치지 않는다.
            boolean clear = px < 0 || py < 0 || px >= w || py >= h || land.visible(px, py, depth);
            Path2D path = s.meters <= meters ? clear ? walked : walkedHidden : clear ? seen : hidden;
            if (joined && !s.jump) {
                if (path != last) path.moveTo(beforeX, beforeY);
                path.lineTo(px, py);
                last = path;
            } else {
                last = null;
            }
            beforeX = px;
            beforeY = py;
            joined = true;
        }
        Color line = RouteVideo.LINE;
        RouteVideo.line(g, hidden, 3, new Color(255, 255, 255, 70));
        RouteVideo.line(g, walkedHidden, 3, new Color(line.getRed(), line.getGreen(), line.getBlue(), 90));
        RouteVideo.line(g, seen, 5, new Color(255, 255, 255, 190));
        RouteVideo.line(g, walked, 9, new Color(255, 255, 255, 220));
        RouteVideo.line(g, walked, 6, line);
        paintPeaks(g);
        double z = land.height(x, y) + 4, depth = Math.max(40, camera.depth(x, y));
        return new double[] {w / 2.0 + camera.column(x, y, depth), camera.row(z, depth)};
    }

    private void paintPeaks(Graphics2D g) {
        g.setFont(Theme.font(Font.BOLD, 15));
        FontMetrics m = g.getFontMetrics();
        List<Rectangle> taken = new ArrayList<>();
        taken.add(new Rectangle(0, 0, w, 104)); // 제목
        taken.add(new Rectangle(0, h - 160, w, 160)); // 고도 그래프
        for (Peak peak : peaks) {
            double depth = camera.depth(peak.x, peak.y);
            boolean show = false;
            if (depth > 200) {
                double px = w / 2.0 + camera.column(peak.x, peak.y, depth), py = camera.row(peak.z, depth);
                int width = m.stringWidth(peak.name) + 14;
                Rectangle box = new Rectangle((int) (px - width / 2.0), (int) py - 48, width, 24);
                show = land.visible(px, py - 2, depth) && taken.size() < 14 && box.x > 0 && box.x + width < w && taken.stream().noneMatch(box::intersects);
                if (show) taken.add(new Rectangle(box.x - 6, box.y - 4, width + 12, 32));
                double alpha = Math.max(0, Math.min(1, peak.alpha + (show ? 0.08 : -0.08)));
                if (alpha > 0) {
                    g.setColor(new Color(255, 255, 255, (int) (200 * alpha)));
                    g.fillRect((int) px, box.y + 24, 2, 22);
                    g.setColor(new Color(20, 30, 25, (int) (165 * alpha)));
                    g.fillRoundRect(box.x, box.y, width, 24, 10, 10);
                    g.setColor(new Color(255, 255, 255, (int) (255 * alpha)));
                    g.drawString(peak.name, box.x + 7, box.y + 17);
                }
            }
            peak.alpha = Math.max(0, Math.min(1, peak.alpha + (show ? 0.08 : -0.08)));
        }
    }
}
