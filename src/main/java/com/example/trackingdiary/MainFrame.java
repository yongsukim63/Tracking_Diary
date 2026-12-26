package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Desktop;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.util.stream.IntStream;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletableFuture;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JProgressBar;
import javax.swing.JRadioButton;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.TransferHandler;
import javax.swing.filechooser.FileNameExtensionFilter;

/** 달력(가운데)과 일기(오른쪽)로 이루어진 메인 창. */
final class MainFrame extends JFrame {
    /** 한 달 지도를 보는 동안 읽어 둔 달과 해. */
    private final Map<YearMonth, CompletableFuture<MonthMap>> monthMaps = new HashMap<>();
    private Map<Integer, List<Stats.Entry>> monthYears = new ConcurrentHashMap<>();

    private record Imported(File file, LocalDate date, TrackSummary summary, ZoneId zone) {}

    private final DiaryStore store;
    /** 저장 폴더의 위치를 적어 두는 곳. 바꿀 수 없게 실행했으면 null. */
    private final Storage storage;
    private final ShoeStore shoes;
    private final CalendarPanel calendar = new CalendarPanel(this::select, this::openDayOnMap, this::write);
    private final DiaryPanel diary = new DiaryPanel(this::edited, this::selectDiary, this::removeTrack, this::exportTrack,
            this::matchTime, this::joinTrack, this::openMap, this::choosePhotos, this::openPhoto, this::editPlaces, this::insertTemplate, this::manageShoes,
            this::openBlog, this::removeJournal, new DiaryPanel.VideoActions(this::makeDiaryVideo, this::chooseVideos, this::playVideo, this::copyVideo, this::removeVideo));
    private final CardLayout cards = new CardLayout();
    private final JPanel root = new JPanel(cards);
    private final MapPanel map;
    private final StatsPanel stats;
    private final MonthButton monthButton = new MonthButton(this::writtenDates, month -> select(sameDay(month)), this::openMonthOnMap);
    /** 한 달 지도에 보이는 연월. */
    private final MonthButton mapMonth = new MonthButton(this::writtenDates, this::openMonthOnMap, null);
    private final JButton openButton = button("GPX 불러오기", this::chooseFiles);
    private final JButton excelButton = button("엑셀 ▼", this::showExcelMenu);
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
    /** 날짜마다 그날 일지의 공지점수와 산행점수를 더한 값. 아직 읽지 못했으면 null. */
    private TreeMap<LocalDate, int[]> scores;
    private ScoreBase scoreBase = ScoreBase.NONE;
    private int scoreId;
    private boolean scoring;
    /** 운동일지 통합 문서의 전체운동일지가 시작하는 해. 그 전은 한 줄로 합쳐 적는다. */
    private static final int LOG_YEAR = 2024;
    private BlogDialog blog;
    private SearchDialog search;
    private Me me;
    private final MeView meView;

    MainFrame(DiaryStore store) {
        this(store, null);
    }

    MainFrame(DiaryStore store, Storage storage) {
        super("TrackingDiaryHS");
        setIconImages(AppIcon.images());
        this.store = store;
        this.storage = storage;
        TimeZones.remember(store.root().resolve("time-zones.txt"));
        try {
            KoreanClock.remember(store.root().resolve("photo-korean-time.txt"));
        } catch (IOException e) {
            warn("한국 시각으로 찍은 사진의 목록을 읽지 못했습니다: " + e.getMessage());
        }
        shoes = new ShoeStore(store.root());
        me = Me.load(store.root());
        meView = new MeView(36, me, this::editMe);
        map = new MapPanel(store.root(), new MeView(28, me, this::editMe), this::showCalendar, mapMonth,
                by -> openMonthOnMap(YearMonth.from(selected).plusMonths(by)), this::openPhotos);
        autosave.setRepeats(false);

        JPanel navigation = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        navigation.setOpaque(false);
        JButton previous = button("◀", () -> select(selected.minusMonths(1)));
        previous.setToolTipText("이전 달");
        JButton next = button("▶", () -> select(selected.plusMonths(1)));
        next.setToolTipText("다음 달");
        navigation.add(button("오늘", () -> select(LocalDate.now())));
        navigation.add(openButton);
        excelButton.setToolTipText("일지를 엑셀로 내보내거나 엑셀에서 가져옵니다");
        navigation.add(excelButton);
        JButton statsButton = button("통계", this::showStats);
        statsButton.setToolTipText("기간별 운동량을 그래프로 봅니다");
        navigation.add(statsButton);
        JButton searchButton = button("검색", this::showSearch);
        searchButton.setToolTipText("모든 일지에서 찾습니다 (Ctrl+F)");
        navigation.add(searchButton);
        for (JButton item : List.of(previous, next)) item.setMargin(new Insets(2, 7, 2, 7));
        // 창이 좁아도 연월을 가리지 않게 좌우 여백을 줄인다.
        for (Component item : navigation.getComponents()) ((JButton) item).setMargin(new Insets(2, 7, 2, 7));
        root.registerKeyboardAction(e -> showSearch(), KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(Theme.BACKGROUND);
        header.setBorder(BorderFactory.createEmptyBorder(14, 12, 10, 8));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.setOpaque(false);
        left.add(meView);
        left.add(Box.createHorizontalStrut(12));
        left.add(previous);
        left.add(Box.createHorizontalStrut(4));
        left.add(monthButton);
        left.add(Box.createHorizontalStrut(4));
        left.add(next);
        header.add(left, BorderLayout.WEST);
        header.add(navigation, BorderLayout.EAST);

        JPanel main = new JPanel(new BorderLayout());
        main.add(header, BorderLayout.NORTH);
        main.add(calendar, BorderLayout.CENTER);
        JPanel home = new JPanel(new BorderLayout());
        home.add(main, BorderLayout.CENTER);
        home.add(diary, BorderLayout.EAST);
        root.add(home, "calendar");
        root.add(map, "map");
        stats = new StatsPanel(store, new MeView(28, me, this::editMe), this::showCalendar);
        root.add(stats, "stats");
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
        setMinimumSize(new Dimension(1230, 600));
        pack();
        Dimension screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds().getSize();
        setSize(Math.min(getWidth(), screen.width), Math.min(getHeight(), screen.height)); // 작업 표시줄에 가리지 않게 한다.
        setLocationRelativeTo(null);
        select(selected);
    }

    private List<LocalDate> writtenDates() {
        try {
            return store.dates();
        } catch (IOException e) {
            return List.of(); // 일지가 있는 해를 몰라도 연도는 고를 수 있다.
        }
    }

    /** 고른 달에서 지금과 같은 날. 그 달에 없는 날이면 마지막 날. */
    private LocalDate sameDay(YearMonth month) {
        return month.atDay(Math.min(selected.getDayOfMonth(), month.lengthOfMonth()));
    }

    private void showMe() {
        meView.show(me);
        map.showMe(me);
        stats.showMe(me);
    }

    private void editMe() {
        MeDialog dialog = new MeDialog(this, store.root(), me, storage != null);
        dialog.setVisible(true);
        if (dialog.saved() == null) return;
        String before = me.name();
        me = dialog.saved();
        MainFrame frame = renameFolder(before);
        frame.showMe();
        if (dialog.moving()) frame.chooseStorage();
        else if (dialog.switching()) frame.choosePerson();
    }

    /** 닉네임이 바뀌었으면 저장 폴더의 이름도 바꾸고 새 창을 연다. 바꾸지 못하면 닉네임을 되돌린다. */
    private MainFrame renameFolder(String before) {
        if (storage == null || me.name().equals(before)) return this;
        try {
            if (!save()) throw new IOException("일기를 저장하지 못했습니다.");
            Path root = storage.arrange(store.root(), me.name());
            return root.equals(store.root()) ? this : reopen(root);
        } catch (IOException e) {
            warn("닉네임을 바꾸지 못했습니다.\n" + e.getMessage());
            me = new Me(before, me.avatar());
            try {
                me.save(store.root());
            } catch (IOException again) {
                warn("닉네임을 되돌리지 못했습니다.\n" + again.getMessage());
            }
            return this;
        }
    }

    /** 함께 쓰는 사람의 일지를 열거나 새 사람을 추가한다. */
    private void choosePerson() {
        if (!save()) return;
        Path current = store.root().toAbsolutePath().normalize(), base = Storage.base(current);
        if (base == null || base.equals(current)) {
            warn(me.name().isBlank() ? "여러 사람이 쓰려면 먼저 내 닉네임을 정해 주세요."
                    : "지금 저장 폴더는 사람별로 나뉘어 있지 않습니다. 저장 폴더를 먼저 바꿔 주세요.");
            return;
        }
        try {
            String add = "＋ 새 사람 추가";
            List<String> choices = new ArrayList<>();
            for (Path person : Storage.people(base)) if (!person.equals(current)) choices.add(person.getFileName().toString());
            choices.add(add);
            Object choice = JOptionPane.showInputDialog(this, "누구의 일지를 열까요?", "다른 사람으로 바꾸기",
                    JOptionPane.QUESTION_MESSAGE, null, choices.toArray(), choices.get(0));
            if (choice == null) return;
            Path root = add.equals(choice) ? addPerson(base) : base.resolve(choice.toString());
            if (root == null) return;
            storage.use(root);
            reopen(root);
        } catch (IOException e) {
            warn("사람을 바꾸지 못했습니다.\n" + e.getMessage());
        }
    }

    /** 새 사람의 빈 저장 폴더를 만든다. 그만두면 null. */
    private Path addPerson(Path base) throws IOException {
        String name = JOptionPane.showInputDialog(this, "새로 쓸 사람의 닉네임을 적어 주세요.", "새 사람 추가", JOptionPane.QUESTION_MESSAGE);
        if (name == null || name.isBlank()) return null;
        Path root = base.resolve(Storage.folderName(name));
        if (!Storage.isEmpty(root)) throw new IOException("같은 이름의 폴더가 이미 있습니다: " + root);
        Files.createDirectories(root);
        new Me(name.strip(), null).save(root);
        return root;
    }

    private void chooseStorage() {
        if (!save()) return; // 저장하지 못한 글이 있으면 옮기지 않는다. 이유는 일기 칸에 나온다.
        JFileChooser chooser = new JFileChooser(store.root().toAbsolutePath().getParent().toFile());
        chooser.setDialogTitle("저장 폴더 선택");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showDialog(this, "이 폴더로") != JFileChooser.APPROVE_OPTION) return;
        Path chosen = chooser.getSelectedFile().toPath();
        try {
            moveStorage(Storage.target(chosen, me.name()));
        } catch (IOException e) {
            warn("이 폴더로 바꿀 수 없습니다.\n" + e.getMessage());
        }
    }

    private void moveStorage(Path target) throws IOException {
        Path from = store.root().toAbsolutePath().normalize();
        if (target.equals(from)) {
            warn("지금 쓰고 있는 저장 폴더입니다.");
            return;
        }
        if (Storage.hasDiary(target)) {
            if (!confirm("이 폴더에는 이미 TrackingDiaryHS의 일지가 있습니다.\n" + target
                    + "\n\n지금 일지는 옮기지 않고, 그 폴더의 일지로 바꿔 열까요?")) return;
            storage.use(target);
            reopen(target);
            return;
        }
        long size = Storage.size(from), free = Storage.free(target);
        if (free < size + (100L << 20)) {
            warn("남은 공간이 모자랍니다.\n필요한 공간 " + megabytes(size) + ", 남은 공간 " + megabytes(free));
            return;
        }
        if (!confirm("일지와 사진, 영상, 설정을 모두 이 폴더로 복사하고 앞으로 여기에 저장할까요?\n" + target
                + "\n\n복사할 크기 " + megabytes(size) + ", 남은 공간 " + megabytes(free))) return;
        busy("새 저장 폴더로 복사하고 확인하는 중…", () -> {
            Storage.copy(from, target);
            storage.use(target);
            return target;
        }, moved -> {
            JOptionPane.showMessageDialog(reopen(moved), "저장 폴더를 바꿨습니다.\n" + moved
                    + "\n\n이전 폴더는 지우지 않았습니다. 일지가 잘 보이는지 확인한 뒤 직접 지우면 공간이 생깁니다.\n" + from,
                    getTitle(), JOptionPane.INFORMATION_MESSAGE);
        });
    }

    /** 창을 새로 만들어 모든 화면이 새 폴더를 쓰게 한다. */
    private MainFrame reopen(Path root) {
        MainFrame next = new MainFrame(new DiaryStore(root), storage);
        next.setBounds(getBounds());
        next.setExtendedState(getExtendedState());
        next.setVisible(true);
        if (stats.isShowing()) next.showStats(); // 통계를 보던 중이면 그대로 통계를 보여 준다.
        dispose();
        return next;
    }

    private static String megabytes(long bytes) {
        return bytes < 1L << 30 ? String.format("%,d MB", (bytes + (1 << 20) - 1) >> 20) : String.format("%,.1f GB", bytes / (double) (1 << 30));
    }

    private void warn(String message) {
        JOptionPane.showMessageDialog(this, message, getTitle(), JOptionPane.WARNING_MESSAGE);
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
        boolean keep = date.equals(selected) && (track == null ? chosen : files.contains(track) || notes(date).contains(track));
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

    private List<Path> notes(LocalDate date) {
        try {
            return store.notes(date);
        } catch (IOException e) {
            return List.of();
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
        monthButton.show(YearMonth.from(date));
        mapMonth.show(YearMonth.from(date));
        try {
            DiaryForm form = store.readForm(date, file);
            String text = store.readText(date, file);
            diary.showText(date, text, true);
            diary.showForm(selected, form.orDefaults(text), shoeNames());
            diary.setStatus("");
        } catch (IOException e) {
            diary.showText(date, "", false); // 읽지 못한 일기를 빈 내용으로 덮어쓰지 않게 막는다.
            diary.showForm(selected, DiaryForm.EMPTY, List.of());
            diary.setStatus("일기를 읽지 못했습니다: " + e.getMessage());
        }
        if (!YearMonth.from(date).equals(loadedMonth)) {
            records = new HashMap<>();
            // 달만 옮길 때는 세어 둔 점수가 그대로 맞는다.
            loadMonth(loadedMonth == null || scores == null && !scoring);
        }
        refresh();
    }

    private void refresh() {
        calendar.show(selected, records);
        DayRecord record = records.getOrDefault(selected, DayRecord.EMPTY);
        diary.showRecord(record, track);
        // 예전에 쓴 일지도 GPX로 계산한 고도를 보여 준다. 다른 칸을 고칠 때 함께 저장된다.
        record.tracks().stream().filter(t -> t.file().equals(track)).findFirst().ifPresent(t -> diary.fillBlanks(DiaryWriter.climb(t.summary())));
        showScores();
    }

    /** 앞의 일지까지 쌓인 점수를 세어 보여 준다. 같은 날에는 먼저 시작한 일지를 앞에 둔다. */
    private void showScores() {
        if (scores == null) {
            diary.showScores(selected, null);
            return;
        }
        boolean based = scoreBase.covers(selected);
        int[] before = based ? new int[] {scoreBase.notice(), scoreBase.hike()} : new int[] {0, 0};
        for (int[] day : (based ? scores.subMap(scoreBase.until(), false, selected, false) : scores.headMap(selected)).values()) {
            addScore(before, day[0], day[1]);
        }
        DayRecord record = records.getOrDefault(selected, DayRecord.EMPTY);
        LocalTime start = diary.form().time(DiaryForm.Field.START);
        boolean passed = false;
        for (DiaryStore.Track journal : record.journals()) {
            if (Objects.equals(journal.file(), track)) {
                passed = true;
                continue;
            }
            LocalTime other = journal.form().time(DiaryForm.Field.START);
            int order = Comparator.nullsLast(Comparator.<LocalTime>naturalOrder()).compare(other, start);
            if (order < 0 || order == 0 && !passed) addScore(before, journal.form().noticeScore(), journal.form().hikeScore(selected));
        }
        diary.showScores(selected, before);
    }

    private static void addScore(int[] to, int notice, int hike) {
        to[0] += notice;
        to[1] += hike;
    }

    private static int[] score(LocalDate date, List<DiaryForm> forms) {
        int[] sum = {0, 0};
        for (DiaryForm form : forms) addScore(sum, form.noticeScore(), form.hikeScore(date));
        return sum;
    }

    /** 모든 일지의 점수를 뒤에서 다시 센다. */
    private void loadScores() {
        int id = ++scoreId;
        scoring = true;
        new SwingWorker<TreeMap<LocalDate, int[]>, Void>() {
            private ScoreBase base;

            @Override
            protected TreeMap<LocalDate, int[]> doInBackground() throws IOException {
                base = ScoreBase.load(store.root());
                TreeMap<LocalDate, int[]> result = new TreeMap<>();
                for (LocalDate date : store.dates()) result.put(date, score(date, store.forms(date)));
                return result;
            }

            @Override
            protected void done() {
                if (id != scoreId) return; // 그사이 일지가 바뀌어 다시 세고 있다.
                scoring = false;
                try {
                    scores = get();
                    scoreBase = base;
                } catch (InterruptedException | ExecutionException e) {
                    scores = null; // 틀린 점수를 보여 주느니 비워 둔다.
                }
                showScores();
            }
        }.execute();
    }

    private void loadMonth() {
        loadMonth(true);
    }

    /** @param changed 다른 날짜의 일지도 바뀌었을 수 있어 점수를 다시 셀지 */
    private void loadMonth(boolean changed) {
        YearMonth month = YearMonth.from(selected);
        loadedMonth = month;
        int id = ++loadId;
        if (changed) loadScores();
        new SwingWorker<Map<LocalDate, DayRecord>, Void>() {
            @Override
            protected Map<LocalDate, DayRecord> doInBackground() {
                Map<LocalDate, DayRecord> result = new HashMap<>();
                for (int day = 1; day <= month.lengthOfMonth(); day++) {
                    LocalDate date = month.atDay(day);
                    try {
                        DayRecord record = new DayRecord(store.readText(date), store.tracks(date), store.photos(date),
                                store.places(date), store.route(date), store.readForm(date, null), store.noteTracks(date),
                                store.videos(date));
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
        showScores();
        autosave.restart();
    }

    /** 바뀐 내용이 있으면 저장한다. 저장에 실패하면 false. */
    private boolean save() {
        autosave.stop();
        if (!dirty) return true;
        String text = diary.text();
        DiaryForm form = diary.form().withoutDefaults(text);
        try {
            store.writeText(selected, track, text);
            store.writeForm(selected, track, form);
        } catch (IOException e) {
            diary.setStatus("저장하지 못했습니다: " + e.getMessage());
            return false;
        }
        dirty = false;
        records.put(selected, records.getOrDefault(selected, DayRecord.EMPTY).withDiary(track, text, form));
        if (scoring) loadScores(); // 세는 동안 바뀐 일지가 빠지지 않게 다시 센다.
        else if (scores != null) scores.put(selected, score(selected, records.get(selected).journals().stream().map(DiaryStore.Track::form).toList()));
        calendar.show(selected, records);
        diary.setStatus("저장됨");
        return true;
    }

    private void chooseFiles() {
        JFileChooser chooser = new FolderChooser(store.root(), "gpx");
        chooser.setDialogTitle("GPX 파일 선택");
        chooser.setMultiSelectionEnabled(true);
        chooser.setFileFilter(new FileNameExtensionFilter("GPX 파일 (*.gpx)", "gpx"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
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
                Map<LocalDate, List<DiaryStore.Track>> loose = new HashMap<>();
                if (!save()) return;
                for (Imported i : imported) loose.computeIfAbsent(i.date, MainFrame.this::looseJournals);
                boolean asked = false;
                if (imported.size() == 1 && files.size() == 1 && diary.isEditable()
                        && (track == null || DiaryStore.isNote(track))
                        && (!diary.text().isBlank() || !diary.form().withoutDefaults(diary.text()).isEmpty())
                        && loose.get(imported.get(0).date).size() == (imported.get(0).date.equals(selected) ? 1 : 0)) {
                    Imported i = imported.get(0);
                    if (!putInJournal(selected, track, i.file.toPath(), i.summary)) return;
                    asked = true;
                }
                int[] choices = new int[imported.size()];
                Arrays.fill(choices, JournalMatch.NEW);
                if (!asked) {
                    choices = JournalMatch.ask(MainFrame.this, imported.stream().map(i -> new JournalMatch.Item(i.date,
                            DiaryStore.Track.fileName(i.file.toPath()),
                            i.summary.hasTime() ? i.summary.start().atZone(i.zone).toLocalTime() : null)).toList(), loose, false);
                    if (choices == null) {
                        diary.setStatus("GPX를 불러오지 않았습니다.");
                        return;
                    }
                }
                boolean added = false;
                for (int n = 0; n < choices.length; n++) {
                    Imported i = imported.get(n);
                    // 보관하면 일지 파일이 바뀔 수 있으므로, 분석하는 동안 쓴 글을 먼저 저장한다.
                    if (!save()) {
                        notices.add(i.file.getName() + ": 쓰던 일기를 저장하지 못해 불러오지 않았습니다.");
                        continue;
                    }
                    Path file;
                    try {
                        if (choices[n] != JournalMatch.NEW) {
                            DiaryStore.Track journal = loose.get(i.date).get(choices[n]);
                            TimeChoice keep = new TimeChoice(i.date, journal.form(), i.summary).keepAll();
                            file = attach(i.date, journal.file(), i.file.toPath(), i.summary, keep);
                            if (file == null) {
                                notices.add(i.file.getName() + ": " + i.date + "에 이미 등록된 파일입니다.");
                                continue;
                            }
                            added = true;
                            chosen = true;
                            open(i.date, file);
                            continue;
                        }
                        // 그날 쓴 일지가 있는데 새 일지로 두기로 했으면 그 일지와 이어지지 않게 한다.
                        file = loose.get(i.date).isEmpty() ? store.addTrack(i.date, i.file.toPath(), i.summary)
                                : store.addSeparateTrack(i.date, i.file.toPath(), i.summary);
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
                    diary.showForm(selected, written.fill(DiaryWriter.form(i.summary, i.zone)), shoeNames());
                    if (DiaryWriter.hasForm(diary.text())) edited(); // 이미 쓴 산행기에는 초안을 덧붙이지 않고 빈칸만 채운다.
                    else diary.append(DiaryWriter.syncAll(DiaryWriter.draft(i.summary, i.date, i.zone), written));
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

    private List<DiaryStore.Track> looseJournals(LocalDate date) {
        try {
            return store.looseJournals(date);
        } catch (IOException e) {
            return List.of(); // 이어서 보관할 때 오류를 보여 준다.
        }
    }

    /** 따로 있는 GPX 일지를 같은 날 GPX 없이 쓴 일지와 합친다. */
    private void joinTrack(DiaryStore.Track gpx) {
        if (!save()) return;
        LocalDate date = selected;
        List<DiaryStore.Track> journals = looseJournals(date);
        if (journals.isEmpty()) return;
        TrackSummary t = gpx.summary();
        LocalTime start;
        try {
            start = t.hasTime() ? t.start().atZone(t.zone()).toLocalTime() : null;
        } catch (IOException e) {
            warn("일지를 합치지 못했습니다: " + e.getMessage());
            return;
        }
        int[] choice = JournalMatch.ask(this, List.of(new JournalMatch.Item(date, gpx.fileName(), start)), Map.of(date, journals), true);
        if (choice == null || choice[0] == JournalMatch.NEW) return;
        DiaryStore.Track journal = journals.get(choice[0]);
        try {
            DiaryForm gpxForm = store.readForm(date, gpx.file());
            DiaryForm form = journal.form().fill(gpxForm);
            store.joinTrack(date, gpx.file(), journal.file(),
                    DiaryWriter.join(journal.text(), form, store.readText(date, gpx.file()), gpxForm, t, date), form);
            chosen = true;
            open(date, gpx.file());
            loadMonth();
            diary.setStatus("GPX 일지와 텍스트 일지를 합쳤습니다.");
        } catch (IOException e) {
            warn("일지를 합치지 못했습니다: " + e.getMessage());
            loadedMonth = null;
            select(date);
        }
    }

    /** 고른 일지에 GPX를 넣을지 묻고, 넣으면 고른 대로 날짜와 시각을 맞춘다.
     *  @return 새 일지로 추가하기로 했으면 true */
    private boolean putInJournal(LocalDate date, Path journal, Path gpx, TrackSummary summary) {
        if (!save()) return false;
        String name = diary.form().get(DiaryForm.Field.NAME);
        TimeChoice choice;
        try {
            choice = new TimeChoice(date, diary.form(), summary);
        } catch (IOException e) {
            warn("GPX를 불러오지 못했습니다: " + e.getMessage());
            return false;
        }
        String lead = "지금 고른 일지에 이 GPX를 넣을까요?\n일지: " + date + " " + (name.isEmpty() ? "하루 일기" : name)
                + "\nGPX: " + (summary.hasTime() ? choice.gpxDate + " " : "") + summary.name();
        Object[] options = {"이 일지에 넣기", "새 일지로 추가", "취소"};
        boolean sameDay = choice.gpxDate.equals(date);
        int answer = choice.ask(lead, "GPX 불러오기", options, options[sameDay ? 0 : 1]);
        if (answer == 0) matchJournal(date, journal, gpx, summary, choice);
        return answer == 1;
    }

    /** GPX가 든 일지의 날짜와 시각을 GPX에 맞춘다. */
    private void matchTime(DiaryStore.Track gpx) {
        if (!save()) return;
        LocalDate date = selected;
        try {
            TimeChoice choice = new TimeChoice(date, store.readForm(date, gpx.file()), gpx.summary());
            if (choice.isEmpty()) {
                diary.setStatus("일지의 날짜와 시각이 이미 GPX와 같습니다.");
                return;
            }
            Object[] options = {"바꾸기", "취소"};
            if (choice.ask("일지를 GPX에 기록된 값으로 바꿉니다.", "날짜·시각 맞추기", options, options[0]) == 0) {
                matchJournal(date, gpx.file(), gpx.file(), gpx.summary(), choice);
            }
        } catch (IOException e) {
            warn("일지를 GPX에 맞추지 못했습니다: " + e.getMessage());
        }
    }

    /** 일지에 GPX를 넣고, 고른 날짜와 시각을 바꾸고, 빈칸을 채운다. */
    private void matchJournal(LocalDate date, Path journal, Path gpx, TrackSummary summary, TimeChoice choice) {
        LocalDate to = choice.date();
        try {
            Path file = attach(date, journal, gpx, summary, choice);
            if (file == null) {
                JOptionPane.showMessageDialog(this, to + "에 이미 등록된 GPX입니다. 일지는 바꾸지 않았습니다.", getTitle(),
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            chosen = true;
            open(to, file);
            loadedMonth = null; // 바뀐 기록을 다시 읽는다.
            showCalendar();
            loadMonth();
            diary.setStatus(gpx.equals(journal) ? "일지를 GPX에 맞췄습니다." : "일지에 GPX를 넣었습니다.");
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "일지를 바꾸지 못했습니다: " + e.getMessage(), getTitle(), JOptionPane.WARNING_MESSAGE);
            loadedMonth = null;
            select(selected);
        }
    }

    /** @return 보관한 GPX 파일. 같은 GPX가 그 날짜에 이미 있으면 null이고 아무것도 바꾸지 않는다. */
    private Path attach(LocalDate date, Path journal, Path gpx, TrackSummary summary, TimeChoice choice) throws IOException {
        LocalDate to = choice.date();
        String text = store.readText(date, journal);
        DiaryForm form = choice.apply(store.readForm(date, journal));
        boolean stay = gpx.equals(journal) && to.equals(date);
        Path file = stay ? journal : store.attachTrack(date, journal, to, gpx, summary);
        if (file == null) return null;
        if (!to.equals(date)) text = DiaryWriter.withDate(text, to);
        if (!DiaryWriter.hasForm(text) && !gpx.equals(journal)) {
            String draft = DiaryWriter.syncAll(DiaryWriter.draft(summary, to, summary.zone()), form);
            text = text.isBlank() ? draft : text.stripTrailing() + "\n\n" + draft;
        } else if (choice.changesTime()) {
            text = DiaryWriter.sync(text, form, DiaryForm.Field.START);
        }
        store.writeText(to, file, text);
        store.writeForm(to, file, form);
        return file;
    }

    /** 일지와 GPX가 다른 날짜와 시각. 바꿀 것만 표시해 고른다. */
    private final class TimeChoice {
        private final LocalDate old;
        private final LocalDate gpxDate;
        private final DiaryForm gpx;
        private final JCheckBox day;
        private final Map<DiaryForm.Field, JCheckBox> times = new EnumMap<>(DiaryForm.Field.class);

        TimeChoice(LocalDate old, DiaryForm form, TrackSummary summary) throws IOException {
            this.old = old;
            ZoneId zone = summary.zone();
            gpxDate = summary.hasTime() ? summary.start().atZone(zone).toLocalDate() : old;
            gpx = DiaryWriter.form(summary, zone);
            day = gpxDate.equals(old) ? null : new JCheckBox("날짜: " + old + " → " + gpxDate, true);
            for (DiaryForm.Field field : List.of(DiaryForm.Field.START, DiaryForm.Field.END)) {
                LocalTime from = form.time(field), to = gpx.time(field);
                // 빈칸은 묻지 않고 채운다. 초만 다른 시각은 같은 것으로 본다.
                if (to == null || form.get(field).isEmpty()
                        || from != null && from.withSecond(0).equals(to.withSecond(0))) continue;
                times.put(field, new JCheckBox(field.label + ": " + form.get(field) + " → " + gpx.get(field), true));
            }
        }

        boolean isEmpty() {
            return day == null && times.isEmpty();
        }

        int ask(String lead, String heading, Object[] options, Object initial) {
            List<Object> message = new ArrayList<>(List.of(lead));
            if (!isEmpty()) message.addAll(List.of(" ", "GPX에 맞춰 바꿀 것:"));
            if (day != null) message.add(day);
            message.addAll(times.values());
            if (day != null && !records.getOrDefault(old, DayRecord.EMPTY).photos().isEmpty()) {
                message.add("사진은 " + old + "에 그대로 남습니다.");
            }
            return JOptionPane.showOptionDialog(MainFrame.this, message.toArray(), heading, JOptionPane.DEFAULT_OPTION,
                    JOptionPane.QUESTION_MESSAGE, null, options, initial);
        }

        /** 적어 둔 날짜와 시각을 모두 그대로 둔다. */
        TimeChoice keepAll() {
            if (day != null) day.setSelected(false);
            times.values().forEach(box -> box.setSelected(false));
            return this;
        }

        LocalDate date() {
            return day != null && day.isSelected() ? gpxDate : old;
        }

        boolean changesTime() {
            return times.values().stream().anyMatch(JCheckBox::isSelected);
        }

        DiaryForm apply(DiaryForm form) {
            for (var e : times.entrySet()) if (e.getValue().isSelected()) form = form.with(e.getKey(), gpx.get(e.getKey()));
            return form.fill(gpx);
        }
    }

    private void showExcelMenu() {
        JPopupMenu menu = new JPopupMenu();
        YearMonth month = YearMonth.from(selected);
        String name = month.getYear() + "년 " + month.getMonthValue() + "월";
        addItem(menu, name + " 일지 내보내기…", () -> exportExcel("운동일지 " + month, file -> ExcelLog.month(store, month, file)));
        addItem(menu, LOG_YEAR + "년부터 전체 일지 내보내기…", () -> exportExcel("운동일지(" + LOG_YEAR + "~)", file -> ExcelLog.since(store, LOG_YEAR, file)));
        addItem(menu, "훈련내용까지 내보내기(다시 가져오기용)…", () -> exportExcel("운동일지 훈련내용", file -> ExcelDiary.write(store, d -> true, file)));
        menu.addSeparator();
        addItem(menu, "엑셀에서 가져오기…", this::importExcel);
        addItem(menu, "가져오기 취소…", this::undoImport);
        menu.show(excelButton, 0, excelButton.getHeight() + 2);
    }

    private static void addItem(JPopupMenu menu, String text, Runnable action) {
        JMenuItem item = new JMenuItem(text);
        item.setFont(Theme.font(Font.PLAIN, 13));
        item.addActionListener(e -> action.run());
        menu.add(item);
    }

    private JFileChooser excelChooser(String heading) {
        JFileChooser chooser = new FolderChooser(store.root(), "excel");
        chooser.setDialogTitle(heading);
        chooser.setFileFilter(new FileNameExtensionFilter("엑셀 파일 (*.xlsx)", "xlsx"));
        return chooser;
    }

    private interface Export {
        ExcelDiary.Exported to(Path file) throws IOException;
    }

    private void exportExcel(String name, Export export) {
        if (!save()) return;
        JFileChooser chooser = excelChooser("엑셀로 내보내기");
        chooser.setSelectedFile(new File(name + ".xlsx"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        String path = chooser.getSelectedFile().getPath();
        Path file = Path.of(path.toLowerCase(Locale.ROOT).endsWith(".xlsx") ? path : path + ".xlsx");
        if (Files.exists(file) && !confirm(file.getFileName() + " 파일이 이미 있습니다.\n이 파일의 내용을 지우고 새로 저장할까요?")) return;
        busy("엑셀로 내보내는 중…", () -> export.to(file), done -> {
            String message = "일지 " + done.count() + "건을 저장했습니다.\n" + file;
            if (done.cut() > 0) message += "\n엑셀 칸에 다 들어가지 않는 긴 글 " + done.cut() + "건은 뒷부분을 잘랐습니다.";
            JOptionPane.showMessageDialog(this, message, "엑셀로 내보내기", JOptionPane.INFORMATION_MESSAGE);
        });
    }

    private void importExcel() {
        JFileChooser chooser = excelChooser("엑셀에서 가져오기");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION || !save()) return;
        Path file = chooser.getSelectedFile().toPath();
        busy("엑셀을 읽는 중…", () -> ExcelDiary.plan(store, file), this::confirmImport);
    }

    private void confirmImport(ExcelDiary.Plan plan) {
        int added = plan.added().size(), changed = plan.changed().size();
        List<String> lines = new ArrayList<>(List.of("새로 추가할 일지: " + added + "건"));
        if (changed > 0) lines.add("이미 있지만 내용이 다른 일지: " + changed + "건");
        if (plan.same() > 0) lines.add("이미 같은 내용이 있는 일지: " + plan.same() + "건");
        if (plan.undated() > 0) lines.add("날짜를 읽지 못해 건너뛸 줄: " + plan.undated() + "건");
        String message = String.join("\n", lines);
        if (added + changed == 0) {
            JOptionPane.showMessageDialog(this, message, "엑셀에서 가져오기", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        List<String> options = new ArrayList<>();
        if (added > 0) options.add("새 일지만 추가");
        if (changed > 0) options.add(added > 0 ? "추가하고 다른 일지도 바꾸기" : "엑셀 내용으로 바꾸기");
        options.add("취소");
        if (changed > 0) message += "\n\n바꾸면 지금 일지를 먼저 저장 폴더에 엑셀로 백업합니다.";
        int answer = JOptionPane.showOptionDialog(this, message, "엑셀에서 가져오기", JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, options.toArray(), options.get(0));
        if (answer < 0 || answer == options.size() - 1) return;
        boolean replace = changed > 0 && answer == options.size() - 2;
        busy("일지를 가져오는 중…", () -> {
            if (replace) backup();
            LocalDate last = ExcelDiary.apply(store, plan, replace);
            return Optional.ofNullable(last);
        }, last -> {
            chosen = false;
            loadedMonth = null; // 바뀐 기록을 다시 읽는다.
            select(last.orElse(selected));
            diary.setStatus("엑셀에서 " + added + "건을 추가" + (replace ? "하고 " + changed + "건을 바꿨습니다." : "했습니다."));
        });
    }

    /** 마지막으로 가져온 일지를 취소한다. 기록이 없으면 가져왔던 엑셀을 골라 찾는다. */
    private void undoImport() {
        if (!save()) return;
        Path file;
        try {
            file = ImportLog.latest(store.root());
        } catch (IOException e) {
            diary.setStatus("가져오기 기록을 찾지 못했습니다: " + e.getMessage());
            return;
        }
        if (file == null) {
            Object[] options = {"엑셀 파일 고르기", "닫기"};
            String message = "취소할 수 있는 가져오기 기록이 없습니다.\n"
                    + "0.1.6에서 가져온 일지는 그때 고른 엑셀 파일을 다시 고르면 찾을 수 있습니다.";
            if (JOptionPane.showOptionDialog(this, message, "가져오기 취소", JOptionPane.DEFAULT_OPTION,
                    JOptionPane.QUESTION_MESSAGE, null, options, options[0]) == 0) undoByExcel();
            return;
        }
        busy("가져온 일지를 확인하는 중…", () -> {
            ImportLog log = ImportLog.load(file);
            return Map.entry(log, log.check(store));
        }, found -> {
            ImportLog.Undo undo = found.getValue();
            long removed = undo.removed(), restored = undo.entries().size() - removed;
            String message = DateTimeFormatter.ofPattern("yyyy년 M월 d일 HH:mm").format(ImportLog.time(file)) + "에 가져온 일지를 취소합니다.\n\n"
                    + "지울 일지: " + removed + "건"
                    + (restored > 0 ? "\n가져오기 전 내용으로 되돌릴 일지: " + restored + "건" : "")
                    + (undo.kept() > 0 ? "\n그 뒤에 고치거나 옮겨서 남겨 둘 일지: " + undo.kept() + "건" : "")
                    + "\n\n취소하기 전에 지금 일지를 저장 폴더에 엑셀로 백업합니다.";
            Object[] options = {"가져오기 취소", "다른 엑셀로 찾기", "닫기"};
            int answer = JOptionPane.showOptionDialog(this, message, "가져오기 취소", JOptionPane.DEFAULT_OPTION,
                    JOptionPane.QUESTION_MESSAGE, null, options, options[2]);
            if (answer == 0) undo(found.getKey(), undo, file);
            if (answer == 1) undoByExcel();
        });
    }

    /** 고른 엑셀과 내용이 똑같은 일지를 찾아 지운다. */
    private void undoByExcel() {
        JFileChooser chooser = excelChooser("가져왔던 엑셀 고르기");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path file = chooser.getSelectedFile().toPath();
        busy("엑셀과 같은 일지를 찾는 중…", () -> ExcelDiary.plan(store, file), plan -> {
            int count = plan.copies().size();
            if (count == 0) {
                JOptionPane.showMessageDialog(this, "이 엑셀과 내용이 똑같은 일지가 없습니다.", "가져오기 취소", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            int kept = plan.same() + plan.changed().size() - count;
            String message = "이 엑셀과 내용이 똑같은 일지 " + count + "건을 지웁니다.\n"
                    + (kept > 0 ? "고쳤거나 GPX가 든 일지 " + kept + "건은 남겨 둡니다.\n" : "")
                    + "\n앱에서 직접 적은 일지도 엑셀에 똑같이 있으면 함께 지워집니다.\n지우기 전에 지금 일지를 저장 폴더에 엑셀로 백업합니다.";
            Object[] options = {count + "건 지우기", "닫기"};
            if (JOptionPane.showOptionDialog(this, message, "가져오기 취소", JOptionPane.DEFAULT_OPTION,
                    JOptionPane.WARNING_MESSAGE, null, options, options[1]) != 0) return;
            ImportLog log = new ImportLog();
            log.entries.addAll(plan.copies());
            plan.copies().stream().map(e -> e.form().get(DiaryForm.Field.SHOES)).distinct().forEach(log.shoes::add);
            undo(log, new ImportLog.Undo(plan.copies(), kept), null);
        });
    }

    /** @param file 다 취소하면 지울 기록. 없으면 null */
    private void undo(ImportLog log, ImportLog.Undo undo, Path file) {
        busy("가져온 일지를 취소하는 중…", () -> {
            if (!undo.entries().isEmpty()) backup();
            log.undo(store, undo);
            if (file != null) Files.deleteIfExists(file);
            return undo.entries().size();
        }, count -> {
            chosen = false;
            loadedMonth = null; // 바뀐 기록을 다시 읽는다.
            select(selected);
            diary.setStatus("가져온 일지 " + count + "건을 취소했습니다.");
        });
    }

    /** 오래 걸리는 일을 하는 동안 일지를 고치지 못하게 창을 막는다. */
    private <T> void busy(String message, Callable<T> work, Consumer<T> done) {
        JDialog dialog = new JDialog(this, getTitle(), true);
        dialog.setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        JLabel label = new JLabel(message);
        label.setFont(Theme.font(Font.PLAIN, 14));
        JProgressBar bar = new JProgressBar();
        bar.setIndeterminate(true);
        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBorder(BorderFactory.createEmptyBorder(18, 24, 20, 24));
        content.add(label, BorderLayout.NORTH);
        content.add(bar, BorderLayout.CENTER);
        dialog.setContentPane(content);
        dialog.pack();
        dialog.setLocationRelativeTo(this);
        SwingWorker<T, Void> worker = new SwingWorker<>() {
            @Override
            protected T doInBackground() throws Exception {
                return work.call();
            }

            @Override
            protected void done() {
                dialog.dispose();
            }
        };
        worker.execute();
        dialog.setVisible(true); // 일이 끝날 때까지 여기서 기다린다.
        try {
            done.accept(worker.get());
        } catch (InterruptedException | ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            JOptionPane.showMessageDialog(this, "끝내지 못했습니다.\n" + cause.getMessage(), getTitle(), JOptionPane.WARNING_MESSAGE);
            loadedMonth = null;
            select(selected);
        }
    }

    private void choosePhotos() {
        JFileChooser chooser = PhotoChooser.create(store.root(), "photo", "사진 선택");
        chooser.setMultiSelectionEnabled(true);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            importPhotos(Arrays.asList(chooser.getSelectedFiles()));
        }
    }

    /** 고른 사진 가운데 선택한 날짜에 찍은 것만 보관한다. 나머지는 알리고, 원하면 함께 넣는다. */
    void importPhotos(List<File> files) {
        LocalDate date = selected;
        List<TrackSummary> tracks = records.getOrDefault(date, DayRecord.EMPTY).summaries();
        diary.setStatus("사진의 촬영 날짜를 확인하는 중…");
        new SwingWorker<PhotoDay.Check, Void>() {
            @Override
            protected PhotoDay.Check doInBackground() {
                return PhotoDay.check(files, date, tracks);
            }

            @Override
            protected void done() {
                diary.setStatus("");
                try {
                    PhotoDay.Check check = get();
                    boolean korean = false;
                    if (!check.cameras().isEmpty()) {
                        JRadioButton local = new JRadioButton(), home = new JRadioButton();
                        if (JOptionPane.showConfirmDialog(MainFrame.this, clockQuestion(check, local, home), "사진 추가",
                                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
                        korean = home.isSelected();
                    }
                    List<File> chosen = choosePhotos(date, korean ? check.korean() : check.local());
                    if (!chosen.isEmpty()) keepPhotos(date, chosen, korean ? check.cameras() : Set.of());
                } catch (InterruptedException | ExecutionException e) {
                    warn("사진을 확인하지 못했습니다: " + e.getMessage());
                }
            }
        }.execute();
    }

    /** 해외 산행에서 시차를 적지 않은 카메라의 시계가 어느 시각이었는지 묻는 내용. */
    static Object[] clockQuestion(PhotoDay.Check check, JRadioButton local, JRadioButton korean) {
        DateTimeFormatter time = DateTimeFormatter.ofPattern("M월 d일 HH:mm");
        local.setText("현지 시각  (첫 사진을 찍은 때: 현지 " + check.taken().format(time) + ")");
        korean.setText("한국 시각  (첫 사진을 찍은 때: 현지 " + check.moved().format(time) + ")");
        ButtonGroup group = new ButtonGroup();
        group.add(local);
        group.add(korean);
        (check.guess() ? korean : local).setSelected(true);
        return new Object[] {"해외 산행입니다. 사진 " + check.cameras().size() + "장에는 어느 나라 시각인지 적혀 있지 않습니다.\n"
                + "찍을 때 카메라 시계는 어느 시각이었나요?", " ", local, korean, " ",
                "산행 시간: 현지 " + check.start().format(time) + " ~ " + check.end().format(time) + "\n"
                + "시계가 다른 카메라의 사진이 섞여 있으면 취소하고 카메라별로 따로 올려 주세요."};
    }

    /** 날짜가 맞지 않는 사진이 있으면 보여 주고 어떻게 할지 묻는다.
     *  @return 보관할 사진. 취소하면 빈 목록 */
    private List<File> choosePhotos(LocalDate date, PhotoDay day) {
        List<File> chosen = new ArrayList<>(day.same());
        if (day.other().isEmpty() && day.unknown().isEmpty()) return chosen;
        List<Object> message = new ArrayList<>();
        message.add(day.same().isEmpty() ? date + "에 찍은 사진이 없습니다."
                : date + "에 찍은 사진 " + day.same().size() + "장만 올립니다.");
        JCheckBox other = new JCheckBox("다른 날 찍은 사진 " + day.other().size() + "장도 넣기");
        if (!day.other().isEmpty()) {
            message.add(" ");
            message.add(photoNames(day.other().stream().map(o -> o.file().getName() + "  (" + o.taken() + ")").toList()));
            message.add(other);
        }
        JCheckBox unknown = new JCheckBox("촬영 날짜를 알 수 없는 사진 " + day.unknown().size() + "장도 넣기");
        if (!day.unknown().isEmpty()) {
            message.add(" ");
            message.add(photoNames(day.unknown().stream().map(File::getName).toList()));
            message.add(unknown);
        }
        if (JOptionPane.showConfirmDialog(this, message.toArray(), "사진 추가", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return List.of();
        if (other.isSelected()) day.other().forEach(o -> chosen.add(o.file()));
        if (unknown.isSelected()) chosen.addAll(day.unknown());
        return chosen;
    }

    /** 많이 골라도 창이 화면을 넘지 않게 앞의 몇 장만 적는다. */
    private static String photoNames(List<String> names) {
        int shown = 6;
        return String.join("\n", names.subList(0, Math.min(shown, names.size())))
                + (names.size() > shown ? "\n… 외 " + (names.size() - shown) + "장" : "");
    }

    /** @param korean 카메라 시계가 한국 시각이었던 해외 사진 */
    private void keepPhotos(LocalDate date, List<File> files, Set<File> korean) {
        List<String> notices = new ArrayList<>();
        diary.setStatus("사진을 추가하는 중…");
        new SwingWorker<Integer, Void>() {
            @Override
            protected Integer doInBackground() {
                int added = 0;
                for (File file : files) {
                    try {
                        if (store.addPhoto(date, file.toPath(), korean.contains(file))) added++;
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

    private void showStats() {
        if (!save()) return; // 방금 적은 값까지 넣는다.
        cards.show(root, "stats");
        stats.load();
        stats.requestFocusInWindow();
    }

    private void showSearch() {
        if (!save()) return; // 방금 적은 글도 찾는다.
        if (search == null) search = new SearchDialog(this, store, this::openFound);
        search.open();
    }

    /** 검색에서 고른 일지를 연다. 그사이 지운 일지면 그날의 첫 일지를 연다. */
    private void openFound(JournalSearch.Entry found) {
        showCalendar();
        Path file = found.file();
        if (file != null && !trackFiles(found.date()).contains(file) && !notes(found.date()).contains(file)) {
            select(found.date());
            return;
        }
        if (!save()) return;
        chosen = true;
        open(found.date(), file);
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
        diary.showForm(selected, written.fill(DiaryWriter.form(record.places(), route)), shoeNames());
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
            ShoeDialog dialog;
            do { // 합친 뒤에는 결과를 볼 수 있게 목록을 다시 연다.
                dialog = new ShoeDialog(this, shoes);
                dialog.setVisible(true);
                if (dialog.mergeInto() != null) mergeShoes(dialog.mergeNames(), dialog.mergeInto());
            } while (dialog.mergeInto() != null);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "신발 목록을 읽지 못했습니다: " + e.getMessage(), getTitle(),
                    JOptionPane.WARNING_MESSAGE);
        }
        diary.setShoes(shoeNames());
    }

    /** 고른 일지를 블로그에 옮길 수 있게 준비한다. */
    private void openBlog() {
        if (!diary.isEditable() || !save()) return;
        String text = diary.text();
        DiaryForm form = diary.form().withoutDefaults(text);
        DayRecord record = records.getOrDefault(selected, DayRecord.EMPTY);
        if (text.isBlank() && form.isEmpty()) {
            diary.setStatus("블로그에 올릴 내용이 없습니다. 일지를 먼저 적어 주세요.");
            return;
        }
        LocalDate date = selected;
        DiaryStore.Track route = track == null ? record.route()
                : record.tracks().stream().filter(t -> t.file().equals(track)).findFirst().orElse(null);
        busy("블로그에 올릴 글과 사진을 준비하는 중…", () -> BlogPost.make(date, form, text, route == null ? null : route.summary(),
                store.photos(date), store.root().resolve("blog")), post -> {
            if (blog != null) blog.dispose(); // 그림 폴더를 새로 채웠으므로 앞의 창은 맞지 않는다.
            blog = new BlogDialog(this, post);
            blog.setVisible(true);
        });
    }

    private void mergeShoes(List<String> names, String keep) {
        busy("신발을 합치는 중…", () -> {
            backup();
            return shoes.merge(names, keep);
        }, changed -> {
            loadedMonth = null; // 이름이 바뀐 일지를 다시 읽는다.
            select(selected);
            diary.setStatus("신발을 '" + keep + "'(으)로 합치고 일지 " + changed + "건의 이름을 바꿨습니다.");
        });
    }

    /** 여러 일지를 한꺼번에 바꾸기 전에 지금 내용을 저장 폴더에 남긴다. */
    private void backup() throws IOException {
        String time = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now());
        ExcelDiary.write(store, d -> true, store.root().resolve("backup-" + time + ".xlsx"));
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
            // 직접 찍은 위치도 지점으로 함께 내보낸다.
            Files.writeString(target, Landmarks.withPoints(Files.readString(store.route(date).file()), store.places(date)));
        }

        @Override
        public TrackPath saveRoute(String gpx) throws IOException {
            store.writeRoute(date, gpx);
            showPlaces(date, store.places(date));
            return gpx == null ? null : GpxAnalyzer.readPath(store.route(date).file());
        }
    }

    /** 한 달 지도에 보여 줄 것.
     *  @param year 그해의 모든 운동 */
    record MonthMap(List<TrackPath> paths, double meters, int unread, List<Stats.Entry> year) {
        /** @param years 이미 읽은 해의 운동. 새로 읽은 해를 더한다. */
        static MonthMap read(DiaryStore store, YearMonth month, Map<Integer, List<Stats.Entry>> years) {
            List<MonthMap> days = IntStream.rangeClosed(1, month.lengthOfMonth()).parallel()
                    .mapToObj(day -> day(store, month.atDay(day))).toList();
            return new MonthMap(days.stream().flatMap(d -> d.paths.stream()).toList(), days.stream().mapToDouble(MonthMap::meters).sum(),
                    days.stream().mapToInt(MonthMap::unread).sum(), years.computeIfAbsent(month.getYear(), year -> {
                try {
                    return Stats.read(store, date -> date.getYear() == year);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }));
        }

        private static MonthMap day(DiaryStore store, LocalDate date) {
            List<TrackPath> paths = new ArrayList<>();
            double meters = 0;
            int unread = 0;
            List<DiaryStore.Track> tracks = new ArrayList<>();
            try {
                tracks.addAll(store.tracks(date));
                DiaryStore.Track route = store.route(date);
                if (route != null) tracks.add(route);
            } catch (IOException e) {
                unread++;
            }
            for (DiaryStore.Track t : tracks) {
                try {
                    if (t.summary() == null) throw new IOException("읽을 수 없는 GPX");
                    String name = t.file().getFileName().toString().equals(DiaryStore.ROUTE_FILE) ? "이은 경로"
                            : t.fileName().replaceFirst("[ _]\\d{4}[-_.]\\d{2}[-_.]\\d{2}$", ""); // 앞에 날짜를 적으므로 뺀다.
                    paths.add(GpxAnalyzer.readPath(t.file()).named(date.getDayOfMonth() + "일 " + name));
                    meters += t.summary().distanceM();
                } catch (IOException e) {
                    unread++; // 읽지 못한 파일이 있어도 나머지는 보여 준다.
                }
            }
            return new MonthMap(paths, meters, unread, List.of());
        }
    }

    /** 한 달 지도를 보다가 다른 달로 옮긴다. 달력도 같은 달로 간다. */
    private void openMonthOnMap(YearMonth month) {
        select(sameDay(month));
        openMonthOnMap();
    }

    /** 보고 있는 달의 모든 경로를 한 지도에서 연다. 바로 옮겨 볼 수 있게 앞뒤 달도 미리 읽어 둔다. */
    private void openMonthOnMap() {
        if (!save()) return;
        YearMonth month = YearMonth.from(selected);
        boolean onMap = map.isShowing();
        if (!onMap) { // 달력에서는 일지를 고칠 수 있으므로 새로 읽는다. 지도를 보는 동안에는 바뀌지 않는다.
            monthMaps.clear();
            monthYears = new ConcurrentHashMap<>();
        }
        CompletableFuture<MonthMap> reading = readMonthMap(month);
        if (reading.isDone()) {
            showMonthMap(month, reading);
            return;
        }
        if (onMap) map.announce("궤적을 읽는 중…");
        else diary.setStatus(month.getMonthValue() + "월의 궤적을 읽는 중입니다…");
        reading.whenComplete((result, error) -> SwingUtilities.invokeLater(() -> {
            // 여는 사이 다른 달로 옮겼거나, 달력으로 돌아갔거나, 새로 읽기 시작했으면 그만둔다.
            if (monthMaps.get(month) != reading || !month.equals(YearMonth.from(selected))) return;
            if (!onMap) diary.setStatus("");
            if (onMap == map.isShowing()) showMonthMap(month, reading);
        }));
    }

    private CompletableFuture<MonthMap> readMonthMap(YearMonth month) {
        Map<Integer, List<Stats.Entry>> years = monthYears;
        return monthMaps.computeIfAbsent(month, m -> CompletableFuture.supplyAsync(() -> MonthMap.read(store, m, years)));
    }

    private void showMonthMap(YearMonth month, CompletableFuture<MonthMap> read) {
        MonthMap result;
        try {
            result = read.join();
        } catch (CompletionException e) {
            monthMaps.remove(month); // 다음에 다시 읽는다.
            String problem = "궤적을 열지 못했습니다: " + e.getCause().getMessage();
            if (map.isShowing()) map.announce(problem);
            diary.setStatus(problem);
            return;
        }
        String missing = result.unread() > 0 ? " (읽지 못한 " + result.unread() + "개 제외)" : "";
        boolean none = result.paths().isEmpty(); // 궤적이 없어도 합계는 볼 수 있다.
        cards.show(root, "map");
        map.open((none ? "궤적 없음" : "궤적 " + result.paths().size() + "개") + missing
                + (none ? "" : "   " + DiaryWriter.distance(result.meters())), result.paths(), null, List.of(), List.of(), null);
        map.showSums(new SumTable(month, result.year()));
        List<YearMonth> near = List.of(month.minusMonths(1), month, month.plusMonths(1));
        monthMaps.keySet().retainAll(near);
        near.forEach(this::readMonthMap);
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
                        heading += "   " + imported.get(0).fileName()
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

    /** 고른 일지의 경로로 영상을 만든다. GPX 없는 일지면 위치를 이은 경로, 그것도 없으면 그날 경로를 모두 쓴다. */
    private void makeDiaryVideo() {
        DayRecord record = records.getOrDefault(selected, DayRecord.EMPTY);
        boolean routed = track == null && record.route() != null && record.route().summary() != null;
        List<Path> files = routed ? List.of(record.route().file()) : record.tracks().stream().filter(t -> t.summary() != null)
                .map(DiaryStore.Track::file).filter(f -> track == null || DiaryStore.isNote(track) || f.equals(track)).toList();
        if (files.isEmpty()) {
            JOptionPane.showMessageDialog(this, "이 날짜에는 따라갈 경로가 없습니다.\nGPX를 불러오거나, '지도에서 위치 찍기'로 두 곳 이상 찍고 '경로 만들기'를 해 주세요.",
                    "영상 만들기", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (!save()) return;
        busy("경로를 읽는 중…", () -> {
            List<TrackPath> paths = new ArrayList<>();
            for (Path file : files) paths.add(GpxAnalyzer.readPath(file));
            return paths;
        }, paths -> makeVideo(paths, routed ? "" : DiaryStore.Track.fileName(files.get(0))));
    }

    /** @param fileName 제목으로 쓸 GPX 파일 이름. 위치를 이은 경로면 빈 글 */
    private void makeVideo(List<TrackPath> paths, String fileName) {
        DayRecord record = records.getOrDefault(selected, DayRecord.EMPTY);
        String name = fileName.isEmpty() ? diary.form().get(DiaryForm.Field.NAME) : fileName;
        if (name.isEmpty() && !record.summaries().isEmpty()) name = record.summaries().get(0).name();
        String date = DateTimeFormatter.ofPattern("yyyy. M. d. (E)", Locale.KOREAN).format(selected);
        LocalDate day = selected;
        VideoDialog dialog = new VideoDialog(this, store.root(), title -> store.newVideo(day, title), map.tiles(), map.settings(), paths, record.photos(), name, date, me);
        dialog.setVisible(true);
        loadMonth(); // 새 영상을 일지에 보여 준다.
        me = Me.load(store.root()); // 영상 창에서도 프로필 사진을 바꿀 수 있다.
        showMe();
        if (dialog.toDownload() != null) copyVideo(dialog.toDownload());
    }

    private void chooseVideos() {
        JFileChooser chooser = new FolderChooser(store.root(), "video-in");
        chooser.setDialogTitle("영상 추가");
        chooser.setMultiSelectionEnabled(true);
        chooser.setFileFilter(new FileNameExtensionFilter("영상 (MP4, MOV, AVI, WMV, MKV 등)", DiaryStore.VIDEOS.toArray(String[]::new)));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) importVideos(Arrays.asList(chooser.getSelectedFiles()));
    }

    /** 선택한 날짜에 영상 사본을 보관한다. */
    private void importVideos(List<File> files) {
        List<File> videos = files.stream().filter(f -> DiaryStore.isVideo(f.toPath())).toList();
        if (videos.isEmpty()) {
            diary.setStatus("추가할 수 있는 영상 파일이 아닙니다.");
            return;
        }
        if (!save()) return;
        LocalDate date = selected;
        busy("영상을 추가하는 중…", () -> {
            int added = 0;
            for (File file : videos) if (store.addVideo(date, file.toPath())) added++;
            return added;
        }, added -> {
            loadMonth();
            diary.setStatus(added == 0 ? "이미 넣은 영상입니다." : date + "에 영상 " + added + "개를 추가했습니다.");
        });
    }

    private void playVideo(Path video) {
        try {
            Desktop.getDesktop().open(video.toFile());
        } catch (IOException | IllegalArgumentException | UnsupportedOperationException e) {
            diary.setStatus("영상을 열지 못했습니다: " + video);
        }
    }

    /** 보관한 GPX 파일을 그대로 다른 폴더에 저장한다. */
    private void exportTrack(DiaryStore.Track gpx) {
        String date = selected.toString(), name = gpx.fileName();
        JFileChooser chooser = new FolderChooser(store.root(), "gpx-save");
        chooser.setDialogTitle("GPX 내보내기");
        chooser.setFileFilter(new FileNameExtensionFilter("GPX 파일 (*.gpx)", "gpx"));
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), (name.contains(date) ? name : date + " " + name) + ".gpx"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        String path = chooser.getSelectedFile().getPath();
        Path file = Path.of(path.toLowerCase(Locale.ROOT).endsWith(".gpx") ? path : path + ".gpx");
        if (Files.exists(file) && !confirm(file.getFileName() + "\n이미 있는 파일입니다. 바꿀까요?")) return;
        try {
            if (!Files.exists(file) || !Files.isSameFile(gpx.file(), file)) {
                Files.copy(gpx.file(), file, StandardCopyOption.REPLACE_EXISTING);
            }
            diary.setStatus("GPX 파일을 저장했습니다: " + file);
        } catch (IOException e) {
            warn("GPX 파일을 저장하지 못했습니다.\n" + e.getMessage());
        }
    }

    private void copyVideo(Path video) {
        JFileChooser chooser = new FolderChooser(store.root(), "video");
        File downloads = new File(System.getProperty("user.home"), "Downloads");
        if (!FolderChooser.remembers(store.root(), "video") && downloads.isDirectory()) chooser.setCurrentDirectory(downloads);
        chooser.setDialogTitle("영상 다운로드");
        String name = video.getFileName().toString(), extension = name.substring(name.lastIndexOf('.'));
        chooser.setFileFilter(new FileNameExtensionFilter("영상 (*" + extension + ")", extension.substring(1)));
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), selected + " " + name));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        String path = chooser.getSelectedFile().getPath();
        Path file = Path.of(path.toLowerCase(Locale.ROOT).endsWith(extension.toLowerCase(Locale.ROOT)) ? path : path + extension);
        if (Files.exists(file) && !confirm(file.getFileName() + "\n이미 있는 파일입니다. 바꿀까요?")) return;
        busy("영상을 저장하는 중…", () -> {
            if (Files.exists(file) && Files.isSameFile(video, file)) return file;
            return Files.copy(video, file, StandardCopyOption.REPLACE_EXISTING);
        }, copied -> {
            diary.setStatus("영상을 저장했습니다: " + copied);
            Object[] options = {"폴더 열기", "닫기"};
            if (JOptionPane.showOptionDialog(this, "영상을 저장했습니다.\n" + copied, "영상 다운로드", JOptionPane.DEFAULT_OPTION,
                    JOptionPane.INFORMATION_MESSAGE, null, options, options[1]) != 0) return;
            try {
                Desktop.getDesktop().open(copied.toAbsolutePath().getParent().toFile());
            } catch (IOException | IllegalArgumentException | UnsupportedOperationException e) {
                diary.setStatus("폴더를 열지 못했습니다: " + copied.getParent());
            }
        });
    }

    private void removeVideo(Path video) {
        if (!confirm("이 날짜에 보관된 영상을 삭제할까요?\n다운로드한 영상은 그대로 남습니다.") || !save()) return;
        try {
            store.removeVideo(video);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "삭제하지 못했습니다. 영상을 재생 중이면 닫고 다시 해 주세요.", getTitle(),
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        loadMonth();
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

    /** 고른 일지를 통째로 지운다. */
    private void removeJournal() {
        if (!save()) return; // 방금 고친 글도 옮겨 둔 일지에 남긴다.
        try {
            boolean loose = track == null || DiaryStore.isNote(track);
            if (track == null && store.places(selected).isEmpty()
                    && store.journals(selected, form -> true).stream().noneMatch(j -> j.file() == null)) {
                diary.setStatus("지울 일지가 없습니다.");
                return;
            }
            String name = store.readForm(selected, track).get(DiaryForm.Field.NAME);
            if (name.isBlank()) name = loose ? "하루 일기" : DiaryStore.Track.fileName(track);
            if (!confirm(selected + " '" + name + "' 일지를 삭제할까요?\n글과 입력칸" + (!loose ? ", GPX 기록이" : track == null && !store.places(selected).isEmpty() ? ", 찍어 둔 위치가" : "이")
                    + " 함께 지워지고, 그날의 사진과 영상은 남습니다.\n지운 일지는 저장 폴더의 '" + DiaryStore.TRASH + "'에 옮겨 둡니다.")) return;
            store.trashJournal(selected, track);
            List<Path> files = store.trackFiles(selected), notes = store.notes(selected);
            boolean onlyNotes = files.isEmpty() && !notes.isEmpty() && store.readText(selected).isBlank() && store.readForm(selected, null).isEmpty();
            chosen = onlyNotes;
            records.remove(selected); // 다시 읽는 동안 지운 일지가 보이지 않게 한다.
            open(selected, onlyNotes ? notes.get(0) : firstTrack(selected, files));
            loadMonth();
            diary.setStatus("일지를 삭제했습니다.");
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
                List<File> tracks = files.stream().filter(f -> !photos.contains(f) && !DiaryStore.isVideo(f.toPath())).toList();
                List<File> videos = files.stream().filter(f -> DiaryStore.isVideo(f.toPath())).toList();
                if (!videos.isEmpty()) SwingUtilities.invokeLater(() -> importVideos(videos)); // 탐색기를 붙잡아 두지 않는다.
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
