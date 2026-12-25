package com.example.trackingdiary;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.function.DoublePredicate;
import java.util.stream.Collectors;

/** 프로필 사진이 3D 땅이나 평면 지도 위의 경로를 따라가고, 사진을 찍은 곳에서 사진을 보여 주는 영상을 만든다. */
final class RouteVideo {
    /**
     * @param seconds 경로를 따라가는 시간. 사진을 보여 주는 시간은 더해진다.
     * @param avatar  프로필 사진. 없으면 null
     * @param relief  산을 입체로 세울지. 아니면 평면 지도
     */
    record Options(int width, int height, int seconds, BufferedImage avatar, String title, String subtitle, boolean relief) {}

    /** 경로 위의 점. x와 y는 큰 지도 그림의 픽셀 좌표이고, 3D에서는 땅의 좌표(m)다. */
    private record Point(double x, double y, Profile.Sample at, double meters, boolean jump) {}

    private record Photo(Path file, String caption, double meters) {}

    static final int FPS = 24;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    static final Color LINE = MapView.trackColor(0);
    private static final int RADIUS = 34;

    private final Options options;
    private final int w, h;
    private final List<Point> points = new ArrayList<>();
    private final List<Photo> photos = new ArrayList<>();
    /** 평면 지도에서만 쓰는 큰 지도와 반으로 줄인 것. */
    private final BufferedImage map, half;
    /** 3D에서만 쓴다. */
    private final Flight flight;
    private final String credits;
    private final BufferedImage frame;
    private final Path2D whole = new Path2D.Double(), done = new Path2D.Double();
    private double overview;
    private final double total;
    private final double photoSeconds;
    private double minEle = Double.POSITIVE_INFINITY, maxEle = Double.NEGATIVE_INFINITY;

    // 카메라. 큰 지도에서의 가운데 좌표와, 그 한 픽셀이 화면에서 차지하는 크기
    private double cameraX, cameraY, scale;
    private int next = 1;
    private double x, y;
    private int count;
    private final int frames;
    private final DoublePredicate progress;
    private VideoFile out;

    /** @param progress 진행률(0~1)을 받는다. false를 돌려주면 그만둔다. */
    static void write(Path file, Options options, TileSource tiles, MapSettings settings, List<TrackPath> tracks,
                      List<Path> photos, DoublePredicate progress) throws IOException {
        Path temp = file.resolveSibling(file.getFileName() + ".part");
        try {
            RouteVideo video = new RouteVideo(options, tiles, settings, tracks, photos, progress);
            try (VideoFile out = new VideoFile(temp, options.width, options.height, FPS)) {
                video.out = out;
                video.run();
                out.finish();
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private RouteVideo(Options options, TileSource tiles, MapSettings settings, List<TrackPath> tracks, List<Path> photoFiles,
                       DoublePredicate progress) throws IOException {
        this.options = options;
        this.progress = progress;
        w = options.width;
        h = options.height;
        List<Profile.Sample> samples = tracks.stream().flatMap(t -> t.profile().samples().stream()).toList();
        if (samples.size() < 2) throw new IOException("경로가 너무 짧아 영상을 만들 수 없습니다.");
        double minX = 1, minY = 1, maxX = 0, maxY = 0;
        for (Profile.Sample s : samples) {
            minX = Math.min(minX, TileKey.worldX(s.lon()));
            maxX = Math.max(maxX, TileKey.worldX(s.lon()));
            minY = Math.min(minY, TileKey.worldY(s.lat()));
            maxY = Math.max(maxY, TileKey.worldY(s.lat()));
        }
        progress(0);
        double centerX = (minX + maxX) / 2, centerY = (minY + maxY) / 2;
        double left = 0, top = 0, world = 0;
        if (options.relief) {
            map = half = null;
            flight = new Flight(tiles, settings, centerX, centerY, maxX - minX, maxY - minY, w, h, () -> progress(0));
        } else {
            flight = null;
            // 전체가 한눈에 들어오는 배율보다 크게 그린 지도 한 장을 만들어 그 위에서 카메라를 옮긴다.
            boolean satellite = settings.base() == MapSource.SATELLITE;
            int zoom = satellite ? 14 : 16; // 위성사진은 더 확대하면 흐리기만 하다.
            while (zoom > 5 && ((maxX - minX) * MapView.worldSize(zoom) > w - 180 || (maxY - minY) * MapView.worldSize(zoom) > h - 340)) zoom--;
            int closer = satellite || settings.base() == MapSource.OPENTOPOMAP ? 1 : 2; // 그림 지도는 흐려지거나 받을 타일이 많아 덜 확대한다.
            overview = 1.0 / (1 << closer);
            zoom += closer;
            map = MapView.still(tiles, settings, centerX, centerY, zoom, w << closer, h << closer, true);
            half = new BufferedImage(map.getWidth() / 2, map.getHeight() / 2, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = half.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(map, 0, 0, half.getWidth(), half.getHeight(), null);
            g.dispose();
            world = MapView.worldSize(zoom);
            left = centerX * world - map.getWidth() / 2.0;
            top = centerY * world - map.getHeight() / 2.0;
        }
        frame = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);

        double before = 0;
        for (TrackPath track : tracks) {
            List<Profile.Sample> own = track.profile().samples();
            for (int i = 0; i < own.size(); i++) {
                Profile.Sample s = own.get(i);
                Point p = new Point(flight != null ? flight.land.x(s.lon()) : TileKey.worldX(s.lon()) * world - left,
                        flight != null ? flight.land.y(s.lat()) : TileKey.worldY(s.lat()) * world - top, s, before + s.meters(), i == 0 || s.segmentStart());
                Point last = points.isEmpty() ? null : points.get(points.size() - 1);
                // 구분되지 않게 가까운 점은 뺀다. 끊긴 곳과 끝은 남긴다.
                boolean edge = p.jump || i == own.size() - 1 || own.get(i + 1).segmentStart();
                if (!edge && Math.hypot(p.x - last.x, p.y - last.y) < 3) continue;
                points.add(p);
                if (!Double.isNaN(s.ele())) {
                    minEle = Math.min(minEle, s.ele());
                    maxEle = Math.max(maxEle, s.ele());
                }
            }
            before += track.profile().meters();
        }
        total = before;
        if (total <= 0) throw new IOException("움직인 거리가 없어 영상을 만들 수 없습니다.");
        for (Point p : points) {
            if (p.jump) whole.moveTo(p.x, p.y);
            else whole.lineTo(p.x, p.y);
            if (flight != null) flight.add(p.x, p.y, p.meters, p.jump);
        }
        placePhotos(photoFiles, tracks);
        photoSeconds = photos.isEmpty() ? 0 : Math.max(1.2, Math.min(2.6, 70.0 / photos.size()));
        List<String> names = settings.base().credits.stream().map(MapSource.Credit::text).collect(Collectors.toCollection(ArrayList::new));
        if (settings.showsContours()) MapSource.CONTOURS.credits.forEach(c -> names.add(c.text()));
        if (settings.showsHillshade()) MapSource.HILLSHADE.credits.forEach(c -> names.add(c.text()));
        if (flight != null) MapSource.ELEVATION.credits.forEach(c -> names.add(c.text()));
        credits = String.join("  ", names);
        frames = frames(1.5) * 3 + frames(options.seconds) + photos.size() * frames(photoSeconds) + frames(3.5);
    }

    private static int frames(double seconds) {
        return (int) Math.round(seconds * FPS);
    }

    /** 찍은 곳을 아는 사진은 지나갈 때, 모르는 사진은 도착한 뒤에 보여 준다. */
    private void placePhotos(List<Path> files, List<TrackPath> tracks) {
        List<Path> unknown = new ArrayList<>(files);
        for (PhotoPin pin : PhotoPin.place(files, tracks)) {
            Point best = null;
            double nearest = Double.MAX_VALUE;
            for (Point p : points) {
                double away = distance(p.at, pin);
                if (away > 500) continue;
                // 같은 길로 되돌아온 산행이면 찍은 시각에 가까운 쪽을 고른다.
                if (pin.taken() != null && p.at.time() != null) {
                    away += Math.abs(Duration.between(p.at.time().toLocalDateTime(), pin.taken()).toSeconds()) / 10.0;
                }
                if (away >= nearest) continue;
                nearest = away;
                best = p;
            }
            if (best == null) continue;
            unknown.remove(pin.file());
            photos.add(new Photo(pin.file(), pin.taken() == null ? "" : TIME.format(pin.taken()), best.meters));
        }
        photos.sort(Comparator.comparingDouble(Photo::meters));
        for (Path file : unknown) photos.add(new Photo(file, "", Double.MAX_VALUE));
    }

    private static double distance(Profile.Sample s, PhotoPin pin) {
        double dy = (s.lat() - pin.lat()) * 111_320, dx = (s.lon() - pin.lon()) * 111_320 * Math.cos(Math.toRadians(s.lat()));
        return Math.hypot(dx, dy);
    }

    private void run() throws IOException {
        Point first = points.get(0);
        x = first.x;
        y = first.y;
        done.moveTo(x, y);
        if (flight != null) {
            fly();
            return;
        }
        double middleX = map.getWidth() / 2.0, middleY = map.getHeight() / 2.0;
        look(middleX, middleY, overview);
        for (int i = 0; i < frames(1.5); i++) paint(0, 0, null, 0, 0);
        for (int i = 1; i <= frames(1.5); i++) {
            move(middleX, middleY, overview, x, y, 1, i / (double) frames(1.5));
            paint(0, 0, null, 0, 0);
        }
        walk();
        double fromX = cameraX, fromY = cameraY;
        for (int i = 1; i <= frames(1.5); i++) {
            move(fromX, fromY, 1, middleX, middleY, overview, i / (double) frames(1.5));
            paint(total, 0, null, 0, 0);
        }
        for (int i = 0; i < frames(3.5); i++) paint(total, 0, null, 0, Math.min(1, i / 8.0));
    }

    /** 산 전체를 돌아보다가 내려가 뒤를 따라가고, 도착하면 다시 올라온다. */
    private void fly() throws IOException {
        for (int i = 0; i < frames(1.5); i++) {
            flight.look(0, 0);
            paint(0, 0, null, 0, 0);
        }
        for (int i = 1; i <= frames(1.5); i++) {
            flight.look(0, i / (double) frames(1.5));
            paint(0, 0, null, 0, 0);
        }
        walk();
        for (int i = 1; i <= frames(1.5); i++) {
            flight.look(total, 1 - i / (double) frames(1.5));
            paint(total, 0, null, 0, 0);
        }
        for (int i = 0; i < frames(3.5); i++) {
            flight.look(total, 0);
            paint(total, 0, null, 0, Math.min(1, i / 8.0));
        }
    }

    /** 경로를 따라가며 사진을 보여 준다. */
    private void walk() throws IOException {
        int steps = frames(options.seconds), shown = 0;
        double meters = 0;
        for (int i = 1; i <= steps; i++) {
            double target = total * i / steps;
            while (shown < photos.size() && photos.get(shown).meters <= target) {
                meters = photos.get(shown).meters;
                advance(meters);
                show(photos.get(shown++), meters);
            }
            meters = target;
            advance(meters);
            follow(meters);
            paint(meters, i, null, 0, 0);
        }
        while (shown < photos.size()) show(photos.get(shown++), total);
    }

    private void show(Photo photo, double meters) throws IOException {
        BufferedImage image = Photos.load(photo.file, Math.max(w, h));
        int length = frames(photoSeconds);
        for (int i = 0; i < length; i++) {
            follow(meters);
            double alpha = Math.min(1, Math.min(i + 1, length - i) / 7.0);
            paint(meters, 0, new Card(image, photo.caption), alpha, 0);
        }
    }

    private record Card(BufferedImage image, String caption) {}

    /** 그 거리까지 지나온 길을 잇는다. 기록이 끊긴 곳은 건너뛴다. */
    private void advance(double meters) {
        while (next < points.size() && points.get(next).meters <= meters) {
            Point p = points.get(next++);
            if (p.jump) done.moveTo(p.x, p.y);
            else done.lineTo(p.x, p.y);
            x = p.x;
            y = p.y;
        }
        if (next >= points.size() || points.get(next).jump) return;
        Point a = points.get(next - 1), b = points.get(next);
        double part = b.meters > a.meters ? Math.max(0, (meters - a.meters) / (b.meters - a.meters)) : 0;
        x = a.x + (b.x - a.x) * part;
        y = a.y + (b.y - a.y) * part;
    }

    private void follow(double meters) {
        if (flight != null) flight.look(meters, 1);
        else look(cameraX + (x - cameraX) * 0.09, cameraY + (y - cameraY) * 0.09, 1);
    }

    /** 처음과 끝을 부드럽게 하면서 확대하거나 축소한다. */
    private void move(double fromX, double fromY, double fromScale, double toX, double toY, double toScale, double part) {
        double t = part * part * (3 - 2 * part);
        double now = fromScale * Math.pow(toScale / fromScale, t);
        // 배율이 바뀌는 만큼 가운데도 옮겨야 화면에서 고르게 움직인다.
        double k = (1 / fromScale - 1 / now) / (1 / fromScale - 1 / toScale);
        look(fromX + (toX - fromX) * k, fromY + (toY - fromY) * k, now);
    }

    /** 지도 그림 밖이 보이지 않게 가운데를 정한다. */
    private void look(double centerX, double centerY, double newScale) {
        scale = newScale;
        double marginX = w / 2.0 / scale, marginY = h / 2.0 / scale;
        cameraX = Math.max(marginX, Math.min(map.getWidth() - marginX, centerX));
        cameraY = Math.max(marginY, Math.min(map.getHeight() - marginY, centerY));
    }

    private void progress(double part) {
        if (!progress.test(part)) throw new CancellationException();
    }

    /** @param step 걷는 동안의 순서. 멈춰 있으면 0
     *  @param summary 마지막에 결과를 보여 주는 정도(0~1) */
    private void paint(double meters, int step, Card card, double cardAlpha, double summary) throws IOException {
        progress(count++ / (double) frames);
        Graphics2D g = frame.createGraphics();
        Theme.smooth(g);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        double[] at;
        if (flight != null) {
            at = flight.paint(g, frame, x, y, meters);
        } else {
            AffineTransform view = new AffineTransform(scale, 0, 0, scale, w / 2.0 - cameraX * scale, h / 2.0 - cameraY * scale);
            AffineTransform image = new AffineTransform(view);
            boolean small = scale <= 0.5;
            if (small) image.scale(2, 2);
            g.drawImage(small ? half : map, image, null);

            Shape route = whole.createTransformedShape(view);
            line(g, route, 8, new Color(255, 255, 255, 200));
            line(g, route, 4, new Color(LINE.getRed(), LINE.getGreen(), LINE.getBlue(), 90));
            Path2D walked = new Path2D.Double(done);
            walked.lineTo(x, y);
            line(g, walked.createTransformedShape(view), 6, LINE);
            at = new double[] {x, y};
            view.transform(at, 0, at, 0, 1);
        }
        double bounce = step == 0 ? 0 : Math.abs(Math.sin(step * Math.PI / 7)) * 5;
        avatar(g, at[0], at[1], bounce);
        heading(g);
        if (summary < 1) status(g, meters);
        if (card != null) card(g, card, cardAlpha);
        if (summary > 0) summary(g, summary);
        credits(g);
        g.dispose();
        out.add(frame);
    }

    static void line(Graphics2D g, Shape shape, float width, Color color) {
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(color);
        g.draw(shape);
    }

    /** 지점을 가리키는 동그란 프로필 사진. */
    private void avatar(Graphics2D g, double px, double py, double bounce) {
        g.setColor(new Color(0, 0, 0, 60));
        g.fill(new Ellipse2D.Double(px - 12, py - 4, 24, 9));
        double cy = py - RADIUS - 18 - bounce;
        Path2D tail = new Path2D.Double();
        tail.moveTo(px - 13, cy + RADIUS - 2);
        tail.lineTo(px, py - bounce);
        tail.lineTo(px + 13, cy + RADIUS - 2);
        tail.closePath();
        g.setColor(Color.WHITE);
        g.fill(tail);
        Ellipse2D ring = new Ellipse2D.Double(px - RADIUS - 4, cy - RADIUS - 4, RADIUS * 2 + 8, RADIUS * 2 + 8);
        g.fill(ring);
        g.setStroke(new BasicStroke(1));
        g.setColor(new Color(0, 0, 0, 70));
        g.draw(ring);
        paintAvatar(g, options.avatar, px - RADIUS, cy - RADIUS, RADIUS * 2);
    }

    /** 프로필 사진을 동그랗게 그린다. 없으면 사람 모양을 그린다. */
    static void paintAvatar(Graphics2D graphics, BufferedImage avatar, double x, double y, double size) {
        Graphics2D g = (Graphics2D) graphics.create();
        Shape circle = new Ellipse2D.Double(x, y, size, size);
        g.setColor(Theme.ACCENT);
        g.fill(circle);
        g.clip(circle);
        if (avatar != null) {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(avatar, new AffineTransform(size / avatar.getWidth(), 0, 0, size / avatar.getHeight(), x, y), null);
        } else {
            g.setColor(Color.WHITE);
            g.fill(new Ellipse2D.Double(x + size * 0.34, y + size * 0.2, size * 0.32, size * 0.32));
            g.fill(new Ellipse2D.Double(x + size * 0.2, y + size * 0.58, size * 0.6, size * 0.7));
        }
        g.dispose();
    }

    private static void panel(Graphics2D g, double x, double y, double width, double height) {
        g.setColor(new Color(255, 255, 255, 225));
        g.fill(new RoundRectangle2D.Double(x, y, width, height, 18, 18));
    }

    private static String fit(FontMetrics m, String text, int width) {
        if (m.stringWidth(text) <= width) return text;
        while (!text.isEmpty() && m.stringWidth(text + "…") > width) text = text.substring(0, text.length() - 1);
        return text + "…";
    }

    private void heading(Graphics2D g) {
        Font big = Theme.font(Font.BOLD, 26), small = Theme.font(Font.PLAIN, 17);
        String title = fit(g.getFontMetrics(big), options.title, w - 110);
        int width = Math.max(g.getFontMetrics(big).stringWidth(title), g.getFontMetrics(small).stringWidth(options.subtitle));
        panel(g, 24, 24, width + 36, 76);
        g.setColor(Theme.TEXT);
        g.setFont(big);
        g.drawString(title, 42, 57);
        g.setColor(Theme.MUTED);
        g.setFont(small);
        g.drawString(options.subtitle, 42, 84);
    }

    /** 고도 그래프와 지금까지의 거리, 고도, 시각. */
    private void status(Graphics2D g, double meters) {
        int width = Math.min(w - 48, 620), left = (w - width) / 2, top = h - 150, height = 112;
        panel(g, left, top, width, height);
        Profile.Sample now = points.get(Math.max(0, next - 1)).at;
        String text = String.format(Locale.ROOT, "%.1f km", meters / 1000);
        if (!Double.isNaN(now.ele())) text += "   ·   고도 " + Math.round(now.ele()) + "m";
        if (now.time() != null) text += "   ·   " + TIME.format(now.time());
        g.setFont(Theme.font(Font.BOLD, 20));
        g.setColor(Theme.TEXT);
        g.drawString(text, left + 20, top + 30);
        double chartLeft = left + 20, chartWidth = width - 40, bottom = top + height - 12, chartHeight = 52;
        double range = maxEle > minEle ? Math.max(maxEle - minEle, 30) : 0;
        Path2D line = new Path2D.Double();
        for (Point p : points) {
            double px = chartLeft + p.meters / total * chartWidth;
            double py = range == 0 || Double.isNaN(p.at.ele()) ? bottom - 3 : bottom - 3 - (p.at.ele() - minEle) / range * (chartHeight - 3);
            if (line.getCurrentPoint() == null) line.moveTo(chartLeft, bottom);
            line.lineTo(px, py);
        }
        line.lineTo(chartLeft + chartWidth, bottom);
        line.closePath();
        g.setColor(new Color(0xCBD3CE));
        g.fill(line);
        Graphics2D part = (Graphics2D) g.create();
        part.clip(new java.awt.geom.Rectangle2D.Double(chartLeft, top, meters / total * chartWidth, height));
        part.setColor(LINE);
        part.fill(line);
        part.dispose();
    }

    private void card(Graphics2D graphics, Card card, double alpha) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.setColor(new Color(0, 0, 0, (int) (90 * alpha)));
        g.fillRect(0, 0, w, h);
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) alpha));
        double room = h - 290, ratio = Math.min(w * 0.82 / card.image.getWidth(), room / card.image.getHeight());
        double grow = ratio * (0.92 + 0.08 * alpha);
        double iw = card.image.getWidth() * grow, ih = card.image.getHeight() * grow;
        double ix = (w - iw) / 2, iy = 112 + (room - ih) / 2;
        g.setColor(Color.WHITE);
        g.fill(new RoundRectangle2D.Double(ix - 10, iy - 10, iw + 20, ih + 20, 10, 10));
        g.drawImage(card.image, new AffineTransform(grow, 0, 0, grow, ix, iy), null);
        if (!card.caption.isEmpty()) {
            g.setFont(Theme.font(Font.BOLD, 20));
            int width = g.getFontMetrics().stringWidth(card.caption) + 24;
            g.setColor(new Color(0, 0, 0, 160));
            g.fill(new RoundRectangle2D.Double(ix + iw - width - 12, iy + ih - 46, width, 34, 12, 12));
            g.setColor(Color.WHITE);
            g.drawString(card.caption, (int) (ix + iw - width), (int) (iy + ih - 22));
        }
        g.dispose();
    }

    private void summary(Graphics2D graphics, double alpha) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) alpha));
        List<String> parts = new ArrayList<>(List.of(DiaryWriter.distance(total)));
        Profile.Sample first = points.get(0).at, last = points.get(points.size() - 1).at;
        if (first.time() != null && last.time() != null && last.time().isAfter(first.time())) {
            parts.add(DiaryWriter.duration(Duration.between(first.time(), last.time())));
        }
        if (maxEle > minEle) parts.add("최고 " + Math.round(maxEle) + "m");
        String text = String.join("  ·  ", parts);
        int size = 40;
        while (size > 20 && g.getFontMetrics(Theme.font(Font.BOLD, size)).stringWidth(text) > w - 130) size -= 2;
        g.setFont(Theme.font(Font.BOLD, size));
        int width = g.getFontMetrics().stringWidth(text);
        int panel = Math.max(width + 72, Math.min(w - 48, 620)); // 경로를 가리지 않게 고도 그래프 자리에 놓는다.
        panel(g, (w - panel) / 2.0, h - 150, panel, 112);
        g.setColor(Theme.ACCENT);
        g.drawString(text, (w - width) / 2, h - 94 + size / 3);
        g.dispose();
    }

    /** 지도에 반드시 표시해야 하는 출처. */
    private void credits(Graphics2D g) {
        g.setFont(Theme.font(Font.PLAIN, 12));
        FontMetrics m = g.getFontMetrics();
        String text = fit(m, credits, w - 20);
        int width = m.stringWidth(text) + 12;
        g.setColor(new Color(255, 255, 255, 200));
        g.fillRect(w - width, h - 20, width, 20);
        g.setColor(Theme.TEXT);
        g.drawString(text, w - width + 6, h - 6);
    }
}
