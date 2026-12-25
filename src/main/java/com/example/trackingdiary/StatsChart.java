package com.example.trackingdiary;

import java.awt.BasicStroke;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.function.ToDoubleFunction;
import javax.accessibility.AccessibleContext;
import javax.swing.JComponent;
import javax.swing.Scrollable;

/** 구간마다 막대 하나를 그린다. 구간이 많으면 옆으로 넓어져 스크롤된다. */
final class StatsChart extends JComponent implements Scrollable {
    enum Measure {
        DISTANCE("거리", "km", false, b -> b.km()),
        TIME("시간", "시간", false, b -> b.time().toMinutes() / 60.0),
        COUNT("횟수", "회", true, b -> b.count());

        final String label;
        final String unit;
        final boolean whole;
        final ToDoubleFunction<Stats.Bucket> value;

        Measure(String label, String unit, boolean whole, ToDoubleFunction<Stats.Bucket> value) {
            this.label = label;
            this.unit = unit;
            this.whole = whole;
            this.value = value;
        }

        String text(double value) {
            return switch (this) {
                case DISTANCE -> kilometers(value);
                case TIME -> hours(Duration.ofMinutes(Math.round(value * 60)));
                case COUNT -> String.format(Locale.ROOT, "%.1f회", value);
            };
        }

        String text(Stats.Bucket b) {
            return switch (this) {
                case DISTANCE -> kilometers(b.km());
                case TIME -> hours(b.time());
                case COUNT -> b.count() + "회";
            };
        }
    }

    private static final int TOP = 34, BOTTOM = 46, MIN_SLOT = 12, CLUB_SLOT = 84, MAX_BAR = 24, AXIS = 56;
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("M/d");
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("yyyy.M.d.(E)", Locale.KOREAN);

    private List<Stats.Bucket> buckets = List.of();
    private Stats.Unit unit = Stats.Unit.MONTH;
    private Measure measure = Measure.DISTANCE;
    /** 막대 위에 겹쳐 그릴 이동평균. 모르는 구간은 NaN이고, 그리지 않으면 null. */
    private double[] average;
    private int hovered = -1;
    /** 가로로 스크롤해도 남아 있는 눈금 글자. */
    final JComponent axis = new JComponent() {
        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.smooth(g);
            g.setColor(Theme.BACKGROUND);
            g.fillRect(0, 0, getWidth(), getHeight());
            g.setFont(Theme.font(Font.PLAIN, 12));
            g.setColor(Theme.MUTED);
            FontMetrics m = g.getFontMetrics();
            g.drawString("(" + measure.unit + ")", 8, 16);
            if (hasData()) {
                double step = Stats.step(max(), measure.whole);
                for (int i = 0; i * step <= top() + step / 1000; i++) {
                    String text = step < 1 ? String.format(Locale.ROOT, "%.1f", i * step) : String.format(Locale.ROOT, "%,.0f", i * step);
                    g.drawString(text, getWidth() - 8 - m.stringWidth(text), (int) y(i * step) + 4);
                }
            }
            g.dispose();
        }
    };

    StatsChart() {
        axis.setPreferredSize(new Dimension(AXIS, 10));
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                hover(e.getY() < getHeight() - BOTTOM ? (int) (e.getX() / slot()) : -1);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover(-1);
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
    }

    @Override
    public AccessibleContext getAccessibleContext() {
        if (accessibleContext == null) accessibleContext = new AccessibleJComponent() {};
        return accessibleContext;
    }

    static String kilometers(double km) {
        return String.format(Locale.ROOT, "%,.1f km", km);
    }

    static String hours(Duration time) {
        return time.isZero() ? "0분" : DiaryWriter.duration(time);
    }

    static String averageName(Stats.Unit unit) {
        return Stats.window(unit) + switch (unit) {
            case DAY -> "일";
            case WEEK -> "주";
            default -> "개월";
        } + " 평균";
    }

    static String period(Stats.Bucket b, Stats.Unit unit) {
        if (b.name() != null) return b.name();
        if (unit == Stats.Unit.DAY) return FULL.format(b.from());
        if (unit == Stats.Unit.MONTH && b.from().getDayOfMonth() == 1 && b.to().equals(b.to().withDayOfMonth(b.to().lengthOfMonth()))) {
            return b.from().getYear() + "년 " + b.from().getMonthValue() + "월";
        }
        return FULL.format(b.from()) + " ~ " + FULL.format(b.to());
    }

    void show(List<Stats.Bucket> buckets, Stats.Unit unit, Measure measure, double[] average) {
        this.average = average;
        this.buckets = buckets;
        this.unit = unit;
        this.measure = measure;
        hovered = -1;
        getAccessibleContext().setAccessibleName(unit.label + " " + measure.label + " 막대그래프");
        revalidate();
        repaint();
        axis.repaint();
    }

    private void hover(int index) {
        int next = index >= 0 && index < buckets.size() ? index : -1;
        if (next == hovered) return;
        hovered = next;
        repaint();
    }

    private boolean hasData() {
        return buckets.stream().anyMatch(b -> measure.value.applyAsDouble(b) > 0);
    }

    private double max() {
        double max = buckets.stream().mapToDouble(measure.value).max().orElse(0);
        if (average != null) for (double a : average) if (a > max) max = a; // 기간 앞의 기록 때문에 막대보다 높을 수 있다.
        return max;
    }

    /** 가장 높은 눈금. */
    private double top() {
        double step = Stats.step(max(), measure.whole);
        return Math.ceil(max() / step - 1e-9) * step;
    }

    private double y(double value) {
        return getHeight() - BOTTOM - value / top() * (getHeight() - TOP - BOTTOM);
    }

    private double slot() {
        return buckets.isEmpty() ? 1 : (double) getWidth() / buckets.size();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        Theme.smooth(g);
        g.setColor(Theme.BACKGROUND);
        g.fillRect(0, 0, getWidth(), getHeight());
        g.setFont(Theme.font(Font.PLAIN, 12));
        Rectangle view = getVisibleRect();
        if (!hasData()) {
            String text = "이 기간에 기록한 " + measure.label + (measure == Measure.TIME ? "이" : "가") + " 없습니다.";
            g.setFont(Theme.font(Font.PLAIN, 14));
            g.setColor(Theme.MUTED);
            g.drawString(text, view.x + (view.width - g.getFontMetrics().stringWidth(text)) / 2, getHeight() / 2);
            g.dispose();
            return;
        }
        double step = Stats.step(max(), measure.whole);
        g.setColor(Theme.LINE);
        g.setStroke(new BasicStroke(1));
        for (int i = 0; i * step <= top() + step / 1000; i++) {
            int y = (int) y(i * step);
            g.drawLine(view.x, y, view.x + view.width, y);
        }
        double slot = slot(), width = Math.max(3, Math.min(MAX_BAR, slot - Math.max(2, slot * 0.3)));
        int best = 0;
        for (int i = 0; i < buckets.size(); i++) {
            double value = measure.value.applyAsDouble(buckets.get(i));
            if (value > measure.value.applyAsDouble(buckets.get(best))) best = i;
            double x = i * slot + (slot - width) / 2;
            if (value <= 0 || x > view.x + view.width || x + width < view.x) continue;
            g.setColor(i == hovered ? Theme.ACCENT.darker() : Theme.ACCENT);
            g.fill(bar(x, Math.min(y(value), y(0) - 1), width, y(0)));
        }
        if (average != null) paintAverage(g, slot);
        if (unit == Stats.Unit.CLUB) paintClubs(g, slot);
        else paintDates(g, slot);
        if (hovered >= 0) {
            paintTip(g, view, slot);
        } else if (unit != Stats.Unit.CLUB) { // 숫자를 막대마다 적지 않고 가장 큰 값만 적는다.
            String text = "최고 " + measure.text(buckets.get(best));
            FontMetrics m = g.getFontMetrics();
            double x = best * slot + (slot - m.stringWidth(text)) / 2;
            g.setColor(Theme.TEXT);
            g.drawString(text, (int) Math.max(2, Math.min(getWidth() - m.stringWidth(text) - 2, x)),
                    (int) y(measure.value.applyAsDouble(buckets.get(best))) - 7);
        }
        g.dispose();
    }

    /** 위쪽 모서리만 둥근 막대. */
    private static Path2D bar(double x, double top, double width, double bottom) {
        double r = Math.min(4, Math.min(width / 2, bottom - top));
        Path2D bar = new Path2D.Double();
        bar.moveTo(x, bottom);
        bar.lineTo(x, top + r);
        bar.quadTo(x, top, x + r, top);
        bar.lineTo(x + width - r, top);
        bar.quadTo(x + width, top, x + width, top + r);
        bar.lineTo(x + width, bottom);
        bar.closePath();
        return bar;
    }

    /** 막대 위에서도 보이게 흰 테두리를 두른 곡선. */
    private void paintAverage(Graphics2D g, double slot) {
        Path2D curve = curve(average, slot);
        Graphics2D line = (Graphics2D) g.create();
        line.setColor(Theme.BACKGROUND);
        line.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        line.draw(curve);
        line.setColor(Theme.TEXT);
        line.setStroke(new BasicStroke(2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        line.draw(curve);
        if (hovered >= 0 && !Double.isNaN(average[hovered])) {
            double x = (hovered + 0.5) * slot, y = y(average[hovered]);
            line.setColor(Theme.BACKGROUND);
            line.fill(new Ellipse2D.Double(x - 6, y - 6, 12, 12));
            line.setColor(Theme.TEXT);
            line.fill(new Ellipse2D.Double(x - 4, y - 4, 8, 8));
        }
        line.dispose();
    }

    /** 모든 값을 지나는 부드러운 곡선. 이웃한 두 값의 범위를 벗어나 출렁이지 않는다. */
    private Path2D curve(double[] values, double slot) {
        Path2D curve = new Path2D.Double();
        for (int i = 0; i < values.length; i++) {
            if (Double.isNaN(values[i])) continue;
            double x = (i + 0.5) * slot;
            if (i == 0 || Double.isNaN(values[i - 1])) {
                curve.moveTo(x, y(values[i]));
                continue;
            }
            curve.curveTo(x - slot * 2 / 3, y(values[i - 1] + slope(values, i - 1) / 3),
                    x - slot / 3, y(values[i] - slope(values, i) / 3), x, y(values[i]));
        }
        return curve;
    }

    /** 그 값에서의 기울기. 양옆의 방향이 다르면 봉우리나 골이므로 0이다. */
    private static double slope(double[] values, int i) {
        if (i == 0 || i == values.length - 1) return 0;
        double before = values[i] - values[i - 1], after = values[i + 1] - values[i];
        return before * after > 0 ? 2 * before * after / (before + after) : 0; // NaN이 끼면 0이다.
    }

    /** 소속은 몇 개 되지 않으므로 이름과 값을 막대마다 적는다. */
    private void paintClubs(Graphics2D g, double slot) {
        FontMetrics m = g.getFontMetrics();
        for (int i = 0; i < buckets.size(); i++) {
            Stats.Bucket b = buckets.get(i);
            double center = (i + 0.5) * slot;
            String name = b.name();
            while (name.length() > 2 && m.stringWidth(name) > slot - 6) name = name.substring(0, name.length() - 2) + "…";
            g.setColor(Theme.TEXT);
            g.drawString(name, (int) (center - m.stringWidth(name) / 2.0), getHeight() - BOTTOM + 18);
            if (hovered >= 0) continue; // 풍선말과 겹치지 않게 한다.
            String value = measure.text(b);
            g.drawString(value, (int) (center - m.stringWidth(value) / 2.0), (int) y(measure.value.applyAsDouble(b)) - 7);
        }
    }

    /** 겹치지 않을 만큼만 날짜를 적고, 해가 바뀌는 곳에는 아래에 연도를 적는다. */
    private void paintDates(Graphics2D g, double slot) {
        FontMetrics m = g.getFontMetrics();
        int every = (int) Math.max(1, Math.ceil((m.stringWidth("12/30") + 14) / slot));
        int year = 0;
        double yearEnd = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < buckets.size(); i += every) {
            LocalDate from = buckets.get(i).from();
            String text = unit == Stats.Unit.MONTH ? from.getMonthValue() + "월" : SHORT.format(from);
            double center = (i + 0.5) * slot;
            g.setColor(Theme.MUTED);
            // 양 끝 날짜가 잘리지 않게 안쪽으로 당긴다.
            double left = Math.min(getWidth() - m.stringWidth(text) - 2, center - m.stringWidth(text) / 2.0);
            g.drawString(text, (int) Math.max(2, left), getHeight() - BOTTOM + 18);
            if (from.getYear() == year || center - 18 < yearEnd) continue;
            year = from.getYear();
            String label = year + "년";
            int x = (int) Math.max(2, center - m.stringWidth(label) / 2.0);
            g.setColor(Theme.TEXT);
            g.drawString(label, x, getHeight() - BOTTOM + 36);
            yearEnd = x + m.stringWidth(label) + 8;
        }
    }

    private void paintTip(Graphics2D g, Rectangle view, double slot) {
        Stats.Bucket b = buckets.get(hovered);
        String text = period(b, unit) + "   " + kilometers(b.km()) + " · " + hours(b.time()) + " · " + b.count() + "회";
        if (average != null && !Double.isNaN(average[hovered])) {
            text += "   " + averageName(unit) + " " + measure.text(average[hovered]);
        }
        Dimension size = Theme.bubbleSize(g, text);
        double center = (hovered + 0.5) * slot;
        int x = (int) Math.max(view.x + 4, Math.min(view.x + view.width - size.width - 4, center - size.width / 2.0));
        double value = measure.value.applyAsDouble(b);
        Theme.paintBubble(g, text, x, Math.max(2, (int) y(value) - size.height - 8));
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(buckets.size() * (unit == Stats.Unit.CLUB ? CLUB_SLOT : MIN_SLOT), 320);
    }

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return new Dimension(700, 320);
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
        return 60;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
        return visible.width - 60;
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return getParent().getWidth() >= getPreferredSize().width;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return true;
    }
}
