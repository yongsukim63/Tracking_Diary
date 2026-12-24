package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.stream.Stream;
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
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingWorker;
import javax.swing.filechooser.FileNameExtensionFilter;
import org.mapsforge.core.model.Tag;

/** 창 전체를 채우는 지도 화면. */
final class MapPanel extends JPanel {
    private final MapView map;
    private final ProfilePanel profile = new ProfilePanel(this::highlight);
    private final Path settingsFile;
    private final JButton mapButton;
    private final JPanel credits = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
    private final WebMap webMap;
    private MapSettings settings;
    private List<TrackPath> tracks = List.of();
    private final JLabel title = new JLabel();
    /** {@link #themesOf} 지도 가까이에서 찾은 테마. */
    private List<ThemeFile> themes = List.of();
    private Path themesOf;

    /** @param folder 지도 설정과 받은 타일을 둘 폴더 */
    MapPanel(Path folder, Runnable onBack) {
        super(new BorderLayout());
        settingsFile = folder.resolve("map.properties");
        webMap = new WebMap(folder.resolve("api-keys.properties"));
        settings = MapSettings.load(settingsFile);
        map = new MapView(new TileSource(folder.resolve("map-cache")), settings, this::highlight);
        mapButton = button("", "볼 지도 고르기", () -> {});
        mapButton.addActionListener(e -> showMenu(mapButton));
        title.putClientProperty("html.disable", true);
        title.setFont(Theme.font(Font.BOLD, 15));
        title.setForeground(Theme.TEXT);

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 0));
        left.setOpaque(false);
        left.add(button("← 달력", "달력으로 돌아가기 (Esc)", onBack));
        left.add(title);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.setOpaque(false);
        right.add(mapButton);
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
        showSource();
        add(map, BorderLayout.CENTER);
        add(profile, BorderLayout.SOUTH);

        bind("ESCAPE", onBack);
        bind("LEFT", () -> map.moveBy(-120, 0));
        bind("RIGHT", () -> map.moveBy(120, 0));
        bind("UP", () -> map.moveBy(0, -120));
        bind("DOWN", () -> map.moveBy(0, 120));
        for (String key : List.of("typed +", "typed =")) bind(key, () -> map.zoomBy(1));
        bind("typed -", () -> map.zoomBy(-1));
    }

    void open(String heading, List<TrackPath> tracks) {
        title.setText(heading);
        this.tracks = tracks;
        map.setTracks(tracks);
        profile.setTracks(tracks);
        map.requestFocusInWindow();
    }

    /** 지도와 그래프에 같은 지점을 표시한다. */
    private void highlight(Profile.Sample sample) {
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
        for (MapSource source : MapSource.BASES) {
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
        JMenuItem contours = new JCheckBoxMenuItem("등고선 겹치기", settings.showsContours());
        JMenuItem hillshade = new JCheckBoxMenuItem("음영기복 겹치기", settings.showsHillshade());
        contours.setEnabled(!settings.base().raster());
        hillshade.setEnabled(!settings.base().raster());
        addItem(menu, contours,
                () -> change(settings.withOverlays(!settings.contours(), settings.hillshade())));
        addItem(menu, hillshade,
                () -> change(settings.withOverlays(settings.contours(), !settings.hillshade())));
        menu.addSeparator();
        for (WebMap.Provider provider : WebMap.Provider.values()) {
            addItem(menu, new JMenuItem(provider.label + " — 브라우저에서 열기 (API 키 필요)"), () -> openInBrowser(provider));
        }
        addItem(menu, new JMenuItem("네이버·카카오 API 키 설정…"), this::editKeys);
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

    private void openInBrowser(WebMap.Provider provider) {
        if (webMap.key(provider).isEmpty()) {
            editKeys();
            if (webMap.key(provider).isEmpty()) return;
        }
        try {
            Desktop.getDesktop().browse(webMap.prepare(provider, title.getText(), tracks));
        } catch (IOException | UnsupportedOperationException e) {
            showError(provider.label + "를 열지 못했습니다.\n" + e.getMessage());
        }
    }

    private void editKeys() {
        JTextField naver = new JTextField(webMap.key(WebMap.Provider.NAVER), 36);
        JTextField kakao = new JTextField(webMap.key(WebMap.Provider.KAKAO), 36);
        Object[] form = {
            "네이버 지도 Client ID (console.ncloud.com > Maps > Application 등록)",
            "Dynamic Map을 선택하고 Web 서비스 URL에 http://localhost 를 등록하세요.",
            naver,
            " ",
            "카카오맵 JavaScript 키 (developers.kakao.com > 앱 > 플랫폼 키)",
            "카카오맵 사용 설정을 켜고 JavaScript SDK 도메인에 " + WebMap.ORIGIN + " 을 등록하세요.",
            kakao};
        while (JOptionPane.showConfirmDialog(this, form, "네이버·카카오 API 키", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            String naverKey = naver.getText().strip(), kakaoKey = kakao.getText().strip();
            if (Stream.of(naverKey, kakaoKey).anyMatch(k -> !k.isEmpty() && !WebMap.isValidKey(k))) {
                showError("키에는 영문자, 숫자, -, _ 만 쓸 수 있습니다. 복사한 값을 확인해 주세요.");
                continue;
            }
            try {
                webMap.saveKeys(Map.of(WebMap.Provider.NAVER, naverKey, WebMap.Provider.KAKAO, kakaoKey));
            } catch (IOException e) {
                showError("키를 저장하지 못했습니다. 이번 실행 동안에만 사용합니다.\n" + e.getMessage());
            }
            return;
        }
    }

    private void showError(String message) {
        JOptionPane.showMessageDialog(this, message, "지도", JOptionPane.WARNING_MESSAGE);
    }

    private void change(MapSettings next) {
        settings = next;
        map.setSettings(next);
        showSource();
        try {
            next.save(settingsFile);
        } catch (IOException e) {
            // 저장하지 못하면 다음 실행 때 이전 지도로 열릴 뿐이다.
        }
    }

    /** 버튼 이름과 이용 조건에 따른 출처 표시를 고른 지도에 맞춘다. */
    private void showSource() {
        mapButton.setText("지도: " + settings.label() + " ▼");
        credits.removeAll();
        List<MapSource.Credit> all = new ArrayList<>(settings.base().credits);
        if (settings.showsContours()) all.addAll(MapSource.CONTOURS.credits);
        if (settings.showsHillshade()) all.addAll(MapSource.HILLSHADE.credits);
        for (MapSource.Credit credit : all) credits.add(link(credit));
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
