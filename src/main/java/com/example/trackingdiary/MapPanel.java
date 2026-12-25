package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Point;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;
import org.mapsforge.core.model.Tag;

/** 창 전체를 채우는 지도 화면. */
final class MapPanel extends JPanel {
    /** 지도에서 고친 위치와 경로를 보관한다. */
    interface Editor {
        /** 저장하지 못했으면 false. 좌표가 바뀌면 이은 경로도 지운다. */
        boolean savePlaces(List<TrackPath.Place> places);

        /** 위치를 이은 GPX를 저장하고 그릴 경로를 돌려준다. null을 넘기면 지우고 null을 돌려준다. */
        TrackPath saveRoute(String gpx) throws IOException;

        /** 고치고 있는 일지의 날짜. */
        LocalDate date();

        /** 이은 경로를 다른 곳에 GPX 파일로 복사한다. */
        void exportRoute(Path target) throws IOException;
    }

    private final MapView map;
    private final ProfilePanel profile = new ProfilePanel(this::highlight, this::keepGraph);
    private GraphSettings graph;
    private final Path graphFile;
    private final JButton graphButton;
    /** 그래프로 그릴 경로를 보고 있는지. */
    private boolean graphable;
    private final Path settingsFile;
    private final JButton mapButton;
    private final JPanel credits = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
    /** 지금 보는 지도. 기록을 보는 지도와 위치를 찍는 지도는 따로 기억한다. */
    private MapSettings settings;
    private MapSettings viewing, placing;
    private final Path placesFile;
    private final JLabel title = new JLabel();
    /** {@link #themesOf} 지도 가까이에서 찾은 테마. */
    private List<ThemeFile> themes = List.of();
    private Path themesOf;
    private List<TrackPath.Place> places = List.of();
    /** 위치를 고칠 수 있을 때만 있다. */
    private Editor editor;
    private String heading = "";
    private List<TrackPath> tracks = List.of();
    /** 위치를 이은 경로. 없으면 null. */
    private TrackPath route;
    private final JButton routeButton;
    private boolean routing;
    /** 방금 찍은 위치의 이름을 묻고 있는지. */
    private boolean naming;
    /** 찍은 곳에서 이름을 찾을 거리(m)와, 이름을 기다릴 시간. */
    private static final double MIN_NAME_RANGE_M = 60, MAX_NAME_RANGE_M = 300;
    private static final int NAME_WAIT_MS = 3000;
    private final TileSource tiles;

    /** 한 달의 경로를 볼 때 지도 왼쪽 위에 띄우는 합계. */
    private final JPanel sums = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 10));
    /** 한 달의 경로를 볼 때 앞뒤 달로 옮기는 버튼. */
    private final JPanel months = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    private final JToggleButton sumButton = new JToggleButton("합계", true);

    private final MeView me;

    /** @param folder 지도 설정과 받은 타일을 둘 폴더
     *  @param me     왼쪽 위에 보여 줄 프로필
     *  @param month   한 달의 경로를 볼 때 연도와 달을 고르는 버튼
     *  @param onMonth 한 달의 경로를 보다가 옮길 때 부른다. 이전 달은 -1, 다음 달은 1 */
    MapPanel(Path folder, MeView me, Runnable onBack, MonthButton month, IntConsumer onMonth, BiConsumer<List<Path>, Integer> onOpenPhoto) {
        super(new BorderLayout());
        this.me = me;
        settingsFile = folder.resolve("map.properties");
        placesFile = folder.resolve("map-places.properties");
        graphFile = folder.resolve("map-graph.properties");
        graph = GraphSettings.load(graphFile);
        profile.setSettings(graph);
        settings = viewing = MapSettings.load(settingsFile);
        placing = MapSettings.load(placesFile, MapSettings.PLACES);
        tiles = new TileSource(folder.resolve("map-cache"));
        map = new MapView(tiles, settings, this::highlight, onOpenPhoto);
        mapButton = button("", "볼 지도 고르기", () -> {});
        mapButton.addActionListener(e -> showMenu(mapButton));
        routeButton = button("", "찍은 위치를 순서대로 길을 따라 잇습니다. 좌표가 BRouter 서버(brouter.de)로 전송됩니다", () -> {});
        routeButton.addActionListener(e -> showRouteMenu());
        graphButton = button("그래프 ▼", "고도와 속도 그래프를 끄거나 켜고 높이를 바꿉니다", () -> {});
        graphButton.addActionListener(e -> showGraphMenu());
        sumButton.setFont(Theme.font(Font.PLAIN, 13));
        sumButton.setFocusable(false);
        sumButton.setToolTipText("이 달과 이 해의 거리와 시간 표를 보이거나 감춥니다");
        sumButton.addActionListener(e -> sums.setVisible(sumButton.isSelected()));
        sums.setOpaque(false);
        title.putClientProperty("html.disable", true);
        title.setFont(Theme.font(Font.BOLD, 15));
        title.setForeground(Theme.TEXT);

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 0));
        left.setOpaque(false);
        left.add(me);
        left.add(button("← 달력", "달력으로 돌아가기 (Esc)", onBack));
        months.setOpaque(false);
        months.add(button("◀", "이전 달 (Page Up)", () -> onMonth.accept(-1)));
        months.add(month);
        months.add(button("▶", "다음 달 (Page Down)", () -> onMonth.accept(1)));
        left.add(months);
        left.add(title);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.setOpaque(false);
        right.add(routeButton);
        right.add(sumButton);
        right.add(mapButton);
        right.add(graphButton);
        right.add(button("전체 경로", "경로 전체가 보이게 맞추기", map::fit));
        right.add(button("+", "확대", () -> map.zoomBy(1)));
        right.add(button("-", "축소", () -> map.zoomBy(-1)));

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(Theme.BACKGROUND);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.LINE),
                BorderFactory.createEmptyBorder(9, 0, 9, 6)));
        header.add(left, BorderLayout.CENTER);
        header.add(right, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        map.setLayout(new BorderLayout());
        credits.setOpaque(false);
        map.add(credits, BorderLayout.SOUTH);
        map.add(sums, BorderLayout.NORTH);
        showSource();
        add(map, BorderLayout.CENTER);
        add(profile, BorderLayout.SOUTH);

        bind("ESCAPE", onBack);
        bind("LEFT", () -> map.moveBy(-120, 0));
        bind("RIGHT", () -> map.moveBy(120, 0));
        bind("UP", () -> map.moveBy(0, -120));
        bind("DOWN", () -> map.moveBy(0, 120));
        for (String key : List.of("typed +", "typed =")) bind(key, () -> map.zoomBy(1));
        bind("PAGE_UP", () -> {
            if (months.isVisible()) onMonth.accept(-1);
        });
        bind("PAGE_DOWN", () -> {
            if (months.isVisible()) onMonth.accept(1);
        });
        bind("typed -", () -> map.zoomBy(-1));
    }

    /** @param route 위치를 이은 경로. 없으면 null
     *  @param editor 위치를 찍고 고친 결과를 보관할 곳. null이면 보기만 한다. */
    void open(String heading, List<TrackPath> tracks, TrackPath route, List<PhotoPin> photos,
              List<TrackPath.Place> places, Editor editor) {
        showSums(null);
        this.heading = heading;
        this.tracks = tracks;
        this.route = route;
        this.places = places;
        this.editor = editor;
        if (placing.offline() == null) placing = new MapSettings(placing.base(), placing.contours(), placing.hillshade(), viewing.offline(), placing.trails());
        use(editor == null ? viewing : placing);
        routing = false;
        updateHeader();
        List<TrackPath> all = allTracks();
        showGraph(all.stream().anyMatch(t -> t.name() == null)); // 여러 날의 경로는 한 그래프로 잇지 않는다.
        validate(); // 그래프가 차지할 자리를 정한 다음 지도 배율을 맞춘다.
        map.setPhotos(photos);
        map.setPlaces(places, editor == null ? null : new MapView.PlaceEditor() {
            @Override
            public void add(double lat, double lon) {
                addPlace(lat, lon);
            }

            @Override
            public void edit(int index, Point at) {
                showPlaceMenu(index, at);
            }
        });
        map.setTracks(all);
        profile.setTracks(all);
        showPlaceNames();
        highlightStart(all);
        map.requestFocusInWindow();
    }

    /** 다른 지도를 여는 동안 제목 자리에 알린다. */
    void announce(String text) {
        title.setText(text);
    }

    /** 지금 연 한 달 지도에 합계 표와 달을 옮기는 버튼을 띄운다. null이면 없앤다. */
    void showSums(SumTable table) {
        months.setVisible(table != null);
        sums.removeAll();
        if (table != null) sums.add(table);
        sums.setVisible(table != null && sumButton.isSelected());
        sumButton.setVisible(table != null);
        map.revalidate();
        map.repaint();
    }

    TileSource tiles() {
        return tiles;
    }

    /** 기록을 보는 지도. */
    MapSettings settings() {
        return viewing;
    }

    private List<TrackPath> allTracks() {
        List<TrackPath> all = new ArrayList<>(tracks);
        if (route != null) all.add(route);
        return all;
    }

    void showMe(Me next) {
        me.show(next);
    }

    private void updateHeader() {
        String text = heading;
        if (route != null && !route.profile().samples().isEmpty()) {
            var samples = route.profile().samples();
            text += "   이은 경로 " + DiaryWriter.distance(samples.get(samples.size() - 1).meters());
        }
        title.setText(text);
        routeButton.setVisible(editor != null);
        routeButton.setEnabled(!routing && places.size() > 1);
        routeButton.setText(routing ? "길을 찾는 중…" : "경로 만들기 ▼");
    }

    /** 보던 자리를 그대로 두고 이은 경로만 바꾼다. */
    private void showRoute(TrackPath next) {
        route = next;
        updateHeader();
        List<TrackPath> all = allTracks();
        map.replaceTracks(all);
        profile.setTracks(all);
        showPlaceNames();
        highlightStart(all);
        showGraph(!all.isEmpty());
        revalidate();
    }

    private void showGraph(boolean possible) {
        graphable = possible;
        profile.setVisible(graphable && graph.visible());
        graphButton.setVisible(graphable);
    }

    private void showGraphMenu() {
        JPopupMenu menu = new JPopupMenu();
        addItem(menu, new JCheckBoxMenuItem("고도 그래프", graph.elevation()), () -> changeGraph(graph.withElevation(!graph.elevation())));
        addItem(menu, new JCheckBoxMenuItem("속도 그래프", graph.speed()), () -> changeGraph(graph.withSpeed(!graph.speed())));
        menu.addSeparator();
        JMenuItem higher = new JMenuItem("높이기"), lower = new JMenuItem("낮추기"), reset = new JMenuItem("처음 높이로");
        higher.setEnabled(graph.visible() && graph.scale() < GraphSettings.MAX);
        lower.setEnabled(graph.visible() && graph.scale() > GraphSettings.MIN);
        reset.setEnabled(graph.visible() && graph.scale() != 1);
        addItem(menu, higher, () -> resizeGraph(60));
        addItem(menu, lower, () -> resizeGraph(-60));
        addItem(menu, reset, () -> changeGraph(graph.withScale(1)));
        menu.show(graphButton, graphButton.getWidth() - menu.getPreferredSize().width, graphButton.getHeight() + 2);
    }

    private void resizeGraph(int by) {
        profile.resizeTo(profile.getHeight() + by);
        keepGraph(profile.settings());
    }

    private void changeGraph(GraphSettings next) {
        profile.setSettings(next);
        keepGraph(next);
        showGraph(graphable);
        revalidate();
    }

    /** 바꾼 그래프 모양을 다음에도 쓰게 저장한다. */
    private void keepGraph(GraphSettings next) {
        graph = next;
        try {
            graph.save(graphFile);
        } catch (IOException e) {
            // 저장하지 못해도 이번에는 바꾼 대로 본다.
        }
    }

    private void showRouteMenu() {
        JPopupMenu menu = new JPopupMenu();
        for (Router.Way way : Router.Way.values()) addItem(menu, new JMenuItem(way.label), () -> makeRoute(way));
        if (route != null) {
            menu.addSeparator();
            addItem(menu, new JMenuItem("GPX 파일로 저장…"), this::exportRoute);
            addItem(menu, new JMenuItem("이은 경로 지우기"), () -> saveRoute(null));
        }
        menu.show(routeButton, 0, routeButton.getHeight() + 2);
    }

    private void makeRoute(Router.Way way) {
        Editor asked = editor;
        List<TrackPath.Place> points = places;
        routing = true;
        updateHeader();
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return Landmarks.add(Router.request(points, way, asked.date()), points, tiles);
            }

            @Override
            protected void done() {
                if (editor != asked) return; // 그사이 다른 지도를 열었다.
                routing = false;
                updateHeader();
                if (!points.equals(places)) return; // 기다리는 동안 위치를 고쳤다.
                try {
                    saveRoute(get());
                } catch (InterruptedException | ExecutionException e) {
                    showError("경로를 만들지 못했습니다.\n" + e.getCause().getMessage());
                }
            }
        }.execute();
    }

    private void exportRoute() {
        String name = editor.date() + " " + places.get(0).name() + "~" + places.get(places.size() - 1).name();
        JFileChooser chooser = new FolderChooser(settingsFile.getParent(), "gpx-save");
        chooser.setDialogTitle("GPX 파일로 저장");
        chooser.setFileFilter(new FileNameExtensionFilter("GPX 파일 (*.gpx)", "gpx"));
        chooser.setSelectedFile(new File(name.replaceAll("[\\\\/:*?\"<>|]", "_") + ".gpx"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path target = chooser.getSelectedFile().toPath();
        if (!target.toString().toLowerCase(Locale.ROOT).endsWith(".gpx")) target = Path.of(target + ".gpx");
        if (Files.exists(target) && JOptionPane.showConfirmDialog(this, target.getFileName() + " 파일이 이미 있습니다. 바꿀까요?",
                "GPX 파일로 저장", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        try {
            editor.exportRoute(target);
        } catch (IOException e) {
            showError("파일을 저장하지 못했습니다.\n" + e.getMessage());
        }
    }

    private void saveRoute(String gpx) {
        try {
            showRoute(editor.saveRoute(gpx));
        } catch (IOException e) {
            showError("경로를 저장하지 못했습니다.\n" + e.getMessage());
        }
    }

    private void addPlace(double lat, double lon) {
        if (naming) return;
        naming = true;
        Editor asked = editor;
        // 넓게 보고 찍으면 어긋나기 쉬워 조금 더 멀리까지 찾는다.
        double range = Math.min(MAX_NAME_RANGE_M, Math.max(MIN_NAME_RANGE_M, map.meters(14, lat)));
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return Landmarks.nearby(lat, lon, range, tiles);
            }

            @Override
            protected void done() {
                finish(this);
            }

            /** 지도 자료가 늦으면 이름 없이 묻는다. */
            private final Timer limit = new Timer(NAME_WAIT_MS, e -> finish(null));
            private boolean finished;

            {
                limit.setRepeats(false);
                limit.start();
            }

            private void finish(SwingWorker<String, Void> found) {
                if (finished) return;
                finished = true;
                limit.stop();
                String name = "";
                try {
                    if (found != null) name = found.get();
                } catch (InterruptedException | ExecutionException e) {
                    // 인터넷이 안 되면 직접 적는다.
                }
                try {
                    if (editor == asked && isShowing()) namePlace(lat, lon, name);
                } finally {
                    naming = false;
                }
            }
        }.execute();
    }

    private void namePlace(double lat, double lon, String near) {
        String name = askName(near.isEmpty() ? "이 위치의 이름을 적어 주세요."
                : "근처에 있는 곳의 이름입니다. 맞으면 Enter를 누르고, 다르면 고쳐 적어 주세요.", near);
        if (name == null) return;
        List<TrackPath.Place> next = new ArrayList<>(places);
        next.add(new TrackPath.Place(name.isEmpty() ? "위치 " + (places.size() + 1) : name, lat, lon));
        changePlaces(next);
    }

    private void showPlaceMenu(int index, Point at) {
        TrackPath.Place place = places.get(index);
        JPopupMenu menu = new JPopupMenu();
        addItem(menu, new JMenuItem("이름 바꾸기…"), () -> {
            String name = askName("새 이름을 적어 주세요.", place.name());
            if (name == null || name.isEmpty()) return;
            List<TrackPath.Place> next = new ArrayList<>(places);
            next.set(index, new TrackPath.Place(name, place.lat(), place.lon()));
            changePlaces(next);
        });
        addItem(menu, new JMenuItem("위치 삭제"), () -> {
            List<TrackPath.Place> next = new ArrayList<>(places);
            next.remove(index);
            changePlaces(next);
        });
        menu.show(map, at.x, at.y);
    }

    /** 앞뒤 빈칸을 뺀 이름. 취소하면 null. */
    private String askName(String message, String current) {
        JTextField input = new JTextField(current, 24);
        input.setFont(Theme.font(Font.PLAIN, 13));
        // 창이 뜨면 바로 적을 수 있게 하고, 채워 둔 이름은 골라 두어 적으면 바뀌게 한다.
        input.addHierarchyListener(e -> {
            if (input.isShowing()) SwingUtilities.invokeLater(() -> {
                input.requestFocusInWindow();
                input.selectAll();
            });
        });
        int answer = JOptionPane.showConfirmDialog(this, new Object[] {message, input}, "위치",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        return answer == JOptionPane.OK_OPTION ? input.getText().strip() : null;
    }

    private void changePlaces(List<TrackPath.Place> next) {
        List<TrackPath.Place> saved = List.copyOf(next);
        if (!editor.savePlaces(saved)) return;
        boolean moved = !coordinates(saved).equals(coordinates(places));
        places = saved;
        map.updatePlaces(saved);
        showPlaceNames();
        if (moved && route != null) showRoute(null);
        else updateHeader();
    }

    private static List<List<Double>> coordinates(List<TrackPath.Place> places) {
        return places.stream().map(p -> List.of(p.lat(), p.lon())).toList();
    }

    void removePhoto(Path file) {
        map.removePhoto(file);
    }

    /** 찍은 위치의 이름을 고도 그래프에도 적는다. */
    private void showPlaceNames() {
        profile.setPlaces(places, route == null ? -1 : tracks.size());
    }

    /** 처음에는 커서를 출발점에 둔다. */
    private void highlightStart(List<TrackPath> all) {
        all.stream().flatMap(t -> t.profile().samples().stream()).findFirst().ifPresent(this::highlight);
    }

    /** 지도와 그래프에 같은 지점을 표시한다. 마우스가 벗어나도 마지막 지점에 커서를 남긴다. */
    private void highlight(Profile.Sample sample) {
        if (sample == null) return;
        map.highlight(sample);
        profile.highlight(sample);
    }

    private void bind(String key, Runnable action) {
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(key), key);
        getActionMap().put(key, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    private static JButton button(String text, String tooltip, Runnable action) {
        JButton button = new JButton(text);
        button.setFont(Theme.font(Font.PLAIN, 13));
        button.setToolTipText(tooltip);
        button.addActionListener(e -> action.run());
        return button;
    }

    /** 어떤 지도를 볼지 고르는 메뉴. */
    private void showMenu(JButton anchor) {
        JPopupMenu menu = new JPopupMenu();
        ButtonGroup group = new ButtonGroup();
        List<MapSource> sources = new ArrayList<>(MapSource.BASES);
        if (editor != null) sources.add(0, MapSource.OSM_STANDARD);
        for (MapSource source : sources) {
            JMenuItem item = new JRadioButtonMenuItem(source.label + " — " + source.description, source == settings.base());
            group.add(item);
            addItem(menu, item, () -> change(settings.withBase(source)));
        }
        OfflineMap.Choice offline = settings.offline();
        if (offline != null) {
            JMenuItem item = new JRadioButtonMenuItem("Mapsforge — " + offline.name(), settings.base() == MapSource.MAPSFORGE);
            group.add(item);
            addItem(menu, item, () -> change(settings.withBase(MapSource.MAPSFORGE)));
        }
        menu.addSeparator();
        addItem(menu, new JMenuItem("Mapsforge 지도 파일(.map) 열기…"), this::chooseMapFile);
        if (settings.base() == MapSource.MAPSFORGE) addThemeMenus(menu, offline);
        menu.addSeparator();
        if (editor != null) {
            JMenuItem trails = new JCheckBoxMenuItem("등산로 강조 (산 하나가 보일 만큼 확대하면 나옴)", settings.trails());
            addItem(menu, trails, () -> change(settings.withTrails(!settings.trails())));
        }
        JMenuItem contours = new JCheckBoxMenuItem("등고선 겹치기", settings.showsContours());
        JMenuItem hillshade = new JCheckBoxMenuItem("음영기복 겹치기", settings.showsHillshade());
        contours.setEnabled(!settings.base().raster());
        hillshade.setEnabled(!settings.base().raster());
        addItem(menu, contours,
                () -> change(settings.withOverlays(!settings.contours(), settings.hillshade())));
        addItem(menu, hillshade,
                () -> change(settings.withOverlays(settings.contours(), !settings.hillshade())));
        menu.show(anchor, anchor.getWidth() - menu.getPreferredSize().width, anchor.getHeight() + 2);
    }

    private void addThemeMenus(JPopupMenu menu, OfflineMap.Choice offline) {
        JMenu themes = new JMenu("테마");
        ButtonGroup group = new ButtonGroup();
        List<ThemeFile> choices = new ArrayList<>(themesNear(offline.map()));
        ThemeFile current = choices.stream().filter(t -> t.file().equals(offline.theme())).findFirst().orElse(null);
        if (current == null && offline.theme() != null) {
            try {
                current = ThemeFile.read(offline.theme());
                choices.add(current);
            } catch (IOException e) {
                // 파일이 없어졌으면 지도 위에 알림이 나온다.
            }
        }
        for (ThemeFile theme : choices) {
            JMenuItem item = new JRadioButtonMenuItem(theme.name(), theme == current);
            group.add(item);
            addItem(themes, item, () -> change(settings.withOffline(
                    new OfflineMap.Choice(offline.map(), theme.file(), theme.defaultStyle()))));
        }
        JMenuItem builtIn = new JRadioButtonMenuItem("내장 기본 테마", offline.theme() == null);
        group.add(builtIn);
        addItem(themes, builtIn, () -> change(settings.withOffline(new OfflineMap.Choice(offline.map(), null, null))));
        themes.addSeparator();
        addItem(themes, new JMenuItem("다른 테마 파일(.xml) 고르기…"), () -> chooseTheme(offline.map()));
        themes.setFont(Theme.font(Font.PLAIN, 13));
        menu.add(themes);

        if (current == null || current.styles().isEmpty()) return;
        JMenu styles = new JMenu("테마 스타일");
        styles.setFont(Theme.font(Font.PLAIN, 13));
        ButtonGroup styleGroup = new ButtonGroup();
        Path file = current.file();
        current.styles().forEach((id, name) -> {
            JMenuItem item = new JRadioButtonMenuItem(name, id.equals(offline.style()));
            styleGroup.add(item);
            addItem(styles, item, () -> change(settings.withOffline(new OfflineMap.Choice(offline.map(), file, id))));
        });
        menu.add(styles);
    }

    /** 메뉴를 열 때마다 폴더를 뒤지지 않도록 지도별로 한 번만 찾는다. */
    private List<ThemeFile> themesNear(Path mapFile) {
        if (!mapFile.equals(themesOf)) {
            themes = ThemeFile.near(mapFile);
            themesOf = mapFile;
        }
        return themes;
    }

    private Path chooseFile(String heading, String description, String extension, Path near) {
        JFileChooser chooser = new JFileChooser(near == null ? null : near.getParent().toFile());
        chooser.setDialogTitle(heading);
        chooser.setFileFilter(new FileNameExtensionFilter(description, extension));
        return chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION ? chooser.getSelectedFile().toPath() : null;
    }

    private void chooseMapFile() {
        OfflineMap.Choice old = settings.offline();
        Path file = chooseFile("Mapsforge 지도 선택", "Mapsforge 지도 (*.map)", "map", old == null ? null : old.map());
        if (file == null) return;
        mapButton.setEnabled(false);
        mapButton.setText("지도에 맞는 테마를 찾는 중…");
        new SwingWorker<OfflineMap.Choice, Void>() {
            private List<ThemeFile> found;

            @Override
            protected OfflineMap.Choice doInBackground() throws IOException {
                List<Tag> tags = OfflineMap.tags(file);
                found = ThemeFile.near(file);
                return match(file, tags, found, old);
            }

            @Override
            protected void done() {
                mapButton.setEnabled(true);
                try {
                    OfflineMap.Choice choice = get();
                    themes = found;
                    themesOf = file;
                    change(settings.withOffline(choice));
                } catch (InterruptedException | ExecutionException e) {
                    showSource();
                    showError("지도를 열지 못했습니다.\n" + e.getCause().getMessage());
                }
            }
        }.execute();
    }

    /** 지도 가까이에서 찾은 테마, 전에 쓰던 테마, 내장 테마 순서로 고른다. */
    static OfflineMap.Choice match(Path map, List<Tag> tags, List<ThemeFile> found, OfflineMap.Choice old) {
        ThemeFile best = ThemeFile.best(found, tags);
        if (best != null) return new OfflineMap.Choice(map, best.file(), best.defaultStyle());
        if (old != null && old.theme() != null && Files.isReadable(old.theme())) {
            return new OfflineMap.Choice(map, old.theme(), old.style());
        }
        return new OfflineMap.Choice(map, null, null);
    }

    private void chooseTheme(Path mapFile) {
        Path near = settings.offline().theme() == null ? mapFile : settings.offline().theme();
        Path file = chooseFile("Mapsforge 테마 선택", "Mapsforge 테마 (*.xml)", "xml", near);
        if (file == null) return;
        try {
            change(settings.withOffline(new OfflineMap.Choice(mapFile, file, ThemeFile.read(file).defaultStyle())));
        } catch (IOException e) {
            showError(e.getMessage());
        }
    }

    private static void addItem(JComponent menu, JMenuItem item, Runnable action) {
        item.setFont(Theme.font(Font.PLAIN, 13));
        item.addActionListener(e -> action.run());
        menu.add(item);
    }

    private void showError(String message) {
        JOptionPane.showMessageDialog(this, message, "지도", JOptionPane.WARNING_MESSAGE);
    }

    private void change(MapSettings next) {
        if (editor == null) viewing = next;
        else placing = next;
        use(next);
        try {
            next.save(editor == null ? settingsFile : placesFile);
        } catch (IOException e) {
            // 저장하지 못하면 다음 실행 때 이전 지도로 열릴 뿐이다.
        }
    }

    private void use(MapSettings next) {
        if (next.equals(settings)) return;
        settings = next;
        map.setSettings(next);
        showSource();
    }

    /** 버튼 이름과 이용 조건에 따른 출처 표시를 고른 지도에 맞춘다. */
    private void showSource() {
        mapButton.setText("지도: " + settings.label() + " ▼");
        credits.removeAll();
        List<MapSource.Credit> all = new ArrayList<>(settings.base().credits);
        if (settings.trails()) all.addAll(MapSource.VERSATILES.credits);
        if (settings.showsContours()) all.addAll(MapSource.CONTOURS.credits);
        if (settings.showsHillshade()) all.addAll(MapSource.HILLSHADE.credits);
        for (MapSource.Credit credit : new java.util.LinkedHashSet<>(all)) credits.add(link(credit));
        credits.revalidate();
        credits.repaint();
    }

    private static JLabel link(MapSource.Credit credit) {
        JLabel label = new JLabel(credit.text());
        label.setFont(Theme.font(Font.PLAIN, 11));
        label.setForeground(Theme.TEXT);
        label.setOpaque(true);
        label.setBackground(Color.WHITE);
        label.setBorder(BorderFactory.createEmptyBorder(2, 5, 3, 5));
        label.setToolTipText(credit.url());
        label.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        label.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                try {
                    Desktop.getDesktop().browse(URI.create(credit.url()));
                } catch (Exception ex) {
                    // 브라우저를 열 수 없으면 표시만 남긴다.
                }
            }
        });
        return label;
    }
}
