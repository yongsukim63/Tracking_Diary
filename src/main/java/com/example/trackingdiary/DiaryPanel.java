package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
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
    private final UndoManager undo = new UndoManager();
    private final PhotoStrip photos;
    private final RouteView routeView = new RouteView();
    private final JPanel trackList = new JPanel();
    private final Consumer<DiaryStore.Track> onRemove;
    private final Consumer<List<DiaryStore.Track>> onOpenMap;
    private List<DiaryStore.Track> tracks = List.of();
    private boolean loading;

    DiaryPanel(Runnable onEdit, Consumer<DiaryStore.Track> onRemove,
               Consumer<List<DiaryStore.Track>> onOpenMap, Runnable onAddPhotos, IntConsumer onOpenPhoto) {
        super(new BorderLayout(0, 12));
        this.onRemove = onRemove;
        this.onOpenMap = onOpenMap;
        setBackground(Theme.PANEL);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 1, 0, 0, Theme.LINE),
                BorderFactory.createEmptyBorder(18, 20, 14, 20)));
        setPreferredSize(new Dimension(400, 640));

        title.setFont(Theme.font(Font.BOLD, 20));
        title.setForeground(Theme.TEXT);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        routeView.setAlignmentX(Component.LEFT_ALIGNMENT);
        routeView.setToolTipText("클릭하면 지도에서 봅니다");
        onClick(routeView, () -> onOpenMap.accept(tracks));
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
        photos = new PhotoStrip(onAddPhotos, () -> onOpenMap.accept(tracks), onOpenPhoto);
        photos.setAlignmentX(Component.LEFT_ALIGNMENT);
        top.add(photos);
        add(top, BorderLayout.NORTH);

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
        JLabel heading = new JLabel("일기");
        heading.setFont(Theme.font(Font.BOLD, 14));
        heading.setForeground(Theme.TEXT);
        JPanel writing = new JPanel(new BorderLayout(0, 6));
        writing.setOpaque(false);
        writing.add(heading, BorderLayout.NORTH);
        writing.add(scroll, BorderLayout.CENTER);
        add(writing, BorderLayout.CENTER);

        status.setFont(Theme.font(Font.PLAIN, 12));
        status.setForeground(Theme.MUTED);
        add(status, BorderLayout.SOUTH);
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

    void showRecord(DayRecord record) {
        tracks = record.tracks();
        routeView.tracks = record.summaries();
        routeView.setVisible(!routeView.tracks.isEmpty());
        trackList.removeAll();
        for (DiaryStore.Track track : record.tracks()) trackList.add(trackRow(track));
        photos.show(record.photos());
        revalidate();
        repaint();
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

    private JComponent trackRow(DiaryStore.Track track) {
        TrackSummary t = track.summary();
        String text;
        if (t == null) {
            text = track.file().getFileName() + " (읽을 수 없음)";
        } else {
            text = t.activity().label + "  " + DiaryWriter.distance(t.distanceM());
            if (!t.elapsed().isZero()) text += "  " + DiaryWriter.duration(t.elapsed());
            if (t.maxEle() != null) text += "  상승 " + Math.round(t.ascentM()) + "m";
        }
        JLabel label = new JLabel(text);
        label.putClientProperty("html.disable", true);
        label.setFont(Theme.font(Font.PLAIN, 13));
        label.setForeground(Theme.TEXT);
        String detail = track.file().getFileName().toString();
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

        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        row.add(label, BorderLayout.CENTER);
        row.add(remove, BorderLayout.EAST);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        return row;
    }

    private static final class RouteView extends JComponent {
        List<TrackSummary> tracks = List.of();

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
            Theme.paintRoutes(g, tracks, new Rectangle(18, 18, getWidth() - 36, getHeight() - 36), 2.8f, true);
            g.dispose();
        }
    }
}
