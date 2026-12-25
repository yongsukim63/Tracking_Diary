package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.TransferHandler;
import javax.swing.filechooser.FileNameExtensionFilter;

/** 달력(가운데)과 일기(오른쪽)로 이루어진 메인 창. */
final class MainFrame extends JFrame {
    private record Imported(File file, LocalDate date, TrackSummary summary, ZoneId zone) {}

    private final DiaryStore store;
    private final ShoeStore shoes;
    private final CalendarPanel calendar = new CalendarPanel(this::select, this::openDayOnMap, this::write);
    private final DiaryPanel diary = new DiaryPanel(this::edited, this::selectDiary, this::removeTrack, this::openMap,
            this::choosePhotos, this::openPhoto, this::editPlaces, this::insertTemplate, this::manageShoes);
    private final CardLayout cards = new CardLayout();
    private final JPanel root = new JPanel(cards);
    private final MapPanel map;
    private final JLabel monthLabel = new JLabel();
    private final JButton openButton = button("GPX 불러오기", this::chooseFiles);
    private final Timer autosave = new Timer(800, e -> save());

    private LocalDate selected = LocalDate.now();
    /** 편집 중인 일지의 GPX 파일. 하루 일기면 null. */
    private Path track;
    /** 일지를 직접 골랐거나 글을 고쳤는지. 아니면 기록을 불러온 뒤 그날 첫 일지로 맞춘다. */
    private boolean chosen;
    private YearMonth loadedMonth;
    private Map<LocalDate, DayRecord> records = new HashMap<>();
    private int loadId;
    private boolean dirty;
    private File lastFolder;
    private File lastPhotoFolder;

    MainFrame(DiaryStore store) {
        super("트래킹 다이어리");
        setIconImages(AppIcon.images());
        this.store = store;
        shoes = new ShoeStore(store.root());
        map = new MapPanel(store.root(), this::showCalendar, this::openPhotos);
        autosave.setRepeats(false);

        monthLabel.setFont(Theme.font(Font.BOLD, 24));
        monthLabel.setForeground(Theme.TEXT);
        JPanel navigation = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        navigation.setOpaque(false);
        JButton previous = button("◀", () -> select(selected.minusMonths(1)));
        previous.setToolTipText("이전 달");
        JButton next = button("▶", () -> select(selected.plusMonths(1)));
        next.setToolTipText("다음 달");
        navigation.add(previous);
        navigation.add(next);
        navigation.add(button("오늘", () -> select(LocalDate.now())));
        navigation.add(openButton);

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(Theme.BACKGROUND);
        header.setBorder(BorderFactory.createEmptyBorder(14, 12, 10, 8));
        header.add(monthLabel, BorderLayout.WEST);
        header.add(navigation, BorderLayout.EAST);

        JPanel main = new JPanel(new BorderLayout());
        main.add(header, BorderLayout.NORTH);
        main.add(calendar, BorderLayout.CENTER);
        JPanel home = new JPanel(new BorderLayout());
        home.add(main, BorderLayout.CENTER);
        home.add(diary, BorderLayout.EAST);
        root.add(home, "calendar");
        root.add(map, "map");
        add(root);

        setTransferHandler(new FileDropHandler());
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (save() || confirm("일기를 저장하지 못했습니다. 저장하지 않고 닫을까요?")) {
                    dispose();
                    System.exit(0);
                }
            }
        });
        setMinimumSize(new Dimension(900, 600));
        pack();
        Dimension screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds().getSize();
        setSize(Math.min(getWidth(), screen.width), Math.min(getHeight(), screen.height)); // 작업 표시줄에 가리지 않게 한다.
        setLocationRelativeTo(null);
        select(selected);
    }

    private static JButton button(String text, Runnable action) {
        JButton button = new JButton(text);
        button.setFont(Theme.font(Font.PLAIN, 13));
        button.addActionListener(e -> action.run());
        return button;
    }

    private void select(LocalDate date) {
        if (!save()) return; // 저장하지 못한 글을 잃지 않도록 날짜를 옮기지 않는다.
        List<Path> files = trackFiles(date);
        boolean keep = date.equals(selected) && (track == null ? chosen : files.contains(track));
        if (!keep) chosen = false;
        open(date, keep ? track : firstTrack(date, files));
    }

    private List<Path> trackFiles(LocalDate date) {
        try {
            return store.trackFiles(date);
        } catch (IOException e) {
            return List.of(); // 이어서 일기를 읽을 때 오류를 보여 준다.
        }
    }

    /** 가장 먼저 출발한 경로. 아직 분석하지 않았으면 이름순으로 고르고, 경로가 없으면 null. */
    private Path firstTrack(LocalDate date, List<Path> files) {
        return records.getOrDefault(date, DayRecord.EMPTY).tracks().stream().map(DiaryStore.Track::file)
                .filter(files::contains).findFirst().orElse(files.isEmpty() ? null : files.get(0));
    }

    /** 같은 날짜의 다른 일지로 옮긴다. */
    private void selectDiary(Path file) {
        if (Objects.equals(file, track)) return;
        if (!save()) {
            refresh(); // 고른 표시를 편집 중인 일지로 되돌린다.
            return;
        }
        chosen = true;
        open(selected, file);
    }

    private void open(LocalDate date, Path file) {
        selected = date;
        track = file;
        monthLabel.setText(date.getYear() + "년 " + date.getMonthValue() + "월");
        try {
            DiaryForm form = store.readForm(date, file);
            diary.showText(date, store.readText(date, file), true);
            diary.showForm(form, shoeNames());
            diary.setStatus("");
        } catch (IOException e) {
            diary.showText(date, "", false); // 읽지 못한 일기를 빈 내용으로 덮어쓰지 않게 막는다.
            diary.showForm(DiaryForm.EMPTY, List.of());
            diary.setStatus("일기를 읽지 못했습니다: " + e.getMessage());
        }
        if (!YearMonth.from(date).equals(loadedMonth)) {
            records = new HashMap<>();
            loadMonth();
        }
        refresh();
    }

    private void refresh() {
        calendar.show(selected, records);
        diary.showRecord(records.getOrDefault(selected, DayRecord.EMPTY), track);
    }

    private void loadMonth() {
        YearMonth month = YearMonth.from(selected);
        loadedMonth = month;
        int id = ++loadId;
        new SwingWorker<Map<LocalDate, DayRecord>, Void>() {
            @Override
            protected Map<LocalDate, DayRecord> doInBackground() {
                Map<LocalDate, DayRecord> result = new HashMap<>();
                for (int day = 1; day <= month.lengthOfMonth(); day++) {
                    LocalDate date = month.atDay(day);
                    try {
                        DayRecord record = new DayRecord(store.readText(date), store.tracks(date), store.photos(date),
                                store.places(date), store.route(date), store.readForm(date, null));
                        if (!record.photos().isEmpty()) loadCover(record.photos().get(0));
                        if (!record.equals(DayRecord.EMPTY)) result.put(date, record);
                    } catch (IOException e) {
                        // 읽지 못한 날은 비워 둔다. 그 날짜를 선택하면 오류를 보여 준다.
                    }
                }
                return result;
            }

            @Override
            protected void done() {
                if (id != loadId) return; // 그사이 다른 달로 옮겼거나 다시 불러왔다.
                try {
                    records = get();
                    Path first = firstTrack(selected, trackFiles(selected));
                    if (!chosen && !dirty && !Objects.equals(first, track)) open(selected, first);
                    else refresh();
                } catch (InterruptedException | ExecutionException e) {
                    loadedMonth = null;
                    diary.setStatus("기록을 불러오지 못했습니다: " + e.getMessage());
                }
            }
        }.execute();
    }

    /** 달력에 그릴 첫 사진을 미리 읽는다. */
    private static void loadCover(Path photo) {
        try {
            Photos.thumbnail(photo);
        } catch (IOException e) {
            // 열 수 없는 사진은 달력에 그리지 않는다.
        }
    }

    private void write() {
        diary.startWriting();
    }

    private void edited() {
        dirty = true;
        chosen = true;
        diary.setStatus("입력 중…");
        autosave.restart();
    }

    /** 바뀐 내용이 있으면 저장한다. 저장에 실패하면 false. */
    private boolean save() {
        autosave.stop();
        if (!dirty) return true;
        String text = diary.text();
        DiaryForm form = diary.form();
        try {
            store.writeText(selected, track, text);
            store.writeForm(selected, track, form);
        } catch (IOException e) {
            diary.setStatus("저장하지 못했습니다: " + e.getMessage());
            return false;
        }
        dirty = false;
        records.put(selected, records.getOrDefault(selected, DayRecord.EMPTY).withDiary(track, text, form));
        calendar.show(selected, records);
        diary.setStatus("저장됨");
        return true;
    }

    private void chooseFiles() {
        JFileChooser chooser = new JFileChooser(lastFolder);
        chooser.setDialogTitle("GPX 파일 선택");
        chooser.setMultiSelectionEnabled(true);
        chooser.setFileFilter(new FileNameExtensionFilter("GPX 파일 (*.gpx)", "gpx"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            lastFolder = chooser.getCurrentDirectory();
            importFiles(Arrays.asList(chooser.getSelectedFiles()));
        }
    }

    void importFiles(List<File> files) {
        if (!openButton.isEnabled() || !save()) return;
        LocalDate fallbackDate = selected;
        List<Imported> imported = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        openButton.setEnabled(false);
        diary.setStatus("GPX 파일을 분석하는 중…");
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() {
                for (File file : files) {
                    try {
                        Path path = file.toPath();
                        TrackSummary t = GpxAnalyzer.analyze(path);
                        ZoneId zone = t.zone();
                        LocalDate date = t.hasTime() ? t.start().atZone(zone).toLocalDate() : fallbackDate;
                        imported.add(new Imported(file, date, t, zone));
                    } catch (IOException | RuntimeException e) {
                        notices.add(file.getName() + ": " + e.getMessage());
                    }
                }
                return null;
            }

            @Override
            protected void done() {
                openButton.setEnabled(true);
                diary.setStatus("");
                boolean added = false;
                for (Imported i : imported) {
                    // 보관하면 일지 파일이 바뀔 수 있으므로, 분석하는 동안 쓴 글을 먼저 저장한다.
                    if (!save()) {
                        notices.add(i.file.getName() + ": 쓰던 일기를 저장하지 못해 불러오지 않았습니다.");
                        continue;
                    }
                    Path file;
                    try {
                        file = store.addTrack(i.date, i.file.toPath(), i.summary);
                    } catch (IOException e) {
                        notices.add(i.file.getName() + ": " + e.getMessage());
                        continue;
                    }
                    if (file == null) {
                        notices.add(i.file.getName() + ": " + i.date + "에 이미 등록된 파일입니다.");
                        continue;
                    }
                    added = true;
                    if (!i.summary.hasTime()) {
                        notices.add(i.file.getName() + ": 시간 정보가 없어 선택한 날짜(" + i.date + ")에 기록했습니다.");
                    }
                    chosen = true;
                    open(i.date, file);
                    if (!diary.isEditable()) {
                        notices.add(i.summary.name() + ": 경로는 보관했지만 일기 초안을 쓰지 못했습니다.");
                        continue;
                    }
                    DiaryForm written = diary.form(); // 먼저 적어 둔 값은 GPX 값으로 바꾸지 않는다.
                    diary.showForm(written.fill(DiaryWriter.form(i.summary, i.zone)), shoeNames());
                    diary.append(DiaryWriter.syncAll(DiaryWriter.draft(i.summary, i.date, i.zone), written));
                    save();
                }
                if (added) {
                    showCalendar();
                    loadMonth();
                }
                if (!notices.isEmpty()) {
                    JOptionPane.showMessageDialog(MainFrame.this, String.join("\n", notices),
                            "GPX 불러오기", JOptionPane.INFORMATION_MESSAGE);
                }
            }
        }.execute();
    }

    private void choosePhotos() {
        JFileChooser chooser = new JFileChooser(lastPhotoFolder);
        chooser.setDialogTitle("사진 선택");
        chooser.setMultiSelectionEnabled(true);
        chooser.setFileFilter(new FileNameExtensionFilter("사진 (JPG, PNG, GIF, BMP)", Photos.extensions()));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            lastPhotoFolder = chooser.getCurrentDirectory();
            importPhotos(Arrays.asList(chooser.getSelectedFiles()));
        }
    }

    /** 선택한 날짜에 사진을 보관한다. */
    void importPhotos(List<File> files) {
        LocalDate date = selected;
        List<String> notices = new ArrayList<>();
        diary.setStatus("사진을 추가하는 중…");
        new SwingWorker<Integer, Void>() {
            @Override
            protected Integer doInBackground() {
                int added = 0;
                for (File file : files) {
                    try {
                        if (store.addPhoto(date, file.toPath())) added++;
                        else notices.add(file.getName() + ": " + date + "에 이미 있는 사진입니다.");
                    } catch (IOException | RuntimeException e) {
                        notices.add(file.getName() + ": " + e.getMessage());
                    }
                }
                return added;
            }

            @Override
            protected void done() {
                int added = 0;
                try {
                    added = get();
                } catch (InterruptedException | ExecutionException e) {
                    notices.add(e.getMessage());
                }
                diary.setStatus(added == 0 ? "" : date + "에 사진 " + added + "장을 추가했습니다.");
                if (added > 0 && save()) loadMonth();
                if (!notices.isEmpty()) {
                    JOptionPane.showMessageDialog(MainFrame.this, String.join("\n", notices),
                            "사진 추가", JOptionPane.INFORMATION_MESSAGE);
                }
            }
        }.execute();
    }

    private void openPhoto(int index) {
        List<Path> photos = records.getOrDefault(selected, DayRecord.EMPTY).photos();
        if (index < photos.size()) openPhotos(photos, index);
    }

    private void openPhotos(List<Path> photos, int index) {
        new PhotoViewer(this, photos, index, this::removePhoto).setVisible(true);
    }

    private boolean removePhoto(Path photo) {
        if (!confirm("이 날짜에 보관된 사진을 삭제할까요?\n가져온 원본 파일은 그대로 남습니다.") || !save()) return false;
        try {
            store.removePhoto(photo);
            map.removePhoto(photo);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "삭제하지 못했습니다: " + e.getMessage(), getTitle(),
                    JOptionPane.WARNING_MESSAGE);
            return false;
        }
        loadMonth();
        return true;
    }

    private void showCalendar() {
        cards.show(root, "calendar");
        calendar.requestFocusInWindow();
    }

    private void openDayOnMap() {
        openMap(records.getOrDefault(selected, DayRecord.EMPTY).allTracks());
    }

    private void insertTemplate() {
        if (DiaryWriter.hasForm(diary.text())) {
            diary.setStatus("이미 산행기 양식이 있어 적은 내용을 그대로 두었습니다.");
            return;
        }
        DayRecord record = records.getOrDefault(selected, DayRecord.EMPTY);
        TrackSummary route = record.route() == null ? null : record.route().summary();
        DiaryForm written = diary.form();
        diary.showForm(written.fill(DiaryWriter.form(record.places(), route)), shoeNames());
        diary.append(DiaryWriter.syncAll(DiaryWriter.template(selected, record.places(), route), written));
    }

    /** 지금 신는 신발의 이름. */
    private List<String> shoeNames() {
        try {
            return shoes.load().stream().filter(ShoeStore.Shoe::active).map(ShoeStore.Shoe::name).toList();
        } catch (IOException e) {
            return List.of(); // 신발 목록을 열면 오류를 보여 준다.
        }
    }

    private void manageShoes() {
        if (!save()) return; // 누적 거리에 방금 적은 값까지 넣는다.
        try {
            new ShoeDialog(this, shoes).setVisible(true);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "신발 목록을 읽지 못했습니다: " + e.getMessage(), getTitle(),
                    JOptionPane.WARNING_MESSAGE);
        }
        diary.setShoes(shoeNames());
    }

    private void editPlaces() {
        openMap(records.getOrDefault(selected, DayRecord.EMPTY).allTracks(), true);
    }

    /** 지도에서 고친 위치를 하루 일기에 저장한다. 저장하지 못하면 false. */
    private boolean savePlaces(LocalDate date, List<TrackPath.Place> places) {
        try {
            store.writePlaces(date, places);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "위치를 저장하지 못했습니다: " + e.getMessage(), getTitle(),
                    JOptionPane.WARNING_MESSAGE);
            return false;
        }
        showPlaces(date, places);
        return true;
    }

    private void showPlaces(LocalDate date, List<TrackPath.Place> places) {
        DiaryStore.Track route = null;
        try {
            route = store.route(date);
        } catch (IOException e) {
            // 읽지 못한 경로는 그리지 않는다.
        }
        records.put(date, records.getOrDefault(date, DayRecord.EMPTY).withPlaces(places, route));
        if (date.equals(selected) && track == null) chosen = true;
        refresh();
        loadMonth(); // 전에 시작한 불러오기가 옛 내용으로 되돌리지 않게 다시 읽는다.
    }

    /** 하루 일기의 위치와 그 위치를 이은 경로를 지도에서 고친다. */
    private final class PlaceKeeper implements MapPanel.Editor {
        private final LocalDate date;

        PlaceKeeper(LocalDate date) {
            this.date = date;
        }

        @Override
        public boolean savePlaces(List<TrackPath.Place> places) {
            return MainFrame.this.savePlaces(date, places);
        }

        @Override
        public LocalDate date() {
            return date;
        }

        @Override
        public void exportRoute(Path target) throws IOException {
            Files.copy(store.route(date).file(), target, StandardCopyOption.REPLACE_EXISTING);
        }

        @Override
        public TrackPath saveRoute(String gpx) throws IOException {
            store.writeRoute(date, gpx);
            showPlaces(date, store.places(date));
            return gpx == null ? null : GpxAnalyzer.readPath(store.route(date).file());
        }
    }

    private void openMap(List<DiaryStore.Track> tracks) {
        openMap(tracks, false);
    }

    /** 창 전체에 지도를 띄우고 궤적과 그날 사진, 찍어 둔 위치를 그린다. editing이면 위치를 찍을 수 있다. */
    private void openMap(List<DiaryStore.Track> tracks, boolean editing) {
        List<DiaryStore.Track> readable = tracks.stream().filter(t -> t.summary() != null).toList();
        List<Path> photos = records.getOrDefault(selected, DayRecord.EMPTY).photos();
        List<TrackPath.Place> places = records.getOrDefault(selected, DayRecord.EMPTY).places();
        DiaryStore.Track route = records.getOrDefault(selected, DayRecord.EMPTY).route();
        List<DiaryStore.Track> imported = readable.stream().filter(t -> !t.equals(route)).toList();
        if (!editing && readable.isEmpty() && photos.isEmpty() && places.isEmpty()) return;
        LocalDate date = selected;
        new SwingWorker<List<TrackPath>, Void>() {
            private List<PhotoPin> pins = List.of();
            private TrackPath routePath;

            @Override
            protected List<TrackPath> doInBackground() throws IOException {
                List<TrackPath> paths = new ArrayList<>();
                for (DiaryStore.Track t : readable) {
                    TrackPath path = GpxAnalyzer.readPath(t.file());
                    if (t.equals(route)) routePath = path;
                    else paths.add(path);
                }
                pins = PhotoPin.place(photos, paths);
                return paths;
            }

            @Override
            protected void done() {
                if (!date.equals(selected)) return; // 여는 사이 다른 날짜를 골랐다.
                try {
                    List<TrackPath> paths = get();
                    if (!editing && paths.isEmpty() && routePath == null && pins.isEmpty() && places.isEmpty()) {
                        diary.setStatus("사진에 위치 정보가 없어 지도에 올릴 수 없습니다.");
                        return;
                    }
                    String heading = date.toString();
                    if (!paths.isEmpty()) {
                        double distance = imported.stream().mapToDouble(t -> t.summary().distanceM()).sum();
                        heading += "   " + imported.get(0).summary().name()
                                + (imported.size() > 1 ? " 외 " + (imported.size() - 1) + "개" : "")
                                + "   " + DiaryWriter.distance(distance);
                    }
                    if (!photos.isEmpty()) {
                        heading += "   사진 " + pins.size() + "장";
                        int missing = photos.size() - pins.size();
                        if (missing > 0) heading += " (위치를 모르는 " + missing + "장 제외)";
                    }
                    cards.show(root, "map");
                    map.open(heading, paths, routePath, pins, places, editing ? new PlaceKeeper(date) : null);
                } catch (InterruptedException | ExecutionException e) {
                    diary.setStatus("경로를 열지 못했습니다: " + e.getMessage());
                }
            }
        }.execute();
    }

    private void removeTrack(DiaryStore.Track removed) {
        if (!confirm("이 날짜에 보관된 GPX 기록을 삭제할까요?\n이 경로의 일지 글은 하루 일기로 옮겨지고, 사진과 원본 파일은 그대로 남습니다.")) return;
        if (!save()) return;
        try {
            store.removeTrack(removed.file());
            select(selected);
            loadMonth();
        } catch (IOException e) {
            diary.setStatus("삭제하지 못했습니다: " + e.getMessage());
        }
    }

    private boolean confirm(String message) {
        return JOptionPane.showConfirmDialog(this, message, getTitle(), JOptionPane.OK_CANCEL_OPTION)
                == JOptionPane.OK_OPTION;
    }

    /** 창에 끌어다 놓은 GPX와 사진 파일을 받는다. */
    private final class FileDropHandler extends TransferHandler {
        @Override
        public boolean canImport(TransferSupport support) {
            return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
        }

        @Override
        @SuppressWarnings("unchecked")
        public boolean importData(TransferSupport support) {
            try {
                List<File> files = (List<File>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                List<File> photos = files.stream().filter(f -> Photos.isPhoto(f.toPath())).toList();
                List<File> tracks = files.stream().filter(f -> !photos.contains(f)).toList();
                if (!photos.isEmpty()) importPhotos(photos);
                if (!tracks.isEmpty()) importFiles(tracks);
                return true;
            } catch (Exception e) {
                diary.setStatus("파일을 받지 못했습니다: " + e.getMessage());
                return false;
            }
        }
    }
}
