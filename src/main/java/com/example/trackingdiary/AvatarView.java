package com.example.trackingdiary;

import java.awt.BasicStroke;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import javax.swing.JComponent;

/** 동그란 프로필 사진. */
final class AvatarView extends JComponent {
    private final boolean blank;
    private BufferedImage image;

    AvatarView(int size, BufferedImage image) {
        this(size, image, false);
    }

    /** @param blank 사진이 없을 때 기본 그림 대신 빈 테두리만 그릴지 */
    AvatarView(int size, BufferedImage image, boolean blank) {
        this.blank = blank;
        this.image = image;
        setPreferredSize(new Dimension(size, size));
    }

    void show(BufferedImage next) {
        image = next;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        Theme.smooth(g);
        int size = Math.min(getWidth(), getHeight()) - 2;
        double x = (getWidth() - size) / 2.0, y = (getHeight() - size) / 2.0;
        if (image == null && blank) {
            g.setColor(Theme.MUTED);
            g.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, new float[] {4, 3}, 0));
            g.draw(new Ellipse2D.Double(x, y, size, size));
        } else {
            RouteVideo.paintAvatar(g, image, x, y, size);
        }
        g.dispose();
    }
}
