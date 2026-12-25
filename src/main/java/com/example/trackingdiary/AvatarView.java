package com.example.trackingdiary;

import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import javax.swing.JComponent;

/** 동그란 프로필 사진. */
final class AvatarView extends JComponent {
    private BufferedImage image;

    AvatarView(int size, BufferedImage image) {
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
        RouteVideo.paintAvatar(g, image, (getWidth() - size) / 2.0, (getHeight() - size) / 2.0, size);
        g.dispose();
    }
}
