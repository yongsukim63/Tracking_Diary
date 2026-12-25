package com.example.trackingdiary;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.ToDoubleFunction;
import javax.swing.BorderFactory;
import javax.swing.JComponent;

/** 지도 아래의 고도 그래프와 속도 그래프. 가로축(이동 거리)을 함께 쓴다. */
final class ProfilePanel extends JComponent {
    /** @param meters 여러 경로를 이어 붙인 가로축에서의 거리 */
    private record Spot(Profile.Sample sample, double meters, int track) {}

    private record Named(String name, Spot spot) {}

    private static final int LEFT = 52, RIGHT = 24;
    private static final int TOP = 32, GAP = 34, AXIS = 26;
    /** 처음 높이. 그래프를 높이거나 낮추면 이 비율대로 나눈다. */
    private static final int ELEVATION_HEIGHT = 92, SPEED_HEIGHT = 62;
    /** 위쪽 끝에서 이만큼은 끌어서 높이를 바꾸는 자리다. */
    private static final int HANDLE = 8;
    /** 그래프를 아무리 높여도 남겨 두는 지도와 단추의 높이. */
    private static final int KEEP = 220;
    /** 평지의 작은 GPS 오차가 산처럼 보이지 않도록 고도 축은 적어도 이만큼을 담는다. */
    private static final double MIN_ELEVATION_SPAN = 50;
    private static final int NAME_RANGE = 6;
    /** 경로에서 이보다 멀리 찍은 위치는 지나가지 않은 곳으로 본다. 이은 경로는 길이 없는 곳에서 조금 더 떨어질 수 있다. */
    private static final double PLACE_RANGE_M = 200, ROUTE_RANGE_M = 500;
    /** 같은 곳을 두 번 지날 때, 이만큼 더 멀어도 먼저 지나간 때를 고른다. */
    private static final double SAME_PLACE_M = 20;
    /** 고도 요약은 "고도 (m)" 제목보다 오른쪽에 적는다. */
    private static final int SUMMARY_LEFT = 90;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final Consumer<Profile.Sample> onHover;
    private GraphSettings settings = GraphSettings.DEFAULT;
    private final List<Spot> spots = new ArrayList<>();
    /** GPX에 든 지점과 지도에서 직접 찍은 위치. */
    private final List<Named> places = new ArrayList<>(), placed = new ArrayList<>();
    private double totalMeters;
    /** 고도 그래프 위에 적는 상승, 하강, 최대, 최소 고도. 고도 정보가 없으면 빈 글. */
    private String summary = "";
    private Spot highlighted;

    /** @param onHover  마우스가 가리키는 지점. 그래프를 벗어나면 null
     *  @param onResize 위쪽 끝을 끌어 높이를 다 바꾸었을 때 부른다. */
    ProfilePanel(Consumer<Profile.Sample> onHover, Consumer<GraphSettings> onResize) {
        this.onHover = onHover;
        setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.LINE));
        MouseAdapter mouse = new MouseAdapter() {
            private int fromY, fromHeight;
            private boolean resizing;

            @Override
            public void mousePressed(MouseEvent e) {
                resizing = e.getButton() == MouseEvent.BUTTON1 && e.getY() < HANDLE;
                fromY = e.getYOnScreen();
                fromHeight = getHeight();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (resizing) onResize.accept(settings);
                resizing = false;
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                boolean handle = e.getY() < HANDLE;
                setCursor(Cursor.getPredefinedCursor(handle ? Cursor.N_RESIZE_CURSOR : Cursor.DEFAULT_CURSOR));
                onHover.accept(handle ? null : sampleAt(e.getX()));
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (resizing) resizeTo(fromHeight + fromY - e.getYOnScreen());
                else onHover.accept(sampleAt(e.getX()));
            }

            @Override
            public void mouseExited(MouseEvent e) {
                onHover.accept(null);
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
    }

    void setSettings(GraphSettings next) {
        settings = next;
        revalidate();
        repaint();
    }

    GraphSettings settings() {
        return settings;
    }

    /** 전체 높이가 이만큼 되게 그래프를 높이거나 낮춘다. */
    void resizeTo(int height) {
        setSettings(settings.withScale((Math.min(height, highest()) - fixedHeight()) / (double) plotHeight()));
    }

    /** 고도와 속도 그래프의 처음 높이를 더한 것. */
    private int plotHeight() {
        return Math.max(1, (settings.elevation() ? ELEVATION_HEIGHT : 0) + (settings.speed() ? SPEED_HEIGHT : 0));
    }

    /** 제목과 눈금처럼 늘거나 줄지 않는 높이. */
    private int fixedHeight() {
        return TOP + AXIS + (settings.elevation() && settings.speed() ? GAP : 0);
    }

    /** 지도가 가려지지 않는 가장 큰 높이. */
    private int highest() {
        int room = getParent() == null ? 0 : getParent().getHeight();
        return room == 0 ? Integer.MAX_VALUE : Math.max(fixedHeight() + (int) (plotHeight() * GraphSettings.MIN), room - KEEP);
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(0, Math.min(highest(), fixedHeight() + (int) Math.round(plotHeight() * settings.scale())));
    }

    void setTracks(List<TrackPath> tracks) {
        spots.clear();
        places.clear();
        placed.clear();
        highlighted = null;
        totalMeters = 0;
        for (int i = 0; i < tracks.size(); i++) {
            Profile profile = tracks.get(i).profile();
            for (Profile.Sample s : profile.samples()) spots.add(new Spot(s, totalMeters + s.meters(), i));
            for (Profile.Mark m : profile.marks()) {
                places.add(new Named(m.name(), new Spot(m.at(), totalMeters + m.at().meters(), i)));
            }
            totalMeters += profile.meters();
        }
        summary = summarize();
        repaint();
    }

    /** 직접 찍은 위치의 이름을 가까이 지나간 곳에 적는다.
     *  @param route 위치를 차례로 이은 경로가 몇 번째인지. 이은 경로가 없으면 -1 */
    void setPlaces(List<TrackPath.Place> list, int route) {
        placed.clear();
        int from = 0;
        for (TrackPath.Place p : list) {
            int best = -1;
            double nearest = route < 0 ? PLACE_RANGE_M : ROUTE_RANGE_M;
            for (int i = from; i < spots.size(); i++) {
                double d = distance(p, spots.get(i).sample);
                if (route >= 0 && spots.get(i).track != route || d > nearest) continue;
                nearest = d;
                best = i;
            }
            if (best < 0) continue;
            if (route >= 0) { // 찍은 차례대로 지나가므로, 앞의 위치보다 뒤에서 처음 지나간 때를 고른다.
                for (int i = from; i < best; i++) {
                    if (spots.get(i).track != route || distance(p, spots.get(i).sample) > nearest + SAME_PLACE_M) continue;
                    best = i;
                    break;
                }
                from = best + 1;
            }
            String name = p.name();
            if (places.stream().noneMatch(n -> n.name.equals(name))) placed.add(new Named(name, spots.get(best)));
        }
        repaint();
    }

    private static double distance(TrackPath.Place p, Profile.Sample s) {
        double y = Math.toRadians(s.lat() - p.lat()), x = Math.toRadians(s.lon() - p.lon()) * Math.cos(Math.toRadians(p.lat()));
        return Math.hypot(x, y) * 6_371_009;
    }

    /** 그래프에 적을 지점. */
    private List<Named> names() {
        List<Named> all = new ArrayList<>(places);
        all.addAll(placed);
        return all;
    }

    /** 그래프에 적을 지점의 이름과 거리(km). */
    List<String> marks() {
        return names().stream().map(n -> String.format("%s %.1f", n.name, n.spot.meters / 1000)).toList();
    }

    private String summarize() {
        Profile.Climb climb = new Profile.Climb();
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        for (Spot s : spots) {
            if (s.sample.segmentStart()) climb.restart();
            double ele = s.sample.ele();
            if (Double.isNaN(ele)) continue;
            climb.add(ele);
            low = Math.min(low, ele);
            high = Math.max(high, ele);
        }
        return low > high ? "" : String.format("상승 %,d m    하강 %,d m    최대 %,d m    최소 %,d m",
                Math.round(climb.ascent), Math.round(climb.descent), Math.round(high), Math.round(low));
    }

    String summary() {
        return summary;
    }

    void highlight(Profile.Sample sample) {
        highlighted = null;
        for (Spot s : spots) if (s.sample == sample) highlighted = s;
        repaint();
    }

    private double x(double meters) {
        return LEFT + meters / Math.max(1, totalMeters) * (getWidth() - LEFT - RIGHT);
    }

    private Profile.Sample sampleAt(int mouseX) {
        if (mouseX < LEFT - 10 || mouseX > getWidth() - RIGHT + 10) return null;
        Spot best = null;
        for (Spot s : spots) {
            if (best == null || Math.abs(x(s.meters) - mouseX) < Math.abs(x(best.meters) - mouseX)) best = s;
        }
        return best == null ? null : best.sample;
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        Theme.smooth(g);
        g.setColor(Theme.BACKGROUND);
        g.fillRect(0, 0, getWidth(), getHeight());
        g.setColor(Theme.FAINT);
        g.fillRoundRect(getWidth() / 2 - 18, 3, 36, 3, 3, 3); // 끌어서 높이를 바꾸는 손잡이
        int plots = getHeight() - fixedHeight(), bottom = getHeight() - AXIS;
        int elevationHeight = !settings.elevation() ? 0 : settings.speed() ? plots * ELEVATION_HEIGHT / plotHeight() : plots;
        int speedHeight = plots - elevationHeight, speedTop = bottom - speedHeight;
        paintDistanceAxis(g, bottom);

        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY, fastest = 0;
        for (Spot s : spots) {
            if (!Double.isNaN(s.sample.ele())) {
                low = Math.min(low, s.sample.ele());
                high = Math.max(high, s.sample.ele());
            }
            if (!Double.isNaN(s.sample.kmh())) fastest = Math.max(fastest, s.sample.kmh());
        }
        boolean hasElevation = low <= high, hasSpeed = spots.stream().anyMatch(s -> !Double.isNaN(s.sample.kmh()));
        if (high - low < MIN_ELEVATION_SPAN) {
            low = (low + high - MIN_ELEVATION_SPAN) / 2;
            high = low + MIN_ELEVATION_SPAN;
        }
        Plot elevation = settings.elevation() ? new Plot(TOP, elevationHeight, low, high, Profile.Sample::ele) : null;
        Plot speed = settings.speed() ? new Plot(speedTop, speedHeight, 0, Math.max(1, fastest), Profile.Sample::kmh) : null;
        if (elevation != null) {
            title(g, "고도 (m)", TOP);
            if (hasElevation) elevation.paint(g);
            else empty(g, "고도 정보가 없는 기록입니다.", TOP, elevationHeight);
        }
        if (speed != null) {
            title(g, "속도 (km/h)", speedTop);
            if (hasSpeed) speed.paint(g);
            else empty(g, "시간 정보가 없어 속도를 알 수 없습니다.", speedTop, speedHeight);
        }
        if (elevation != null && hasElevation) paintPlaces(g, elevation);

        if (highlighted != null) {
            double x = x(highlighted.meters);
            g.setColor(Theme.MUTED);
            g.setStroke(new BasicStroke(1));
            g.draw(new Line2D.Double(x, TOP, x, bottom));
            for (Plot plot : new Plot[] {elevation, speed}) {
                if (plot != null) plot.dot(g, highlighted, 5, MapView.trackColor(highlighted.track));
            }
            if (elevation != null) paintValue(g, elevation, "%,.0f m");
            if (speed != null) paintValue(g, speed, "%.1f km/h");
        }
        String shown = settings.elevation() ? summary : ""; // 고도 그래프를 끄면 요약도 적지 않는다.
        paintSummary(g, shown, paintReadout(g));
        g.dispose();
    }

    /** 그래프의 커서 오른쪽에 값을 적는다. 자리가 없으면 왼쪽에 적는다. */
    private void paintValue(Graphics2D g, Plot plot, String format) {
        double value = plot.value.applyAsDouble(highlighted.sample);
        if (Double.isNaN(value)) return;
        String text = String.format(format, value);
        Dimension size = Theme.bubbleSize(g, text);
        int gap = 10, x = (int) x(highlighted.meters) + gap;
        if (x + size.width > getWidth() - 4) x -= size.width + 2 * gap;
        int y = (int) plot.y(value) - size.height / 2;
        y = Math.max(plot.top - 4, Math.min(plot.top + plot.height - size.height, y));
        Theme.paintBubble(g, text, x, y);
    }

    private static void title(Graphics2D g, String text, int top) {
        g.setFont(Theme.font(Font.BOLD, 12));
        g.setColor(Theme.TEXT);
        g.drawString(text, 12, top - 11);
    }

    private void empty(Graphics2D g, String text, int top, int height) {
        g.setFont(Theme.font(Font.PLAIN, 12));
        g.setColor(Theme.MUTED);
        g.drawString(text, (getWidth() - g.getFontMetrics().stringWidth(text)) / 2, top + height / 2 + 4);
    }

    /** 상승, 하강, 최대, 최소 고도를 가운데 위에 적는다. 오른쪽 글과 겹치면 왼쪽으로 옮긴다. */
    private void paintSummary(Graphics2D g, String summary, int right) {
        g.setFont(Theme.font(Font.BOLD, 12));
        g.setColor(Theme.TEXT);
        int width = g.getFontMetrics().stringWidth(summary);
        g.drawString(summary, Math.max(SUMMARY_LEFT, Math.min((getWidth() - width) / 2, right - 20 - width)), TOP - 11);
    }

    /** 커서가 있는 지점의 값을 오른쪽 위에 적는다.
     *  @return 적은 글의 왼쪽 끝 */
    private int paintReadout(Graphics2D g) {
        if (highlighted == null) return getWidth() - RIGHT;
        Profile.Sample s = highlighted.sample;
        List<String> parts = new ArrayList<>();
        double at = x(highlighted.meters), nearest = NAME_RANGE + 1;
        String place = null;
        for (Named p : names()) {
            double gap = Math.abs(x(p.spot.meters) - at);
            if (gap >= nearest) continue;
            nearest = gap;
            place = p.name;
        }
        if (place != null) parts.add(place);
        parts.add(String.format("%.2f km", highlighted.meters / 1000));
        if (s.time() != null) {
            // PC와 시차가 있는 곳이면 어느 나라 시각인지 함께 적는다.
            boolean same = s.time().getOffset().equals(ZoneId.systemDefault().getRules().getOffset(s.time().toInstant()));
            parts.add(TIME.format(s.time())
                    + (same ? "" : " (" + s.time().getZone().getDisplayName(TextStyle.FULL, Locale.KOREAN) + ")"));
        }
        String text = String.join("   ", parts);
        g.setFont(Theme.font(Font.BOLD, 12));
        g.setColor(Theme.TEXT);
        int x = getWidth() - RIGHT - g.getFontMetrics().stringWidth(text);
        g.drawString(text, x, TOP - 11);
        return x;
    }

    private void paintDistanceAxis(Graphics2D g, int bottom) {
        g.setFont(Theme.font(Font.PLAIN, 11));
        g.setColor(Theme.MUTED);
        FontMetrics m = g.getFontMetrics();
        double km = totalMeters / 1000;
        if (km <= 0) return;
        double step = niceStep(km / Math.max(1, (getWidth() - LEFT - RIGHT) / 90.0));
        for (int i = 0; i * step <= km + 1e-9; i++) {
            String text = number(i * step, step) + (i == 0 ? "" : " km");
            g.drawString(text, (float) (x(i * step * 1000) - m.stringWidth(text) / 2.0), bottom + 17);
        }
    }

    /** 웨이포인트를 고도선 위에 찍고, 겹치지 않는 이름만 적는다. */
    private void paintPlaces(Graphics2D g, Plot elevation) {
        List<Rectangle> occupied = new ArrayList<>();
        List<Named> names = names();
        for (Named p : names) elevation.dot(g, p.spot, 3.5, MapView.WAYPOINT);
        g.setFont(Theme.font(Font.PLAIN, 11));
        FontMetrics m = g.getFontMetrics();
        for (Named p : names) {
            if (Double.isNaN(p.spot.sample.ele())) continue;
            int w = m.stringWidth(p.name), h = m.getHeight();
            int x = (int) Math.max(LEFT, Math.min(getWidth() - RIGHT - w, x(p.spot.meters) - w / 2.0));
            double line = elevation.y(p.spot.sample.ele()); // 이름 폭 안에서 선이 가장 높은 곳
            for (Spot s : spots) {
                double at = x(s.meters);
                if (at >= x && at <= x + w && !Double.isNaN(s.sample.ele())) {
                    line = Math.min(line, elevation.y(s.sample.ele()));
                }
            }
            // 선 바로 위가 막혔으면 한 줄씩 올려 보고, 그래도 없으면 선 아래에 적는다.
            int above = (int) line - 6 - h, below = (int) elevation.y(p.spot.sample.ele()) + 6;
            int y = Integer.MIN_VALUE;
            for (int at : new int[] {above, above - h, above - 2 * h, below}) {
                Rectangle box = new Rectangle(x - 4, at, w + 8, h);
                if (at < TOP - 8 || at + h > elevation.top + elevation.height || occupied.stream().anyMatch(box::intersects)) continue;
                occupied.add(box);
                y = at;
                break;
            }
            if (y == Integer.MIN_VALUE) continue;
            if (y < above) { // 떨어져 적은 이름은 지점과 가는 선으로 잇는다.
                double at = x(p.spot.meters);
                g.setColor(Theme.FAINT);
                g.setStroke(new BasicStroke(1));
                g.draw(new Line2D.Double(at, y + h, at, elevation.y(p.spot.sample.ele()) - 4));
            }
            MapView.outlined(g, p.name, x, y + m.getAscent(), Theme.TEXT);
        }
    }

    /** 1, 2, 5로 시작하는 눈금 간격 가운데 {@code least} 이상인 가장 작은 것. */
    static double niceStep(double least) {
        double unit = Math.pow(10, Math.floor(Math.log10(least)));
        for (int factor : new int[] {1, 2, 5}) if (factor * unit >= least * (1 - 1e-9)) return factor * unit;
        return 10 * unit;
    }

    private static String number(double value, double step) {
        int decimals = (int) Math.max(0, Math.ceil(-Math.log10(step) - 1e-9));
        return String.format("%,." + decimals + "f", value);
    }

    /** 세로축 하나를 가진 선 그래프. 축 끝은 눈금에 맞춰 넓힌다. */
    private final class Plot {
        final int top, height;
        final double step, low, high;
        final ToDoubleFunction<Profile.Sample> value;

        Plot(int top, int height, double low, double high, ToDoubleFunction<Profile.Sample> value) {
            this.top = top;
            this.height = height;
            this.value = value;
            step = niceStep((high - low) / (height / 28.0));
            this.low = Math.floor(low / step) * step;
            this.high = Math.ceil(high / step) * step;
        }

        double y(double v) {
            return top + height * (high - v) / (high - low);
        }

        void paint(Graphics2D g) {
            g.setFont(Theme.font(Font.PLAIN, 11));
            FontMetrics m = g.getFontMetrics();
            g.setStroke(new BasicStroke(1));
            for (int i = 0; low + i * step <= high + step / 2; i++) {
                double v = low + i * step;
                g.setColor(Theme.LINE);
                g.draw(new Line2D.Double(LEFT, y(v), getWidth() - RIGHT, y(v)));
                g.setColor(Theme.MUTED);
                String text = number(v, step);
                g.drawString(text, LEFT - 8 - m.stringWidth(text), (float) y(v) + 4);
            }
            // 기록이 끊긴 곳과 경로가 바뀌는 곳에서는 선을 잇지 않는다.
            Path2D line = new Path2D.Double();
            Spot first = null, last = null;
            for (Spot s : spots) {
                if (s.sample.segmentStart()) {
                    stroke(g, line, first, last);
                    line = new Path2D.Double();
                    first = null;
                }
                double v = value.applyAsDouble(s.sample);
                if (Double.isNaN(v)) continue;
                if (first == null) {
                    first = s;
                    line.moveTo(x(s.meters), y(v));
                } else {
                    line.lineTo(x(s.meters), y(v));
                }
                last = s;
            }
            stroke(g, line, first, last);
        }

        private void stroke(Graphics2D g, Path2D line, Spot first, Spot last) {
            if (first == null) return;
            Color color = MapView.trackColor(first.track);
            Path2D area = new Path2D.Double(line);
            area.lineTo(x(last.meters), top + height);
            area.lineTo(x(first.meters), top + height);
            area.closePath();
            g.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 28));
            g.fill(area);
            g.setColor(color);
            g.setStroke(new BasicStroke(2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(line);
        }

        void dot(Graphics2D g, Spot spot, double radius, Color color) {
            double v = value.applyAsDouble(spot.sample);
            if (Double.isNaN(v)) return;
            Ellipse2D dot = new Ellipse2D.Double(x(spot.meters) - radius, y(v) - radius, radius * 2, radius * 2);
            g.setColor(color);
            g.fill(dot);
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(1.5f));
            g.draw(dot);
        }
    }
}
