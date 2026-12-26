package com.example.trackingdiary;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.stream.Stream;

/** 산과 정상까지 이어진 경로를 그린 앱 아이콘. 실행 파일용 TrackingDiaryHS.ico도 이 그림으로 만든다. */
final class AppIcon {
    private AppIcon() {}

    static List<Image> images() {
        return Stream.of(16, 20, 24, 32, 40, 48, 64, 128, 256).<Image>map(AppIcon::image).toList();
    }

    /** 100x100 좌표로 그린다. 작은 크기에서는 알아보기 어려운 부분을 빼고 굵게 그린다. */
    static BufferedImage image(int size) {
        boolean small = size < 32;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.scale(size / 100.0, size / 100.0);

        RoundRectangle2D tile = new RoundRectangle2D.Double(2, 2, 96, 96, 24, 24);
        g.setPaint(new GradientPaint(0, 0, new Color(0x8FD0EE), 0, 80, new Color(0xE9F7F4)));
        g.fill(tile);
        if (!small) {
            g.setColor(new Color(0xFFD25E));
            g.fill(new Ellipse2D.Double(15, 14, 17, 17));
        }
        // 모서리가 계단처럼 보이지 않도록 잘라 내지 않고, 산을 그린 층을 타일 모양과 겹쳐 합친다.
        g.drawImage(mountains(size, tile, small), 0, 0, 100, 100, null);
        g.dispose();
        return image;
    }

    private static BufferedImage mountains(int size, RoundRectangle2D tile, boolean small) {
        BufferedImage layer = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = layer.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.scale(size / 100.0, size / 100.0);
        g.setColor(new Color(0x5FAE8B));
        g.fill(shape(50, 100, 78, 38, 110, 78, 110, 110, 40, 110));
        g.setPaint(new GradientPaint(0, 25, new Color(0x23855E), 0, 100, new Color(0x145A3F)));
        g.fill(shape(-12, 100, 44, 24, 98, 100));
        g.setColor(Color.WHITE);
        g.fill(shape(44, 24, 58.5, 44.5, 51, 42, 44, 50, 37, 42, 28.6, 45)); // 눈 덮인 정상

        Path2D trail = new Path2D.Double();
        trail.moveTo(26, 94);
        trail.curveTo(58, 92, 72, 82, 50, 74);
        trail.curveTo(30, 67, 34, 58, 45, 54);
        if (!small) {
            g.setStroke(new BasicStroke(9, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(Color.WHITE);
            g.draw(trail);
        }
        g.setStroke(new BasicStroke(small ? 9 : 5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(small ? new Color(0xFFC94D) : new Color(0xD62839));
        g.draw(trail);

        g.setComposite(AlphaComposite.DstIn);
        BufferedImage mask = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D m = mask.createGraphics();
        m.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        m.scale(size / 100.0, size / 100.0);
        m.fill(tile);
        m.dispose();
        g.drawImage(mask, 0, 0, 100, 100, null);
        g.dispose();
        return layer;
    }

    private static Path2D shape(double... xy) {
        Path2D path = new Path2D.Double();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
        path.closePath();
        return path;
    }
}
