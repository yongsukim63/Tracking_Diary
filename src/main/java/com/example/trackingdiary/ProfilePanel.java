package com.example.trackingdiary;

import java.awt.BasicStroke;
import java.awt.Color;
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
    private static final int ELEVATION_TOP = 32, ELEVATION_HEIGHT = 92;
    private static final int SPEED_TOP = ELEVATION_TOP + ELEVATION_HEIGHT + 34, SPEED_HEIGHT = 62;
    private static final int BOTTOM = SPEED_TOP + SPEED_HEIGHT;
    /** 평지의 작은 GPS 오차가 산처럼 보이지 않도록 고도 축은 적어도 이만큼을 담는다. */
    private static final double MIN_ELEVATION_SPAN = 50;
    private static final int NAME_RANGE = 6;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final Consumer<Profile.Sample> onHover;
    private final List<Spot> spots = new ArrayList<>();
    private final List<Named> places = new ArrayList<>();
    private double totalMeters;
    private Spot highlighted;

    /** @param onHover 마우스가 가리키는 지점. 그래프를 벗어나면 null */
    ProfilePanel(Consumer<Profile.Sample> onHover) {
        this.onHover = onHover;
        setPreferredSize(new Dimension(0, BOTTOM + 26));
        setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.LINE));
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                onHover.accept(sampleAt(e.getX()));
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                mouseMoved(e);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                onHover.accept(null);
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
    }

    void setTracks(List<TrackPath> tracks) {
        spots.clear();
        places.clear();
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
        repaint();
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
        paintDistanceAxis(g);

        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY, fastest = 0;
        for (Spot s : spots) {
            if (!Double.isNaN(s.sample.ele())) {
                low = Math.min(low, s.sample.ele());
                high = Math.max(high, s.sample.ele());
            }
            if (!Double.isNaN(s.sample.kmh())) fastest = Math.max(fastest, s.sample.kmh());
        }
        boolean hasElevation = low <= high;
        if (high - low < MIN_ELEVATION_SPAN) {
            low = (low + high - MIN_ELEVATION_SPAN) / 2;
            high = low + MIN_ELEVATION_SPAN;
        }
        Plot elevation = new Plot(ELEVATION_TOP, ELEVATION_HEIGHT, low, high, Profile.Sample::ele);
        Plot speed = new Plot(SPEED_TOP, SPEED_HEIGHT, 0, Math.max(1, fastest), Profile.Sample::kmh);
        title(g, "고도 (m)", ELEVATION_TOP);
        title(g, "속도 (km/h)", SPEED_TOP);
        if (hasElevation) elevation.paint(g);
        else empty(g, "고도 정보가 없는 기록입니다.", ELEVATION_TOP, ELEVATION_HEIGHT);
        if (spots.stream().anyMatch(s -> !Double.isNaN(s.sample.kmh()))) speed.paint(g);
        else empty(g, "시간 정보가 없어 속도를 알 수 없습니다.", SPEED_TOP, SPEED_HEIGHT);
        if (hasElevation) paintPlaces(g, elevation);

        if (highlighted != null) {
            double x = x(highlighted.meters);
            g.setColor(Theme.MUTED);
            g.setStroke(new BasicStroke(1));
            g.draw(new Line2D.Double(x, ELEVATION_TOP, x, BOTTOM));
            elevation.dot(g, highlighted, 5, MapView.trackColor(highlighted.track));
            speed.dot(g, highlighted, 5, MapView.trackColor(highlighted.track));
            paintValue(g, elevation, "%,.0f m");
            paintValue(g, speed, "%.1f km/h");
        }
        paintReadout(g);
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

    /** 가리키는 지점의 값을 오른쪽 위에 적는다. */
    private void paintReadout(Graphics2D g) {
        String text = "그래프나 지도의 경로에 마우스를 올리면 그 지점의 값이 나옵니다.";
        if (highlighted != null) {
            Profile.Sample s = highlighted.sample;
            List<String> parts = new ArrayList<>();
            double x = x(highlighted.meters), nearest = NAME_RANGE + 1;
            String place = null;
            for (Named p : places) {
                double gap = Math.abs(x(p.spot.meters) - x);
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
            text = String.join("   ", parts);
        }
        g.setFont(Theme.font(highlighted == null ? Font.PLAIN : Font.BOLD, 12));
        g.setColor(highlighted == null ? Theme.MUTED : Theme.TEXT);
        g.drawString(text, getWidth() - RIGHT - g.getFontMetrics().stringWidth(text), ELEVATION_TOP - 11);
    }

    private void paintDistanceAxis(Graphics2D g) {
        g.setFont(Theme.font(Font.PLAIN, 11));
        g.setColor(Theme.MUTED);
        FontMetrics m = g.getFontMetrics();
        double km = totalMeters / 1000;
        if (km <= 0) return;
        double step = niceStep(km / Math.max(1, (getWidth() - LEFT - RIGHT) / 90.0));
        for (int i = 0; i * step <= km + 1e-9; i++) {
            String text = number(i * step, step) + (i == 0 ? "" : " km");
            g.drawString(text, (float) (x(i * step * 1000) - m.stringWidth(text) / 2.0), BOTTOM + 17);
        }
    }

    /** 웨이포인트를 고도선 위에 찍고, 겹치지 않는 이름만 적는다. */
    private void paintPlaces(Graphics2D g, Plot elevation) {
        List<Rectangle> occupied = new ArrayList<>();
        for (Named p : places) elevation.dot(g, p.spot, 3.5, MapView.WAYPOINT);
        g.setFont(Theme.font(Font.PLAIN, 11));
        FontMetrics m = g.getFontMetrics();
        for (Named p : places) {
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
            int y = (int) line - 6 - h;
            Rectangle box = new Rectangle(x - 4, y, w + 8, h);
            if (y < ELEVATION_TOP - 8 || occupied.stream().anyMatch(box::intersects)) continue;
            occupied.add(box);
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
