package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.function.IntConsumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JLabel;
import javax.swing.SwingWorker;

/** 선택한 날짜의 사진을 작은 그림으로 늘어놓는다. */
final class PhotoStrip extends JPanel {
    private static final int SIZE = 76;

    private final JLabel title = new JLabel();
    private final JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
    private final JScrollPane scroll = new JScrollPane(row,
            JScrollPane.VERTICAL_SCROLLBAR_NEVER, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
    private final JButton map = new JButton("지도에서 보기");
    private final IntConsumer onOpen;
    private List<Path> photos = List.of();

    PhotoStrip(Runnable onAdd, Runnable onMap, IntConsumer onOpen) {
        super(new BorderLayout(0, 6));
        this.onOpen = onOpen;
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(12, 0, 0, 0));
        title.setFont(Theme.font(Font.BOLD, 14));
        title.setForeground(Theme.TEXT);
        JButton add = new JButton("사진 추가");
        add.setFont(Theme.font(Font.PLAIN, 12));
        add.setToolTipText("이 날짜에 사진을 추가합니다. 창에 끌어다 놓아도 됩니다");
        add.addActionListener(e -> onAdd.run());
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(title, BorderLayout.WEST);
        map.setFont(Theme.font(Font.PLAIN, 12));
        map.setToolTipText("촬영 위치나 시각을 알 수 있는 사진을 지도에 올립니다");
        map.addActionListener(e -> onMap.run());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.setOpaque(false);
        buttons.add(map);
        buttons.add(add);
        header.add(buttons, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        row.setOpaque(false);
        scroll.setBorder(null);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getHorizontalScrollBar().setUnitIncrement(SIZE / 2);
        scroll.setPreferredSize(new Dimension(100, SIZE + 18)); // 아래 여백은 스크롤 막대 자리
        add(scroll, BorderLayout.CENTER);
        update(List.of());
    }

    void show(List<Path> photos) {
        if (!photos.equals(this.photos)) update(photos);
    }

    private void update(List<Path> photos) {
        this.photos = photos;
        title.setText(photos.isEmpty() ? "사진" : "사진 " + photos.size() + "장");
        row.removeAll();
        for (int i = 0; i < photos.size(); i++) row.add(new Thumbnail(photos.get(i), i));
        map.setVisible(!photos.isEmpty());
        scroll.setVisible(!photos.isEmpty());
        scroll.getHorizontalScrollBar().setValue(0);
        revalidate();
        repaint();
    }

    @Override
    public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }

    /** 그림을 잘라서 영역을 꽉 채운다. */
    static void paintCover(Graphics2D g, BufferedImage image, Rectangle area) {
        double scale = Math.max((double) area.width / image.getWidth(), (double) area.height / image.getHeight());
        int w = (int) Math.round(area.width / scale), h = (int) Math.round(area.height / scale);
        int x = (image.getWidth() - w) / 2, y = (image.getHeight() - h) / 2;
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(image, area.x, area.y, area.x + area.width, area.y + area.height, x, y, x + w, y + h, null);
    }

    private final class Thumbnail extends JButton {
        private BufferedImage image;
        private String message = "…";

        Thumbnail(Path file, int index) {
            setPreferredSize(new Dimension(SIZE + 6, SIZE));
            setBorder(null);
            setContentAreaFilled(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(file.getFileName() + " · 클릭하면 크게 봅니다");
            getAccessibleContext().setAccessibleName("사진 " + file.getFileName());
            addActionListener(e -> onOpen.accept(index));
            image = Photos.cached(file);
            if (image != null) return;
            new SwingWorker<BufferedImage, Void>() {
                @Override
                protected BufferedImage doInBackground() throws Exception {
                    return Photos.thumbnail(file);
                }

                @Override
                protected void done() {
                    try {
                        image = get();
                    } catch (InterruptedException | ExecutionException e) {
                        message = "열 수 없음";
                    }
                    repaint();
                }
            }.execute();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.smooth(g);
            g.setColor(Theme.LINE);
            g.fillRect(0, 0, SIZE, SIZE);
            if (image != null) {
                paintCover(g, image, new Rectangle(0, 0, SIZE, SIZE));
            } else {
                g.setColor(Theme.MUTED);
                g.setFont(Theme.font(Font.PLAIN, 12));
                g.drawString(message, (SIZE - g.getFontMetrics().stringWidth(message)) / 2, SIZE / 2 + 4);
            }
            if (isFocusOwner()) {
                g.setColor(Theme.ACCENT);
                g.drawRect(1, 1, SIZE - 3, SIZE - 3);
            }
            g.dispose();
        }
    }
}
