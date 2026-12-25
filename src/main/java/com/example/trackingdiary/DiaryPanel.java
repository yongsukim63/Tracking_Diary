package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.Scrollable;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.undo.UndoManager;

/** 선택한 날짜의 경로와 사진, 일기를 보여 주고 편집한다. */
final class DiaryPanel extends JPanel {
    private static final DateTimeFormatter TITLE = DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN);

    private final JLabel title = new JLabel();
    private final JLabel status = new JLabel(" ");
    private final JTextArea editor = new JTextArea() {
        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            if (!isEnabled() || getDocument().getLength() > 0) return;
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.smooth(g);
            g.setFont(getFont());
            g.setColor(Theme.MUTED);
            g.drawString("여기를 눌러 일기를 적어 보세요.", getInsets().left, getInsets().top + g.getFontMetrics().getAscent());
            g.dispose();
        }
    };
    private final FormPanel form;
    private final UndoManager undo = new UndoManager();
    private final PhotoStrip photos;
    /** 특이사항 아래에 늘어놓는 그날의 영상. */
    private final JPanel videoList = new JPanel();
    private final VideoActions videoActions;
    private final RouteView routeView = new RouteView();
    private final JPanel trackList = new JPanel();
    /** 하루에 일지가 여럿일 때 고르는 버튼. */
    private final JPanel tabs = new JPanel(new GridLayout(0, 2, 6, 6));
    private final Consumer<Path> onSelectDiary;
    /** GPX 없이 쓰는 일지에만 나오는 위치 칸과 양식 버튼. */
    private final JPanel placeRow = new JPanel(new BorderLayout(8, 0));
    private final JLabel placeNames = new JLabel();
    private final JButton placeButton = new JButton();
    private final JButton templateButton = new JButton("산행기 양식 넣기");
    private final Consumer<DiaryStore.Track> onRemove;
    private final Consumer<DiaryStore.Track> onMatchTime;
    private final Consumer<DiaryStore.Track> onJoin;
    private final Consumer<List<DiaryStore.Track>> onOpenMap;
    private List<DiaryStore.Track> tracks = List.of();
    /** 사진을 지도에서 볼 때 함께 그릴 경로. */
    private List<DiaryStore.Track> photoTracks = List.of();
    private boolean loading;

    /** 영상 줄의 단추가 하는 일. */
    record VideoActions(Runnable make, Runnable add, Consumer<Path> play, Consumer<Path> copy, Consumer<Path> remove) {}

    /** @param onSelectDiary 일지를 고를 때 그 GPX 파일로 부른다. 하루 일기는 null이다. */
    DiaryPanel(Runnable onEdit, Consumer<Path> onSelectDiary, Consumer<DiaryStore.Track> onRemove,
               Consumer<DiaryStore.Track> onMatchTime, Consumer<DiaryStore.Track> onJoin, Consumer<List<DiaryStore.Track>> onOpenMap, Runnable onAddPhotos, IntConsumer onOpenPhoto,
               Runnable onEditPlaces, Runnable onTemplate, Runnable onManageShoes, Runnable onBlog,
               VideoActions videoActions) {
        super(new BorderLayout(0, 8));
        form = new FormPanel(field -> {
            syncText(field);
            onEdit.run();
        }, onManageShoes);
        this.videoActions = videoActions;
        this.onSelectDiary = onSelectDiary;
        this.onRemove = onRemove;
        this.onMatchTime = onMatchTime;
        this.onJoin = onJoin;
        this.onOpenMap = onOpenMap;
        setBackground(Theme.PANEL);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 1, 0, 0, Theme.LINE),
                BorderFactory.createEmptyBorder(18, 20, 14, 6)));
        setPreferredSize(new Dimension(430, 860));

        title.setFont(Theme.font(Font.BOLD, 20));
        title.setForeground(Theme.TEXT);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        routeView.setAlignmentX(Component.LEFT_ALIGNMENT);
        routeView.setToolTipText("클릭하면 지도에서 봅니다");
        onClick(routeView, () -> onOpenMap.accept(routeView.tracks));
        trackList.setLayout(new BoxLayout(trackList, BoxLayout.Y_AXIS));
        trackList.setOpaque(false);
        trackList.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.setOpaque(false);
        top.add(title);
        top.add(Box.createVerticalStrut(12));
        top.add(routeView);
        top.add(trackList);
        placeNames.putClientProperty("html.disable", true);
        placeNames.setFont(Theme.font(Font.PLAIN, 13));
        placeButton.setFont(Theme.font(Font.PLAIN, 12));
        placeButton.setToolTipText("지도를 클릭해 다녀온 곳을 기록합니다");
        placeButton.addActionListener(e -> onEditPlaces.run());
        placeRow.setOpaque(false);
        placeRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        placeRow.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        placeRow.add(placeNames, BorderLayout.CENTER);
        placeRow.add(placeButton, BorderLayout.EAST);
        top.add(placeRow);
        photos = new PhotoStrip(onAddPhotos, () -> onOpenMap.accept(photoTracks), onOpenPhoto);
        photos.setAlignmentX(Component.LEFT_ALIGNMENT);
        top.add(photos);
        Body body = new Body();
        body.add(top, BorderLayout.NORTH);
        JScrollPane page = new JScrollPane(body, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        page.setBorder(null);
        page.setOpaque(false);
        page.getViewport().setOpaque(false);
        page.getVerticalScrollBar().setUnitIncrement(16);
        add(page, BorderLayout.CENTER);

        editor.setLineWrap(true);
        editor.setWrapStyleWord(true);
        editor.getDocument().addUndoableEditListener(undo);
        bind("ctrl Z", () -> { if (undo.canUndo()) undo.undo(); });
        bind("ctrl Y", () -> { if (undo.canRedo()) undo.redo(); });
        editor.setDropTarget(null); // 편집기 위에 놓은 GPX 파일도 창이 받게 한다.
        editor.setFont(Theme.font(Font.PLAIN, 15));
        editor.setForeground(Theme.TEXT);
        editor.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        editor.getAccessibleContext().setAccessibleName("일기");
        editor.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                if (!loading) onEdit.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                if (!loading) onEdit.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {}
        });
        JScrollPane scroll = new JScrollPane(editor);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        scroll.setPreferredSize(new Dimension(100, 230)); // 창이 낮으면 이 높이를 지키고 전체를 스크롤한다.
        // 글이 짧아 안에서 굴릴 것이 없으면 휠로 전체를 굴린다.
        scroll.addMouseWheelListener(e -> {
            if (!scroll.getVerticalScrollBar().isShowing()) page.dispatchEvent(SwingUtilities.convertMouseEvent(scroll, e, page));
        });
        JLabel heading = new JLabel("일기");
        heading.setFont(Theme.font(Font.BOLD, 14));
        heading.setForeground(Theme.TEXT);
        JPanel writing = new JPanel(new BorderLayout(0, 6));
        writing.setOpaque(false);
        tabs.setOpaque(false);
        JPanel choice = new JPanel(new BorderLayout(0, 6));
        choice.setOpaque(false);
        templateButton.setFont(Theme.font(Font.PLAIN, 12));
        templateButton.setToolTipText("산행일과 찍어 둔 위치를 채운 산행기 양식을 글 끝에 넣습니다");
        templateButton.addActionListener(e -> {
            if (!isEditable()) return;
            onTemplate.run();
            startWriting();
        });
        JPanel headingRow = new JPanel(new BorderLayout());
        headingRow.setOpaque(false);
        headingRow.add(heading, BorderLayout.WEST);
        JButton blogButton = new JButton("블로그에 올리기");
        blogButton.setFont(Theme.font(Font.PLAIN, 12));
        blogButton.setToolTipText("이 일지의 글과 사진을 네이버 블로그나 구글 블로그에 옮깁니다");
        blogButton.addActionListener(e -> onBlog.run());
        JPanel headingButtons = new JPanel(new BorderLayout(6, 0));
        headingButtons.setOpaque(false);
        headingButtons.add(templateButton, BorderLayout.CENTER);
        headingButtons.add(blogButton, BorderLayout.EAST);
        headingRow.add(headingButtons, BorderLayout.EAST);
        choice.add(headingRow, BorderLayout.NORTH);
        choice.add(tabs, BorderLayout.CENTER);
        videoList.setLayout(new BoxLayout(videoList, BoxLayout.Y_AXIS));
        videoList.setOpaque(false);
        JPanel fields = new JPanel(new BorderLayout());
        fields.setOpaque(false);
        fields.add(form, BorderLayout.CENTER);
        fields.add(videoList, BorderLayout.SOUTH);
        choice.add(fields, BorderLayout.SOUTH);
        writing.add(choice, BorderLayout.NORTH);
        writing.add(scroll, BorderLayout.CENTER);
        body.add(writing, BorderLayout.CENTER);

        status.setFont(Theme.font(Font.PLAIN, 12));
        status.setForeground(Theme.MUTED);
        add(status, BorderLayout.SOUTH);
    }

    /** 창이 높으면 일기 칸을 늘려 채우고, 낮으면 스크롤되는 본문. */
    private static final class Body extends JPanel implements Scrollable {
        Body() {
            super(new BorderLayout(0, 12));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 14));
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return visible.height - 40;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return getParent().getHeight() > getPreferredSize().height;
        }
    }

    /** 고친 입력칸을 산행기 양식의 같은 줄에도 적는다. */
    private void syncText(DiaryForm.Field field) {
        String old = editor.getText(), next = DiaryWriter.sync(old, form.form(), field);
        if (next.equals(old)) return;
        // 바뀐 부분만 갈아 끼워 커서와 되돌리기를 지킨다.
        int from = 0, oldEnd = old.length(), nextEnd = next.length();
        while (from < oldEnd && from < nextEnd && old.charAt(from) == next.charAt(from)) from++;
        while (oldEnd > from && nextEnd > from && old.charAt(oldEnd - 1) == next.charAt(nextEnd - 1)) {
            oldEnd--;
            nextEnd--;
        }
        editor.replaceRange(next.substring(from, nextEnd), from, oldEnd);
    }

    DiaryForm form() {
        return form.form();
    }

    void showForm(DiaryForm value, List<String> shoes) {
        form.show(value, shoes, isEditable());
    }

    void setShoes(List<String> names) {
        form.setShoes(names, form().get(DiaryForm.Field.SHOES));
    }

    private void bind(String key, Runnable action) {
        editor.getInputMap().put(KeyStroke.getKeyStroke(key), key);
        editor.getActionMap().put(key, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    /** 이어서 쓸 수 있게 커서를 글 끝에 둔다. */
    void startWriting() {
        editor.setCaretPosition(editor.getDocument().getLength());
        editor.requestFocusInWindow();
    }

    String text() {
        return editor.getText();
    }

    boolean isEditable() {
        return editor.isEnabled();
    }

    void setStatus(String message) {
        status.setText(message.isEmpty() ? " " : message);
        status.setToolTipText(message);
    }

    void showText(LocalDate date, String text, boolean editable) {
        loading = true;
        title.setText(TITLE.format(date));
        editor.setText(text);
        editor.setCaretPosition(0);
        editor.setEnabled(editable);
        undo.discardAllEdits(); // 되돌리기로 다른 날짜의 글이 들어오지 않게 한다.
        loading = false;
    }

    void append(String draft) {
        String current = editor.getText().stripTrailing();
        editor.setText(current.isEmpty() ? draft : current + "\n\n" + draft);
        editor.setCaretPosition(editor.getDocument().getLength());
    }

    /** @param selected 편집 중인 일지의 GPX 파일. 하루 일기면 null이고 그날 경로를 모두 그린다. */
    void showRecord(DayRecord record, Path selected) {
        tracks = record.tracks();
        routeView.tracks = record.allTracks().stream()
                .filter(t -> t.summary() != null && (selected == null || t.file().equals(selected))).toList();
        routeView.setVisible(!routeView.tracks.isEmpty());
        trackList.removeAll();
        tabs.removeAll();
        photoTracks = record.allTracks();
        ButtonGroup group = new ButtonGroup();
        for (int i = 0; i < tracks.size(); i++) {
            DiaryStore.Track track = tracks.get(i);
            String number = tracks.size() > 1 ? (i + 1) + ". " : "";
            trackList.add(trackRow(track, number));
            if (track.summary() != null && record.hasLooseJournal()) trackList.add(joinRow(track));
            String name = track.summary() == null ? track.file().getFileName().toString() : track.summary().name();
            addTab(group, name, track.file(), selected);
        }
        if (selected == null || !record.text().isBlank() || !record.places().isEmpty()
                || !record.form().isEmpty()) {
            String name = record.form().get(DiaryForm.Field.NAME);
            addTab(group, name.isEmpty() ? "하루 일기" : name, null, selected);
        }
        for (DiaryStore.Track note : record.notes()) {
            String name = note.form().get(DiaryForm.Field.NAME);
            addTab(group, name.isEmpty() ? "일지" : name, note.file(), selected);
        }
        tabs.setVisible(tabs.getComponentCount() > 1);
        showPlaces(record.places(), record.route() == null ? null : record.route().summary());
        placeRow.setVisible(selected == null);
        templateButton.setVisible(selected == null);
        photos.show(record.photos());
        videoList.removeAll();
        videoList.add(videoHeading(record.videos().size()));
        for (Path video : record.videos()) videoList.add(videoRow(video));
        revalidate();
        repaint();
    }

    private void showPlaces(List<TrackPath.Place> places, TrackSummary route) {
        String names = String.join(", ", places.stream().map(TrackPath.Place::name).toList());
        placeNames.setText(places.isEmpty() ? "기록한 위치 없음"
                : (route == null ? "위치: " : "이은 경로 " + DiaryWriter.distance(route.distanceM()) + ": ") + names);
        placeNames.setToolTipText(places.isEmpty() ? null : names);
        placeNames.setForeground(places.isEmpty() ? Theme.MUTED : Theme.TEXT);
        placeButton.setText(places.isEmpty() ? "지도에서 위치 찍기" : "위치 보기·고치기");
        placeRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, placeRow.getPreferredSize().height));
    }

    /** 이름이 비슷해도 가려 볼 수 있게 순서를 붙인다. 앞쪽 번호는 위의 GPX 기록 번호와 같다. */
    private void addTab(ButtonGroup group, String name, Path track, Path selected) {
        String text = (tabs.getComponentCount() + 1) + ". " + name;
        JToggleButton tab = new JToggleButton();
        tab.putClientProperty("html.disable", true);
        tab.setText(text);
        tab.setToolTipText(text);
        tab.setFont(Theme.font(Font.PLAIN, 12));
        tab.setPreferredSize(new Dimension(100, tab.getPreferredSize().height)); // 긴 이름은 줄여서 보여 준다.
        tab.setSelected(Objects.equals(track, selected));
        tab.addActionListener(e -> onSelectDiary.accept(track));
        group.add(tab);
        tabs.add(tab);
    }

    private static void onClick(JComponent component, Runnable action) {
        component.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        component.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) action.run();
            }
        });
    }

    private JComponent videoHeading(int count) {
        JLabel label = new JLabel(count == 0 ? "영상" : "영상 " + count + "개");
        label.setFont(Theme.font(Font.PLAIN, 12));
        label.setForeground(Theme.MUTED);
        JButton add = new JButton("영상 추가");
        add.setFont(Theme.font(Font.PLAIN, 12));
        add.setToolTipText("구글어스나 휴대폰으로 만든 영상을 이 날짜에 넣습니다");
        add.addActionListener(e -> videoActions.add.run());
        JButton make = new JButton("영상 만들기");
        make.setFont(Theme.font(Font.PLAIN, 12));
        make.setToolTipText("프로필 사진이 이 일지의 경로를 따라가는 영상을 만듭니다");
        make.addActionListener(e -> videoActions.make.run());
        JPanel buttons = new JPanel(new BorderLayout(6, 0));
        buttons.setOpaque(false);
        buttons.add(make, BorderLayout.CENTER);
        buttons.add(add, BorderLayout.EAST);
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
        row.add(label, BorderLayout.CENTER);
        row.add(buttons, BorderLayout.EAST);
        return row;
    }

    private JComponent videoRow(Path video) {
        String name = video.getFileName().toString().replaceFirst("\\.[^.]*$", "");
        JLabel label = new JLabel();
        label.putClientProperty("html.disable", true);
        label.setText("▶ " + name);
        label.setToolTipText(name + " · 클릭하면 재생합니다");
        label.setFont(Theme.font(Font.PLAIN, 13));
        label.setForeground(Theme.ACCENT);
        onClick(label, () -> videoActions.play.accept(video));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        buttons.setOpaque(false);
        JButton play = new JButton("영상 보기"), copy = new JButton("다운로드"), remove = new JButton("삭제");
        play.setToolTipText("영상을 재생합니다");
        play.addActionListener(e -> videoActions.play.accept(video));
        copy.setToolTipText("영상 파일을 다른 폴더에 저장합니다");
        copy.addActionListener(e -> videoActions.copy.accept(video));
        remove.setToolTipText("이 날짜에서 영상 삭제");
        remove.addActionListener(e -> videoActions.remove.accept(video));
        for (JButton button : List.of(play, copy, remove)) {
            button.setFont(Theme.font(Font.PLAIN, 12));
            if (button != play) buttons.add(Box.createHorizontalStrut(6));
            buttons.add(button);
        }
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
        row.add(label, BorderLayout.CENTER);
        row.add(buttons, BorderLayout.EAST);
        return row;
    }

    /** 같은 날 GPX 없이 쓴 일지가 있을 때만 나오는 줄. */
    private JComponent joinRow(DiaryStore.Track track) {
        JButton join = new JButton("텍스트 일지와 합치기");
        join.setFont(Theme.font(Font.PLAIN, 12));
        join.setToolTipText("같은 날 GPX 없이 쓴 일지와 이 GPX 일지를 하나로 합칩니다");
        join.addActionListener(e -> onJoin.accept(track));
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
        row.add(join, BorderLayout.EAST);
        return row;
    }

    private JComponent trackRow(DiaryStore.Track track, String number) {
        TrackSummary t = track.summary();
        String text;
        if (t == null) {
            text = track.file().getFileName() + " (읽을 수 없음)";
        } else {
            text = t.activity().label + "  " + DiaryWriter.distance(t.distanceM());
            if (!t.elapsed().isZero()) text += "  " + DiaryWriter.duration(t.elapsed());
            if (t.maxEle() != null) text += "  상승 " + Math.round(t.ascentM()) + "m";
        }
        JLabel label = new JLabel(number + text);
        label.putClientProperty("html.disable", true);
        label.setFont(Theme.font(Font.PLAIN, 13));
        label.setForeground(Theme.TEXT);
        String detail = text + " · " + track.file().getFileName();
        if (t != null && !t.moving().isZero()) detail += " · 쉬는 시간 제외 " + DiaryWriter.duration(t.moving());
        if (t != null && t.maxEle() != null) detail += " · 최고 고도 " + Math.round(t.maxEle()) + "m";
        label.setToolTipText(detail);
        if (t != null) {
            label.setToolTipText(detail + " · 클릭하면 지도에서 봅니다");
            label.setForeground(Theme.ACCENT);
            onClick(label, () -> onOpenMap.accept(List.of(track)));
        }

        JButton remove = new JButton("삭제");
        remove.setFont(Theme.font(Font.PLAIN, 12));
        remove.setToolTipText("이 날짜에서 GPX 기록 삭제");
        remove.addActionListener(e -> onRemove.accept(track));

        JPanel buttons = new JPanel(new BorderLayout(6, 0));
        buttons.setOpaque(false);
        if (t != null && t.hasTime()) {
            JButton match = new JButton("시각 맞추기");
            match.setFont(Theme.font(Font.PLAIN, 12));
            match.setToolTipText("일지의 날짜와 시작·종료 시각을 GPX에 기록된 값으로 바꿉니다");
            match.addActionListener(e -> onMatchTime.accept(track));
            buttons.add(match, BorderLayout.CENTER);
        }
        buttons.add(remove, BorderLayout.EAST);

        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        row.add(label, BorderLayout.CENTER);
        row.add(buttons, BorderLayout.EAST);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        return row;
    }

    private static final class RouteView extends JComponent {
        List<DiaryStore.Track> tracks = List.of();

        RouteView() {
            setPreferredSize(new Dimension(360, 150));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, 150));
            setVisible(false);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.smooth(g);
            g.setColor(Theme.BACKGROUND);
            g.fillRect(0, 0, getWidth(), getHeight());
            g.setColor(Theme.LINE);
            g.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
            Theme.paintRoutes(g, tracks.stream().map(DiaryStore.Track::summary).toList(), new Rectangle(18, 18, getWidth() - 36, getHeight() - 36), 2.8f, true);
            g.dispose();
        }
    }
}
