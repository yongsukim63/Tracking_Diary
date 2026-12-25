package com.example.trackingdiary;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.KeyStroke;

/** 한 달 달력. 기록이 있는 날에는 경로 모양, 거리, 사진, 제목을 보여 준다. */
final class CalendarPanel extends JComponent {
    private static final int HEADER = 32;
    private static final String[] DAYS = {"일", "월", "화", "수", "목", "금", "토"};

    private final Consumer<LocalDate> onSelect;
    private final Runnable onWrite;
    private LocalDate selected = LocalDate.now();
    private Map<LocalDate, DayRecord> records = Map.of();
    /** 마지막으로 한 번 클릭한 날짜. */
    private LocalDate pressed;

    /** @param onSelect 날짜를 한 번 클릭했을 때 부른다.
     *  @param onOpenMap 경로나 위치가 있는 날짜를 두 번 클릭했을 때 부른다.
     *  @param onWrite 그런 것이 없는 날짜를 두 번 클릭했을 때 부른다. */
    CalendarPanel(Consumer<LocalDate> onSelect, Runnable onOpenMap, Runnable onWrite) {
        this.onSelect = onSelect;
        this.onWrite = onWrite;
        setPreferredSize(new Dimension(780, 640));
        setMinimumSize(new Dimension(420, 360));
        setFocusable(true);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                requestFocusInWindow();
                LocalDate date = dateAt(e.getX(), e.getY());
                if (date == null) return;
                if (e.getClickCount() != 2) {
                    onSelect.accept(date);
                    pressed = date;
                    return;
                }
                // 옆 달의 날짜를 누르면 첫 클릭에 달력이 바뀌므로, 두 번째 클릭은 자리가 아니라 처음 고른 날짜로 본다.
                if (!selected.equals(pressed)) return;
                if (hasMap(records.get(selected))) onOpenMap.run();
                else CalendarPanel.this.onWrite.run();
            }
        });
        setToolTipText(""); // 툴팁 사용. 내용은 getToolTipText에서 정한다.
        getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "map");
        getActionMap().put("map", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                onOpenMap.run();
            }
        });
        bind("LEFT", -1);
        bind("RIGHT", 1);
        bind("UP", -7);
        bind("DOWN", 7);
    }

    private void bind(String key, int days) {
        getInputMap().put(KeyStroke.getKeyStroke(key), key);
        getActionMap().put(key, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                onSelect.accept(selected.plusDays(days));
            }
        });
    }

    void show(LocalDate selected, Map<LocalDate, DayRecord> records) {
        this.selected = selected;
        this.records = records;
        repaint();
    }

    /** 달력 첫 칸(그 달 1일이 속한 주의 일요일). */
    private LocalDate firstCell() {
        LocalDate first = selected.withDayOfMonth(1);
        return first.minusDays(first.getDayOfWeek().getValue() % 7);
    }

    private int weeks() {
        LocalDate first = selected.withDayOfMonth(1);
        return (first.getDayOfWeek().getValue() % 7 + first.lengthOfMonth() + 6) / 7;
    }

    private Rectangle cell(int index) {
        int column = index % 7, row = index / 7, rows = weeks();
        int bodyHeight = getHeight() - HEADER;
        int x = column * getWidth() / 7, y = HEADER + row * bodyHeight / rows;
        return new Rectangle(x, y, (column + 1) * getWidth() / 7 - x, HEADER + (row + 1) * bodyHeight / rows - y);
    }

    private LocalDate dateAt(int x, int y) {
        for (int i = 0; i < weeks() * 7; i++) {
            if (cell(i).contains(x, y)) return firstCell().plusDays(i);
        }
        return null;
    }

    private static Rectangle routeArea(Rectangle cell) {
        return new Rectangle(cell.x + 14, cell.y + 36, cell.width - 28, cell.height - 36 - 30);
    }

    /** 마우스가 지도로 이어지는 경로나 핀 그림 위에 있는지. */
    private boolean onRoute(MouseEvent e) {
        for (int i = 0; i < weeks() * 7; i++) {
            if (!routeArea(cell(i)).contains(e.getPoint())) continue;
            LocalDate date = firstCell().plusDays(i);
            return date.getMonth() == selected.getMonth() && hasMap(records.get(date));
        }
        return false;
    }

    private static boolean hasMap(DayRecord record) {
        return record != null && (!record.summaries().isEmpty() || !record.places().isEmpty());
    }

    /** 경로도 사진도 없는 날에는 찍어 둔 위치를 핀으로 알린다. */
    private static boolean showsPin(DayRecord record) {
        return record.summaries().isEmpty() && record.photos().isEmpty() && !record.places().isEmpty();
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        return onRoute(e) ? "두 번 클릭하면 지도에서 봅니다" : null;
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        Theme.smooth(g);
        g.setColor(Theme.BACKGROUND);
        g.fillRect(0, 0, getWidth(), getHeight());

        g.setFont(Theme.font(Font.PLAIN, 13));
        for (int i = 0; i < 7; i++) {
            Rectangle r = cell(i);
            g.setColor(dayColor(i, Theme.MUTED));
            g.drawString(DAYS[i], r.x + 10, 21);
        }
        LocalDate first = firstCell();
        for (int i = 0; i < weeks() * 7; i++) {
            paintDay((Graphics2D) g.create(), first.plusDays(i), i % 7, cell(i));
        }
        g.dispose();
    }

    private static Color dayColor(int column, Color weekday) {
        return column == 0 ? Theme.SUNDAY : column == 6 ? Theme.SATURDAY : weekday;
    }

    private void paintDay(Graphics2D g, LocalDate date, int column, Rectangle r) {
        g.clip(r);
        boolean inMonth = YearMonth.from(date).equals(YearMonth.from(selected));
        if (date.equals(selected)) {
            g.setColor(Theme.SELECTED);
            g.fill(r);
        }
        g.setColor(Theme.LINE);
        g.drawLine(r.x, r.y, r.x + r.width, r.y);
        if (column > 0) g.drawLine(r.x, r.y, r.x, r.y + r.height);

        boolean today = date.equals(LocalDate.now());
        String number = String.valueOf(date.getDayOfMonth());
        g.setFont(Theme.font(today ? Font.BOLD : Font.PLAIN, 14));
        FontMetrics numberMetrics = g.getFontMetrics();
        if (today) {
            int w = Math.max(24, numberMetrics.stringWidth(number) + 10);
            g.setColor(Theme.ACCENT);
            g.fillRoundRect(r.x + 5, r.y + 5, w, 24, 24, 24);
            g.setColor(Color.WHITE);
            g.drawString(number, r.x + 5 + (w - numberMetrics.stringWidth(number)) / 2, r.y + 22);
        } else {
            g.setColor(inMonth ? dayColor(column, Theme.TEXT) : Theme.FAINT);
            g.drawString(number, r.x + 10, r.y + 22);
        }

        DayRecord record = inMonth ? records.get(date) : null;
        if (record != null) {
            List<TrackSummary> tracks = record.summaries();
            if (record.distanceM() > 0) {
                g.setFont(Theme.font(Font.BOLD, 13));
                String distance = DiaryWriter.distance(record.distanceM());
                g.setColor(Theme.ACCENT);
                g.drawString(distance, r.x + r.width - 9 - g.getFontMetrics().stringWidth(distance), r.y + 22);
            }
            if (!tracks.isEmpty()) Theme.paintRoutes(g, tracks, routeArea(r), 1.8f, false);
            paintPhoto(g, record, routeArea(r));
            if (showsPin(record)) {
                Rectangle area = routeArea(r);
                double radius = Math.min(9, area.height / 3.5);
                if (radius > 2) Theme.paintPin(g, area.getCenterX(), area.getCenterY() + radius * 1.5, radius);
            }
            g.setFont(Theme.font(Font.PLAIN, 12));
            g.setColor(Theme.TEXT);
            g.drawString(fit(record.headline(), g.getFontMetrics(), r.width - 18), r.x + 10, r.y + r.height - 10);
        }
        if (date.equals(selected) && isFocusOwner()) {
            g.setColor(Theme.ACCENT);
            g.drawRect(r.x + 1, r.y + 1, r.width - 3, r.height - 3);
        }
        g.dispose();
    }

    /** 그날의 첫 사진. 경로가 있으면 경로를 가리지 않게 구석에 작게 그린다. */
    private static void paintPhoto(Graphics2D g, DayRecord record, Rectangle area) {
        BufferedImage image = record.photos().isEmpty() ? null : Photos.cached(record.photos().get(0));
        if (image == null || area.width < 20 || area.height < 20) return;
        Rectangle box = area;
        if (!record.summaries().isEmpty()) {
            if (area.width < 75) return;
            int size = Math.min(30, area.height);
            box = new Rectangle(area.x + area.width + 6 - size, area.y + area.height - size, size, size);
        }
        PhotoStrip.paintCover(g, image, box);
    }

    private static String fit(String text, FontMetrics metrics, int width) {
        if (metrics.stringWidth(text) <= width) return text;
        int end = text.length();
        while (end > 0 && metrics.stringWidth(text.substring(0, end) + "…") > width) {
            end = text.offsetByCodePoints(end, -1);
        }
        return text.substring(0, end) + "…";
    }
}
