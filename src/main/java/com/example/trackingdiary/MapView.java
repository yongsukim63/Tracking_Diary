package com.example.trackingdiary;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Path;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;

/** 벡터 지도를 바탕에 깔고 그 위에 GPX 궤적과 사진을 그린다. 끌어서 옮기고 휠로 확대/축소한다. */
final class MapView extends JComponent {
    /** 지도에서 위치를 찍거나 찍어 둔 위치를 눌렀을 때 부른다. */
    interface PlaceEditor {
        void add(double lat, double lon);

        void edit(int index, Point at);
    }

    private record LabelKey(MapSource source, TileKey tile) {}

    private static final int TILE = 512;
    private static final int MIN_ZOOM = 3;
    private static final int MAX_ZOOM = 18;
    private static final int RETRY_MS = 5000;
    private static final Color[] TRACK_COLORS = {new Color(0xD62839), new Color(0x2456C6), new Color(0x8A2BB0)};
    private static final Color START = new Color(0x1B8A4B);
    private static final Color END = new Color(0x2B2B2B);
    static final Color WAYPOINT = new Color(0xE07B00);
    private static final Color KILOMETER = new Color(0x4A5550);
    private static final int HOVER_RANGE = 14;
    private static final int PHOTO = 58;
    private static final int PIN = 10;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final TileSource source;
    private MapSettings settings;
    private final ExecutorService workers = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "map-tile");
        t.setDaemon(true);
        return t;
    });

    // 아래 컬렉션은 화면(EDT) 스레드에서만 다룬다. wanted만 작업 스레드가 읽는다.
    private final LinkedHashMap<TileKey, BufferedImage> images = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<LabelKey, List<MapStyle.Label>> labels = new HashMap<>();
    private final Set<TileKey> pending = new HashSet<>();
    private final Map<TileKey, Long> failed = new HashMap<>();
    private volatile Set<TileKey> wanted = Set.of();
    private double imageScale;
    /** 지도 종류나 해상도가 바뀔 때마다 늘어난다. 이전 설정으로 만든 그림을 가려내는 데 쓴다. */
    private volatile int generation;
    /** 열어 둔 Mapsforge 지도. 여는 데 오래 걸려 작업 스레드에서 연다. */
    private volatile OfflineMap offline;
    private boolean overlayFailed;
    private final Timer retry = new Timer(RETRY_MS, e -> repaint());

    private List<TrackPath> tracks = List.of();
    private final List<Path2D> trackShapes = new ArrayList<>();
    private int shapeZoom = -1;

    private double centerX = TileKey.worldX(127.5);
    private double centerY = TileKey.worldY(36.5);
    private int zoom = 7;
    private boolean fitPending;
    private Profile.Sample highlighted;

    private List<PhotoPin> photos = List.of();
    private final Map<Path, BufferedImage> photoImages = new HashMap<>();
    private List<PhotoGroup> photoGroups = List.of();

    private List<TrackPath.Place> places = List.of();
    /** 위치를 찍을 수 있을 때만 있다. 보기만 할 때는 null. */
    private PlaceEditor placeEditor;

    /** @param onHover 마우스가 가리키는 경로 위의 점. 경로에서 벗어나면 null
     *  @param onOpenPhoto 지도의 사진을 클릭하면 사진 목록과 그중 볼 순서를 넘긴다. */
    MapView(TileSource source, MapSettings settings, Consumer<Profile.Sample> onHover,
            BiConsumer<List<Path>, Integer> onOpenPhoto) {
        this.source = source;
        this.settings = settings;
        setOpaque(true);
        setFocusable(true);
        setToolTipText(""); // 툴팁 사용. 내용은 getToolTipText에서 정한다.
        setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        retry.setRepeats(false);
        MouseAdapter mouse = new MouseAdapter() {
            private Point last;

            @Override
            public void mousePressed(MouseEvent e) {
                last = e.getPoint();
                requestFocusInWindow();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (last == null) return;
                moveBy(last.x - e.getX(), last.y - e.getY());
                last = e.getPoint();
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                Profile.Sample sample = sampleAt(e.getPoint());
                if (sample != highlighted) onHover.accept(sample);
                boolean clickable = placeEditor != null && placeAt(e.getPoint()) >= 0 || photoAt(e.getPoint()) != null;
                setCursor(Cursor.getPredefinedCursor(clickable ? Cursor.HAND_CURSOR
                        : placeEditor != null ? Cursor.CROSSHAIR_CURSOR : Cursor.MOVE_CURSOR));
            }

            @Override
            public void mouseExited(MouseEvent e) {
                onHover.accept(null);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (placeEditor != null && SwingUtilities.isLeftMouseButton(e) && placeAt(e.getPoint()) >= 0) {
                    placeEditor.edit(placeAt(e.getPoint()), e.getPoint());
                    return;
                }
                PhotoGroup group = SwingUtilities.isLeftMouseButton(e) ? photoAt(e.getPoint()) : null;
                if (group != null) {
                    onOpenPhoto.accept(photos.stream().map(PhotoPin::file).toList(), photos.indexOf(group.pins.get(0)));
                } else if (placeEditor != null) {
                    if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 1) addPlaceAt(e.getPoint());
                } else if (e.getClickCount() == 2) zoomBy(1, e.getPoint());
            }

            @Override
            public void mouseWheelMoved(MouseWheelEvent e) {
                if (e.getWheelRotation() != 0) zoomBy(e.getWheelRotation() < 0 ? 1 : -1, e.getPoint());
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                if (fitPending) fit();
            }
        });
    }

    void setSettings(MapSettings settings) {
        this.settings = settings;
        reset();
        repaint();
    }

    private void reset() {
        generation++;
        images.clear();
        labels.clear();
        pending.clear();
        failed.clear();
        overlayFailed = false;
    }

    void setTracks(List<TrackPath> tracks) {
        replaceTracks(tracks);
        fit();
    }

    /** 위치와 배율은 그대로 두고 궤적만 바꾼다. */
    void replaceTracks(List<TrackPath> tracks) {
        this.tracks = tracks;
        highlighted = null;
        shapeZoom = -1;
        repaint();
    }

    /** 지도에 올릴 사진. 그림은 뒤에서 읽어 준비되는 대로 그린다. */
    void setPhotos(List<PhotoPin> pins) {
        photos = List.copyOf(pins);
        photoImages.clear();
        photoGroups = List.of();
        repaint();
        new SwingWorker<Void, Map.Entry<Path, BufferedImage>>() {
            @Override
            protected Void doInBackground() {
                for (PhotoPin pin : pins) {
                    try {
                        publish(Map.entry(pin.file(), Photos.thumbnail(pin.file())));
                    } catch (IOException e) {
                        // 열 수 없는 사진은 빈 액자로 남는다.
                    }
                }
                return null;
            }

            @Override
            protected void process(List<Map.Entry<Path, BufferedImage>> loaded) {
                for (var e : loaded) {
                    if (photos.stream().anyMatch(p -> p.file().equals(e.getKey()))) photoImages.put(e.getKey(), e.getValue());
                }
                repaint();
            }
        }.execute();
    }

    /** @param editor 위치를 찍을 수 있게 하려면 넘긴다. 보기만 하면 null */
    void setPlaces(List<TrackPath.Place> places, PlaceEditor editor) {
        placeEditor = editor;
        setCursor(Cursor.getPredefinedCursor(editor == null ? Cursor.MOVE_CURSOR : Cursor.CROSSHAIR_CURSOR));
        updatePlaces(places);
    }

    void updatePlaces(List<TrackPath.Place> places) {
        this.places = places;
        repaint();
    }

    /** 화면에서 이만큼 떨어진 곳까지의 실제 거리(m). */
    double meters(int pixels, double lat) {
        return pixels / (double) worldSize() * 40_075_017 * Math.cos(Math.toRadians(lat));
    }

    private void addPlaceAt(Point mouse) {
        double x = centerX + (mouse.x - getWidth() / 2.0) / worldSize();
        double y = centerY + (mouse.y - getHeight() / 2.0) / worldSize();
        if (x < 0 || x > 1 || y < 0 || y > 1) return;
        placeEditor.add(Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * y)))), x * 360 - 180);
    }

    private static Rectangle pinBox(Point2D tip) {
        return new Rectangle((int) tip.getX() - PIN - 1, (int) tip.getY() - PIN * 3 - 1, PIN * 2 + 2, PIN * 3 + 3);
    }

    /** 마우스가 가리키는 위치 핀의 순서. 없으면 -1. */
    private int placeAt(Point mouse) {
        long left = Math.round(centerX * worldSize() - getWidth() / 2.0);
        long top = Math.round(centerY * worldSize() - getHeight() / 2.0);
        for (int i = places.size() - 1; i >= 0; i--) { // 나중에 그린 핀이 위에 있다.
            if (pinBox(screen(places.get(i).lat(), places.get(i).lon(), left, top)).contains(mouse)) return i;
        }
        return -1;
    }

    void removePhoto(Path file) {
        photos = photos.stream().filter(p -> !p.file().equals(file)).toList();
        photoImages.remove(file);
        repaint();
    }

    /** 모든 궤적이 보이도록 위치와 배율을 맞춘다. */
    void fit() {
        fitPending = getWidth() == 0 || getHeight() == 0;
        if (fitPending || tracks.isEmpty() && photos.isEmpty() && places.isEmpty()) return;
        List<double[]> points = new ArrayList<>();
        for (TrackPath t : tracks) t.segments().forEach(points::addAll);
        if (points.isEmpty()) for (PhotoPin p : photos) points.add(new double[] {p.lat(), p.lon()});
        for (TrackPath.Place p : places) points.add(new double[] {p.lat(), p.lon()});
        double minX = 1, minY = 1, maxX = 0, maxY = 0;
        for (double[] p : points) {
            double x = TileKey.worldX(p[1]), y = TileKey.worldY(p[0]);
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }
        centerX = (minX + maxX) / 2;
        centerY = (minY + maxY) / 2;
        double w = Math.max(100, getWidth() - 120), h = Math.max(100, getHeight() - 120);
        zoom = 16;
        while (zoom > MIN_ZOOM && ((maxX - minX) * worldSize() > w || (maxY - minY) * worldSize() > h)) zoom--;
        repaint();
    }

    void zoomBy(int step) {
        zoomBy(step, new Point(getWidth() / 2, getHeight() / 2));
    }

    private void zoomBy(int step, Point anchor) {
        int next = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom + step));
        if (next == zoom) return;
        double dx = anchor.x - getWidth() / 2.0, dy = anchor.y - getHeight() / 2.0;
        double x = centerX + dx / worldSize(), y = centerY + dy / worldSize();
        zoom = next;
        centerX = x - dx / worldSize();
        centerY = y - dy / worldSize();
        moveBy(0, 0);
    }

    void moveBy(double dx, double dy) {
        centerX = Math.max(0, Math.min(1, centerX + dx / worldSize()));
        centerY = Math.max(0, Math.min(1, centerY + dy / worldSize()));
        repaint();
    }

    private double worldSize() {
        return worldSize(zoom);
    }

    /** 그 배율에서 세계 지도 한 변의 픽셀 수. */
    static double worldSize(int zoom) {
        return TILE * (double) (1L << zoom);
    }

    /** 화면에 띄우지 않고 그린 지도 그림. 타일을 모두 받을 때까지 기다린다.
     *  @param names 지명도 그릴지 */
    static BufferedImage still(TileSource source, MapSettings settings, double centerX, double centerY, int zoom,
                               int width, int height, boolean names) throws IOException {
        MapView view = new MapView(source, settings, s -> {}, (files, index) -> {});
        view.unnamed = !names;
        try {
            return view.still(centerX, centerY, zoom, width, height);
        } finally {
            view.workers.shutdownNow();
            if (view.offline != null) view.offline.close();
        }
    }

    /** 지명을 읽지도 그리지도 않는다. */
    private volatile boolean unnamed;

    private BufferedImage still(double x, double y, int newZoom, int width, int height) throws IOException {
        setSize(width, height);
        centerX = x;
        centerY = y;
        zoom = newZoom;
        long left = Math.round(centerX * worldSize() - width / 2.0), top = Math.round(centerY * worldSize() - height / 2.0);
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = result.createGraphics();
        Theme.smooth(g);
        g.setColor(MapStyle.LAND);
        g.fillRect(0, 0, width, height);
        Set<TileKey> visible = visible(left, top);
        wanted = visible;
        Map<LabelKey, List<MapStyle.Label>> found = new ConcurrentHashMap<>();
        Map<TileKey, Future<BufferedImage>> parts = new LinkedHashMap<>();
        for (TileKey key : visible) {
            parts.put(key, workers.submit(() -> {
                BufferedImage image = render(key, settings, 1).image;
                if (unnamed) return image;
                for (LabelKey k : labelKeys(key)) { // 타일이 많으면 곧 메모리에서 밀려나므로 바로 지명을 뽑는다.
                    List<MapStyle.Label> names = readLabels(k);
                    if (names == null) continue;
                    // 위성사진에는 봉우리와 마을 이름만 남긴다. 길과 가게(80부터) 이름까지 적으면 사진이 가린다.
                    if (settings.base() == MapSource.SATELLITE) names = names.stream().filter(n -> n.length() == Double.MAX_VALUE && n.priority() < 80).toList();
                    found.put(k, names);
                }
                return image;
            }));
        }
        try {
            for (var e : parts.entrySet()) {
                g.drawImage(e.getValue().get(), (int) ((long) e.getKey().x() * TILE - left), (int) ((long) e.getKey().y() * TILE - top), null);
                e.setValue(null); // 그린 그림은 바로 놓아준다.
            }
        } catch (InterruptedException e) {
            throw new InterruptedIOException();
        } catch (ExecutionException e) {
            throw new IOException("지도를 받지 못했습니다. 인터넷 연결을 확인하거나 다른 지도를 골라 주세요.", e.getCause());
        }
        labels.putAll(found);
        if (!unnamed) paintLabels(g, left, top, new ArrayList<>());
        g.dispose();
        return result;
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        Theme.smooth(g);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setColor(MapStyle.LAND);
        g.fillRect(0, 0, getWidth(), getHeight());

        double scale = Math.max(1, g.getTransform().getScaleX()); // 고해상도 화면에서도 선명하게
        if (scale != imageScale) {
            reset();
            imageScale = scale;
        }
        // 화면 왼쪽 위의 세계 픽셀 좌표
        long left = Math.round(centerX * worldSize() - getWidth() / 2.0);
        long top = Math.round(centerY * worldSize() - getHeight() / 2.0);

        paintTiles(g, left, top);
        paintTracks(g, left, top);
        List<Rectangle> occupied = new ArrayList<>();
        photoGroups = groupPhotos(left, top);
        for (PhotoGroup group : photoGroups) occupied.add(group.box); // 지명이 사진에 가리지 않게 자리를 비운다.
        paintMarkers(g, left, top, occupied);
        paintLabels(g, left, top, occupied);
        for (int i = photoGroups.size() - 1; i >= 0; i--) paintPhoto(g, photoGroups.get(i));
        paintHighlight(g, left, top);
        OfflineMap open = settings.base() == MapSource.MAPSFORGE ? offline : null;
        if (!failed.isEmpty() && settings.base() == MapSource.MAPSFORGE) {
            paintNotice(g, "지도나 테마 파일을 읽지 못했습니다. 파일이 옮겨지지 않았는지 확인하거나 다른 지도를 골라 주세요.");
        } else if (settings.base() == MapSource.MAPSFORGE && open == null) {
            paintNotice(g, "지도와 테마를 읽는 중…");
        } else if (open != null && !open.area.contains(centerX, centerY)) {
            paintNotice(g, settings.label() + " 지도에는 이 지역이 들어 있지 않습니다.");
        } else if (open != null && !images.keySet().containsAll(wanted)) {
            paintNotice(g, "지도를 그리는 중…");
        } else if (!failed.isEmpty()) {
            paintNotice(g, settings.base().label + " 지도를 불러오지 못했습니다. 인터넷 연결을 확인하거나 다른 지도를 골라 주세요.");
        } else if (overlayFailed) {
            paintNotice(g, "등산로나 등고선, 음영기복 일부를 불러오지 못했습니다.");
        } else if (placeEditor != null) {
            paintNotice(g, places.isEmpty() ? "다녀온 곳을 클릭하면 위치가 기록됩니다."
                    : "클릭해서 위치를 더 찍을 수 있습니다. 찍은 핀을 클릭하면 이름을 바꾸거나 삭제합니다.");
        }
        g.dispose();
    }

    private void paintTiles(Graphics2D g, long left, long top) {
        Set<TileKey> visible = visible(left, top);
        wanted = visible;
        failed.keySet().retainAll(visible);
        for (TileKey key : visible) {
            int x = (int) ((long) key.x() * TILE - left), y = (int) ((long) key.y() * TILE - top);
            BufferedImage image = images.get(key);
            if (image != null) {
                g.drawImage(image, x, y, TILE, TILE, null);
            } else {
                paintAncestor(g, key, x, y);
                request(key);
            }
        }
        int capacity = Math.max(40, visible.size() * 2);
        var oldest = images.keySet().iterator();
        while (images.size() > capacity && oldest.hasNext()) {
            oldest.next();
            oldest.remove();
        }
    }

    private Set<TileKey> visible(long left, long top) {
        int count = 1 << zoom;
        Set<TileKey> visible = new LinkedHashSet<>();
        for (long y = Math.max(0, Math.floorDiv(top, TILE)); y < count && y * TILE < top + getHeight(); y++) {
            for (long x = Math.max(0, Math.floorDiv(left, TILE)); x < count && x * TILE < left + getWidth(); x++) {
                visible.add(new TileKey(zoom, (int) x, (int) y));
            }
        }
        return visible;
    }

    /** 타일을 받는 동안 이미 있는 낮은 배율 그림을 늘려 보여 준다. */
    private void paintAncestor(Graphics2D g, TileKey key, int x, int y) {
        for (int up = 1; up <= 4 && up <= key.z(); up++) {
            BufferedImage image = images.get(key.ancestor(up));
            if (image == null) continue;
            int parts = 1 << up;
            double part = image.getWidth() / (double) parts;
            int sx = (int) ((key.x() & (parts - 1)) * part), sy = (int) ((key.y() & (parts - 1)) * part);
            g.drawImage(image, x, y, x + TILE, y + TILE, sx, sy, (int) (sx + part), (int) (sy + part), null);
            return;
        }
    }

    private void request(TileKey key) {
        Long failedAt = failed.get(key);
        if (failedAt != null && System.currentTimeMillis() - failedAt < RETRY_MS) {
            if (!retry.isRunning()) retry.start();
            return;
        }
        if (!pending.add(key)) return;
        double scale = imageScale;
        int id = generation;
        MapSettings chosen = settings;
        workers.execute(() -> {
            Rendered image = null;
            boolean error = false;
            if (id == generation && wanted.contains(key)) { // 그사이 화면 밖으로 나갔으면 받지 않는다.
                try {
                    image = render(key, chosen, scale);
                } catch (Exception e) {
                    error = true;
                }
            }
            Rendered result = image;
            boolean broken = error;
            SwingUtilities.invokeLater(() -> {
                if (id != generation) return; // 그사이 다른 지도로 바꿨다.
                pending.remove(key);
                if (broken) {
                    failed.put(key, System.currentTimeMillis());
                } else if (result != null) {
                    failed.remove(key);
                    images.put(key, result.image);
                    overlayFailed |= result.overlayFailed;
                }
                if (wanted.contains(key)) repaint();
            });
        });
    }

    private record Rendered(BufferedImage image, boolean overlayFailed) {}

    private Rendered render(TileKey key, MapSettings chosen, double scale) throws Exception {
        Rendered base = renderBase(key, chosen, scale);
        if (!chosen.trails() || key.z() < MapStyle.TRAIL_ZOOM - 1) return base;
        try {
            return new Rendered(withTrails(base.image, key), base.overlayFailed);
        } catch (IOException e) {
            return new Rendered(base.image, true); // 등산로를 받지 못해도 바탕지도는 보여 준다.
        }
    }

    /** 바탕지도 위에 등산로를 굵게 그린다. 자료가 있는 배율보다 한 단계 넓게 볼 때는 아래 배율의 타일 네 장을 쓴다. */
    private BufferedImage withTrails(BufferedImage image, TileKey key) throws IOException, InterruptedException {
        List<MapStyle.Layer> layers = new ArrayList<>();
        if (key.z() >= MapStyle.TRAIL_ZOOM) {
            layers.add(layer(MapSource.VERSATILES, key));
        } else {
            for (int i = 0; i < 4; i++) {
                AffineTransform toPixels = AffineTransform.getTranslateInstance(i % 2 * TILE / 2.0, i / 2 * TILE / 2.0);
                toPixels.scale(TILE / 2.0, TILE / 2.0);
                layers.add(new MapStyle.Layer(source.load(MapSource.VERSATILES,
                        new TileKey(key.z() + 1, key.x() * 2 + i % 2, key.y() * 2 + i / 2)), toPixels));
            }
        }
        Graphics2D g = image.createGraphics();
        Theme.smooth(g);
        g.scale(image.getWidth() / (double) TILE, image.getHeight() / (double) TILE);
        MapStyle.paintTrails(g, layers, key.z());
        g.dispose();
        return image;
    }

    private Rendered renderBase(TileKey key, MapSettings chosen, double scale) throws Exception {
        if (chosen.base() == MapSource.MAPSFORGE) {
            return new Rendered(offline(chosen.offline(), scale).render(key), false);
        }
        if (chosen.base().photo() && !unnamed) {
            try {
                source.load(MapSource.OPENFREEMAP, key.data(MapSource.OPENFREEMAP));
            } catch (IOException e) {
                // 지명이 없어도 위성사진은 보여 준다.
            }
        }
        if (chosen.base().raster()) return new Rendered(renderRaster(key, chosen.base(), scale), false);
        MapStyle.Layer base = layer(chosen.base(), key), hillshade = null, contours = null;
        boolean overlayFailed = false;
        try {
            if (chosen.hillshade()) hillshade = layer(MapSource.HILLSHADE, key);
            if (chosen.contours()) contours = layer(MapSource.CONTOURS, key);
        } catch (IOException e) {
            overlayFailed = true; // 겹치는 지도가 없어도 바탕 지도는 보여 준다.
        }
        int size = (int) Math.ceil(TILE * scale);
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        Theme.smooth(g);
        g.setColor(MapStyle.LAND);
        g.fillRect(0, 0, size, size);
        g.scale(size / (double) TILE, size / (double) TILE);
        MapStyle.paint(g, base, hillshade, contours, key.z());
        g.dispose();
        return new Rendered(image, overlayFailed);
    }

    private synchronized OfflineMap offline(OfflineMap.Choice choice, double scale) throws IOException {
        OfflineMap open = offline;
        if (open != null && open.choice.equals(choice) && open.scale == scale) return open;
        offline = null;
        if (open != null) open.close();
        return offline = new OfflineMap(choice, scale);
    }

    /** 화면 타일은 512픽셀이고 그림은 256픽셀이라, 한 단계 높은 배율의 그림 네 장을 붙인다. */
    private BufferedImage renderRaster(TileKey key, MapSource from, double scale) throws Exception {
        int size = (int) Math.ceil(TILE * scale);
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setColor(MapStyle.LAND);
        g.fillRect(0, 0, size, size);
        g.scale(size / (double) TILE, size / (double) TILE);
        try {
            if (key.z() < from.maxZoom) {
                int half = TILE / 2;
                for (int i = 0; i < 4; i++) {
                    int dx = i % 2, dy = i / 2;
                    TileKey part = new TileKey(key.z() + 1, key.x() * 2 + dx, key.y() * 2 + dy);
                    drawPart(g, from, part, dx * half, dy * half, half);
                }
            } else {
                int parts = 1 << (key.z() - from.maxZoom);
                g.drawImage(source.loadImage(from, key.data(from)), -(key.x() & (parts - 1)) * TILE,
                        -(key.y() & (parts - 1)) * TILE, TILE * parts, TILE * parts, null);
            }
        } finally {
            g.dispose();
        }
        return image;
    }

    /** 타일 한 장을 그린다. Esri처럼 곳에 따라 큰 배율의 사진이 없으면 넓게 찍은 사진에서 그 자리를 잘라 키운다. */
    private void drawPart(Graphics2D g, MapSource from, TileKey part, int x, int y, int size) throws IOException, InterruptedException {
        BufferedImage image = source.loadImage(from, part);
        int up = 0;
        while (image == null && from == MapSource.ESRI && up < part.z()) image = source.loadImage(from, part.ancestor(++up));
        if (image == null) return;
        int parts = 1 << up;
        Graphics2D clipped = (Graphics2D) g.create(x, y, size, size);
        clipped.drawImage(image, -(part.x() & (parts - 1)) * size, -(part.y() & (parts - 1)) * size, size * parts, size * parts, null);
        clipped.dispose();
    }

    private MapStyle.Layer layer(MapSource from, TileKey key) throws IOException, InterruptedException {
        TileKey data = key.data(from);
        int parts = 1 << (key.z() - data.z());
        AffineTransform toPixels = new AffineTransform();
        toPixels.translate(-(key.x() & (parts - 1)) * (double) TILE, -(key.y() & (parts - 1)) * (double) TILE);
        toPixels.scale(TILE * (double) parts, TILE * (double) parts);
        return new MapStyle.Layer(source.load(from, data), toPixels);
    }

    private void paintTracks(Graphics2D g, long left, long top) {
        if (shapeZoom != zoom) buildTrackShapes();
        Graphics2D t = (Graphics2D) g.create();
        t.translate(-left, -top);
        for (boolean halo : new boolean[] {true, false}) {
            t.setStroke(new BasicStroke(halo ? 8 : 4.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            for (int i = 0; i < trackShapes.size(); i++) {
                t.setColor(halo ? Color.WHITE : trackColor(i));
                t.draw(trackShapes.get(i));
            }
        }
        t.dispose();
    }

    /** 현재 배율에서 구분되지 않는 점을 빼고 궤적 모양을 만든다. */
    private void buildTrackShapes() {
        trackShapes.clear();
        shapeZoom = zoom;
        for (TrackPath track : tracks) {
            Path2D path = new Path2D.Double();
            for (List<double[]> segment : track.segments()) {
                double lastX = 0, lastY = 0;
                for (int i = 0; i < segment.size(); i++) {
                    double x = TileKey.worldX(segment.get(i)[1]) * worldSize();
                    double y = TileKey.worldY(segment.get(i)[0]) * worldSize();
                    if (i == 0) path.moveTo(x, y);
                    else if (i == segment.size() - 1 || Math.hypot(x - lastX, y - lastY) >= 1.5) path.lineTo(x, y);
                    else continue;
                    lastX = x;
                    lastY = y;
                }
            }
            trackShapes.add(path);
        }
    }

    private Point2D screen(double lat, double lon, long left, long top) {
        return new Point2D.Double(TileKey.worldX(lon) * worldSize() - left, TileKey.worldY(lat) * worldSize() - top);
    }

    private record Marker(Point2D at, String text, Color color, double radius) {
        Shape dot() {
            return new Ellipse2D.Double(at.getX() - radius, at.getY() - radius, radius * 2, radius * 2);
        }
    }

    private void paintMarkers(Graphics2D g, long left, long top, List<Rectangle> occupied) {
        List<Marker> markers = new ArrayList<>(); // 앞에 있을수록 먼저 이름을 적는다.
        for (TrackPath track : tracks) {
            if (track.name() != null) { // 여러 날의 경로가 섞여 있으면 도착점까지 찍지 않는다.
                double[] at = track.segments().get(0).get(0);
                markers.add(new Marker(screen(at[0], at[1], left, top), track.name(), START, 6));
                continue;
            }
            List<double[]> lastSegment = track.segments().get(track.segments().size() - 1);
            double[] first = track.segments().get(0).get(0), last = lastSegment.get(lastSegment.size() - 1);
            Point2D start = screen(first[0], first[1], left, top), end = screen(last[0], last[1], left, top);
            if (start.distance(end) < 24) {
                markers.add(new Marker(start, "출발·도착", START, 7));
            } else {
                markers.add(new Marker(start, "출발", START, 7));
                markers.add(new Marker(end, "도착", END, 7));
            }
        }
        for (TrackPath track : tracks) {
            for (TrackPath.Place w : track.waypoints()) {
                markers.add(new Marker(screen(w.lat(), w.lon(), left, top), w.name(), WAYPOINT, 5));
            }
            if (!track.waypoints().isEmpty()) continue;
            // 저장된 지점이 없는 기록은 거리로 위치를 알려 준다.
            for (Profile.Mark m : track.profile().kilometers()) {
                markers.add(new Marker(screen(m.at().lat(), m.at().lon(), left, top), m.name(), KILOMETER, 4));
            }
        }
        Rectangle view = new Rectangle(0, 0, getWidth(), getHeight());
        markers.removeIf(m -> !view.contains(m.at));
        // 이름이 다른 점을 가리지 않도록 점을 모두 찍은 다음 빈자리에 이름을 적는다.
        for (int i = markers.size() - 1; i >= 0; i--) {
            Marker m = markers.get(i);
            g.setColor(m.color);
            g.fill(m.dot());
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(2));
            g.draw(m.dot());
            occupied.add(m.dot().getBounds());
        }
        List<Marker> pins = new ArrayList<>();
        for (TrackPath.Place p : places) {
            Point2D tip = screen(p.lat(), p.lon(), left, top);
            if (!view.contains(tip)) continue;
            Theme.paintPin(g, tip.getX(), tip.getY(), PIN);
            occupied.add(pinBox(tip));
            pins.add(new Marker(new Point2D.Double(tip.getX(), tip.getY() - PIN * 2), p.name(), Theme.ACCENT, PIN));
        }
        for (Marker m : pins) paintName(g, m, occupied);
        for (Marker m : markers) paintName(g, m, occupied);
    }

    private static void paintName(Graphics2D g, Marker marker, List<Rectangle> occupied) {
        g.setFont(Theme.font(Font.BOLD, 13));
        FontMetrics m = g.getFontMetrics();
        int w = m.stringWidth(marker.text), h = m.getHeight(), gap = (int) marker.radius + 5;
        int x = (int) marker.at.getX(), y = (int) marker.at.getY();
        // 오른쪽, 왼쪽, 위, 아래 순서로 빈자리를 찾는다.
        Rectangle[] spots = {
            new Rectangle(x + gap, y - h / 2, w, h), new Rectangle(x - gap - w, y - h / 2, w, h),
            new Rectangle(x - w / 2, y - gap - h, w, h), new Rectangle(x - w / 2, y + gap, w, h)};
        for (Rectangle spot : spots) {
            if (occupied.stream().anyMatch(spot::intersects)) continue;
            outlined(g, marker.text, spot.x, spot.y + m.getAscent(), marker.color.darker());
            occupied.add(spot);
            return;
        }
    }

    /** 화면에서 겹치는 사진 묶음. 맨 앞 사진을 대표로 그린다. */
    private record PhotoGroup(Point2D at, Rectangle box, List<PhotoPin> pins) {}

    private List<PhotoGroup> groupPhotos(long left, long top) {
        List<PhotoGroup> groups = new ArrayList<>();
        Rectangle view = new Rectangle(0, 0, getWidth(), getHeight());
        for (PhotoPin pin : photos) {
            Point2D at = screen(pin.lat(), pin.lon(), left, top);
            Rectangle box = new Rectangle((int) at.getX() - PHOTO / 2, (int) at.getY() - PHOTO - 9, PHOTO, PHOTO);
            if (!view.intersects(box) && !view.contains(at)) continue;
            PhotoGroup near = groups.stream().filter(g -> g.box.intersects(box)).findFirst().orElse(null);
            if (near != null) near.pins.add(pin);
            else groups.add(new PhotoGroup(at, box, new ArrayList<>(List.of(pin))));
        }
        return groups;
    }

    /** 찍은 자리를 가리키는 액자에 사진과 촬영 시각을 그린다. */
    private void paintPhoto(Graphics2D g, PhotoGroup group) {
        Rectangle box = group.box;
        PhotoPin pin = group.pins.get(0);
        Path2D frame = new Path2D.Double();
        frame.append(box, false);
        frame.moveTo(box.getCenterX() - 7, box.getMaxY());
        frame.lineTo(group.at.getX(), group.at.getY());
        frame.lineTo(box.getCenterX() + 7, box.getMaxY());
        frame.closePath();
        g.setStroke(new BasicStroke(1.5f));
        g.setColor(KILOMETER);
        g.draw(frame);
        g.setColor(Color.WHITE);
        g.fill(frame);
        Rectangle inner = new Rectangle(box.x + 3, box.y + 3, box.width - 6, box.height - 6);
        BufferedImage image = photoImages.get(pin.file());
        g.setColor(Theme.LINE);
        g.fill(inner);
        if (image != null) PhotoStrip.paintCover(g, image, inner);
        if (pin.taken() != null) {
            String time = TIME.format(pin.taken());
            g.setFont(Theme.font(Font.BOLD, 11));
            g.setColor(new Color(0, 0, 0, 150));
            g.fillRect(inner.x, inner.y + inner.height - 15, inner.width, 15);
            g.setColor(Color.WHITE);
            g.drawString(time, (int) box.getCenterX() - g.getFontMetrics().stringWidth(time) / 2, inner.y + inner.height - 3);
        }
        if (group.pins.size() > 1) {
            String count = String.valueOf(group.pins.size());
            g.setFont(Theme.font(Font.BOLD, 12));
            int w = Math.max(20, g.getFontMetrics().stringWidth(count) + 10);
            int x = box.x + box.width - w + 7, y = box.y - 7;
            g.setColor(Theme.ACCENT);
            g.fillRoundRect(x, y, w, 20, 20, 20);
            g.setColor(Color.WHITE);
            g.drawRoundRect(x, y, w, 20, 20, 20);
            g.drawString(count, x + (w - g.getFontMetrics().stringWidth(count)) / 2 + 1, y + 15);
        }
    }

    private PhotoGroup photoAt(Point mouse) {
        return photoGroups.stream().filter(g -> g.box.contains(mouse)).findFirst().orElse(null);
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        PhotoGroup group = photoAt(e.getPoint());
        if (group == null) return null;
        String text = group.pins.size() > 1 ? "사진 " + group.pins.size() + "장 · 클릭하면 크게 봅니다" : "클릭하면 크게 봅니다";
        return group.pins.get(0).byTime() ? text + " · 촬영 시각으로 찾은 위치" : text;
    }

    void highlight(Profile.Sample sample) {
        if (highlighted == sample) return;
        highlighted = sample;
        repaint();
    }

    private void paintHighlight(Graphics2D g, long left, long top) {
        if (highlighted == null) return;
        Point2D at = screen(highlighted.lat(), highlighted.lon(), left, top);
        for (int radius : new int[] {10, 7, 3}) {
            g.setColor(radius == 7 ? END : Color.WHITE);
            g.fill(new Ellipse2D.Double(at.getX() - radius, at.getY() - radius, radius * 2, radius * 2));
        }
        if (highlighted.time() == null || !new Rectangle(0, 0, getWidth(), getHeight()).contains(at)) return;
        // 지점 위에 시각을 적는다. 화면 밖으로 나가면 안쪽으로 밀거나 아래에 적는다.
        String time = TIME.format(highlighted.time());
        Dimension size = Theme.bubbleSize(g, time);
        int gap = 14;
        int x = (int) Math.max(4, Math.min(getWidth() - size.width - 4, at.getX() - size.width / 2.0));
        int y = (int) at.getY() - gap - size.height;
        Theme.paintBubble(g, time, x, y < 4 ? (int) at.getY() + gap : y);
    }

    /** 마우스 가까이를 지나는 경로 위의 점. 없으면 null. */
    private Profile.Sample sampleAt(Point mouse) {
        double left = centerX * worldSize() - getWidth() / 2.0, top = centerY * worldSize() - getHeight() / 2.0;
        Profile.Sample best = null;
        double nearest = HOVER_RANGE;
        for (TrackPath track : tracks) {
            for (Profile.Sample s : track.profile().samples()) {
                double d = screen(s.lat(), s.lon(), Math.round(left), Math.round(top)).distance(mouse);
                if (d >= nearest) continue;
                nearest = d;
                best = s;
            }
        }
        return best;
    }

    static Color trackColor(int index) {
        return TRACK_COLORS[index % TRACK_COLORS.length];
    }

    private List<LabelKey> labelKeys(TileKey key) {
        List<LabelKey> keys = new ArrayList<>();
        if (!settings.base().raster()) keys.add(new LabelKey(settings.base(), key.data(settings.base())));
        if (settings.base().photo()) keys.add(new LabelKey(MapSource.OPENFREEMAP, key.data(MapSource.OPENFREEMAP)));
        if (settings.showsContours()) keys.add(new LabelKey(MapSource.CONTOURS, key.data(MapSource.CONTOURS)));
        return keys;
    }

    /** 받아 둔 타일의 지명. 아직 받지 않았으면 null. */
    private List<MapStyle.Label> readLabels(LabelKey key) {
        VectorTile tile = source.loaded(key.source, key.tile);
        if (tile == null) return null;
        return key.source == MapSource.CONTOURS ? MapStyle.contourLabels(tile, key.tile) : MapStyle.labels(tile, key.tile);
    }

    private void paintLabels(Graphics2D g, long left, long top, List<Rectangle> occupied) {
        Set<LabelKey> dataTiles = new LinkedHashSet<>();
        for (TileKey key : wanted) dataTiles.addAll(labelKeys(key));
        labels.keySet().retainAll(dataTiles);
        List<MapStyle.Label> candidates = new ArrayList<>();
        for (LabelKey key : dataTiles) {
            List<MapStyle.Label> tileLabels = labels.get(key);
            if (tileLabels == null) {
                tileLabels = readLabels(key);
                if (tileLabels == null) continue;
                labels.put(key, tileLabels);
            }
            for (MapStyle.Label label : tileLabels) if (zoom >= label.minZoom()) candidates.add(label);
        }
        candidates.sort(Comparator.comparingInt(MapStyle.Label::priority));

        Rectangle view = new Rectangle(0, 0, getWidth(), getHeight());
        Map<String, List<Point2D>> placed = new HashMap<>();
        for (MapStyle.Label label : candidates) {
            double x = label.x() * worldSize() - left, y = label.y() * worldSize() - top;
            if (!view.contains(x, y)) continue;
            g.setFont(Theme.font(label.fontStyle(), label.size()));
            FontMetrics m = g.getFontMetrics();
            int w = m.stringWidth(label.text());
            if (label.length() * worldSize() < w) continue; // 길보다 긴 이름은 생략
            double cos = Math.abs(Math.cos(label.angle())), sin = Math.abs(Math.sin(label.angle()));
            double bw = w * cos + m.getHeight() * sin, bh = w * sin + m.getHeight() * cos;
            double textY = label.peak() ? y + 13 : y;
            Rectangle box = new Rectangle((int) (x - bw / 2) - 3, (int) (textY - bh / 2) - 1, (int) bw + 6, (int) bh + 2);
            if (label.peak()) box.add(new Rectangle((int) x - 5, (int) y - 6, 10, 10));
            if (occupied.stream().anyMatch(box::intersects)) continue;
            Point2D at = new Point2D.Double(x, y);
            List<Point2D> same = placed.computeIfAbsent(label.text(), k -> new ArrayList<>());
            if (same.stream().anyMatch(p -> p.distance(at) < 300)) continue;
            same.add(at);
            occupied.add(box);

            if (label.peak()) {
                Path2D triangle = new Path2D.Double();
                triangle.moveTo(x, y - 6);
                triangle.lineTo(x + 5, y + 3);
                triangle.lineTo(x - 5, y + 3);
                triangle.closePath();
                g.setColor(label.color());
                g.fill(triangle);
            }
            Graphics2D t = (Graphics2D) g.create();
            t.translate(x, textY);
            t.rotate(label.angle());
            outlined(t, label.text(), -w / 2f, m.getAscent() - m.getHeight() / 2f, label.color());
            t.dispose();
        }
    }

    /** 지도 위에서도 읽히도록 흰 테두리를 두른 글자. */
    static void outlined(Graphics2D g, String text, float x, float y, Color color) {
        if (text.isEmpty()) return;
        Shape shape = new TextLayout(text, g.getFont(), g.getFontRenderContext())
                .getOutline(AffineTransform.getTranslateInstance(x, y));
        g.setStroke(new BasicStroke(3, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(255, 255, 255, 225));
        g.draw(shape);
        g.setColor(color);
        g.fill(shape);
    }

    private void paintNotice(Graphics2D g, String text) {
        g.setFont(Theme.font(Font.PLAIN, 13));
        FontMetrics m = g.getFontMetrics();
        int w = m.stringWidth(text) + 28, x = (getWidth() - w) / 2;
        g.setColor(new Color(0x25302B));
        g.fillRoundRect(x, 14, w, 32, 8, 8);
        g.setColor(Color.WHITE);
        g.drawString(text, x + 14, 14 + 21);
    }
}
