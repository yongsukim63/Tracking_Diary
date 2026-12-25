package com.example.trackingdiary;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.util.List;

/** 색, 글꼴, 경로 그리기 등 화면 공통 요소. */
final class Theme {
    static final Color BACKGROUND = Color.WHITE;
    static final Color PANEL = new Color(0xF6F7F5);
    static final Color LINE = new Color(0xDFE3DE);
    static final Color TEXT = new Color(0x25302B);
    static final Color MUTED = new Color(0x68736D);
    static final Color FAINT = new Color(0xB4BCB7);
    static final Color ACCENT = new Color(0x1F7A55);
    static final Color SELECTED = new Color(0xE6F2EC);
    static final Color SUNDAY = new Color(0xC0392B);
    static final Color SATURDAY = new Color(0x2B62B5);

    private Theme() {}

    static Font font(int style, float size) {
        return new Font("맑은 고딕", style, 1).deriveFont(size);
    }

    static void smooth(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    /** 끝이 (x, y)를 가리키는 위치 핀. 높이는 반지름의 약 세 배다. */
    static void paintPin(Graphics2D g, double x, double y, double radius) {
        double cy = y - radius * 2;
        Path2D pin = new Path2D.Double();
        pin.moveTo(x, y);
        pin.curveTo(x - radius * 0.3, y - radius * 0.8, x - radius, cy + radius * 0.7, x - radius, cy);
        pin.curveTo(x - radius, cy - radius * 1.33, x + radius, cy - radius * 1.33, x + radius, cy);
        pin.curveTo(x + radius, cy + radius * 0.7, x + radius * 0.3, y - radius * 0.8, x, y);
        pin.closePath();
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(3, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(pin);
        g.setColor(ACCENT);
        g.fill(pin);
        double hole = radius * 0.4;
        g.setColor(Color.WHITE);
        g.fill(new Ellipse2D.Double(x - hole, cy - hole, hole * 2, hole * 2));
    }

    private static final Font BUBBLE = font(Font.BOLD, 13);

    static Dimension bubbleSize(Graphics2D g, String text) {
        FontMetrics m = g.getFontMetrics(BUBBLE);
        return new Dimension(m.stringWidth(text) + 16, m.getHeight() + 6);
    }

    /** 커서 옆에 값을 적는 말풍선. */
    static void paintBubble(Graphics2D g, String text, int x, int y) {
        Dimension size = bubbleSize(g, text);
        g.setColor(TEXT);
        g.fillRoundRect(x, y, size.width, size.height, 8, 8);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(1.5f));
        g.drawRoundRect(x, y, size.width, size.height, 8, 8);
        g.setFont(BUBBLE);
        g.drawString(text, x + 8, y + 3 + g.getFontMetrics().getAscent());
    }

    /** 여러 경로를 같은 축척으로 영역 안에 맞춰 그린다. */
    static void paintRoutes(Graphics2D g, List<TrackSummary> tracks, Rectangle area, float width, boolean showStart) {
        double minLat = 90, maxLat = -90, minLon = 180, maxLon = -180;
        for (TrackSummary t : tracks) {
            for (List<double[]> line : t.route()) {
                for (double[] p : line) {
                    minLat = Math.min(minLat, p[0]);
                    maxLat = Math.max(maxLat, p[0]);
                    minLon = Math.min(minLon, p[1]);
                    maxLon = Math.max(maxLon, p[1]);
                }
            }
        }
        if (maxLat < minLat || area.width <= 0 || area.height <= 0) return;
        double shrink = Math.cos(Math.toRadians((minLat + maxLat) / 2)); // 경도 1도의 실제 길이 보정
        double w = Math.max((maxLon - minLon) * shrink, 1e-6);
        double h = Math.max(maxLat - minLat, 1e-6);
        double scale = Math.min(area.width / w, area.height / h);
        double left = area.x + (area.width - w * scale) / 2;
        double top = area.y + (area.height - h * scale) / 2;

        g.setColor(ACCENT);
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (TrackSummary t : tracks) {
            double[] first = null;
            for (List<double[]> line : t.route()) {
                Path2D path = new Path2D.Double();
                for (double[] p : line) {
                    double x = left + (p[1] - minLon) * shrink * scale;
                    double y = top + (maxLat - p[0]) * scale;
                    if (path.getCurrentPoint() == null) path.moveTo(x, y);
                    else path.lineTo(x, y);
                    if (first == null) first = new double[] {x, y};
                }
                g.draw(path);
            }
            if (showStart && first != null) {
                Ellipse2D dot = new Ellipse2D.Double(first[0] - 5, first[1] - 5, 10, 10);
                g.setColor(Color.WHITE);
                g.fill(dot);
                g.setColor(ACCENT);
                g.draw(dot);
            }
        }
    }
}
