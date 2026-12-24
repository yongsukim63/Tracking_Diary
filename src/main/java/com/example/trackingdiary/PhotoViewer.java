package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.function.Predicate;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingWorker;

/** 사진을 크게 보여 주는 창. 휠로 확대하고 끌어서 옮긴다. 화살표 키로 넘기고 Esc로 닫는다. */
final class PhotoViewer extends JDialog {
    /** 확대해도 선명하도록 화면보다 크게 읽되, 메모리를 너무 쓰지 않게 막는다. */
    private static final int LOADED = 4096;
    private static final DateTimeFormatter TAKEN = DateTimeFormatter.ofPattern("yyyy.MM.dd. HH:mm");

    private final List<Path> photos;
    private final JLabel caption = new JLabel();
    private final JButton previous = button("◀ 이전", () -> move(-1));
    private final JButton next = button("다음 ▶", () -> move(1));
    private final Canvas canvas = new Canvas();
    private int index;

    /** @param onRemove 사진을 삭제하고 실제로 지웠으면 true를 돌려준다. */
    PhotoViewer(Window owner, List<Path> photos, int index, Predicate<Path> onRemove) {
        super(owner, "사진", ModalityType.APPLICATION_MODAL);
        this.photos = new ArrayList<>(photos);
        this.index = index;

        caption.putClientProperty("html.disable", true);
        caption.setFont(Theme.font(Font.PLAIN, 13));
        caption.setForeground(Theme.TEXT);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.setOpaque(false);
        buttons.add(previous);
        buttons.add(next);
        buttons.add(button("삭제", () -> {
            if (!onRemove.test(this.photos.get(this.index))) return;
            this.photos.remove(this.index);
            if (this.photos.isEmpty()) dispose();
            else move(this.index == this.photos.size() ? -1 : 0);
        }));
        buttons.add(button("닫기", this::dispose));
        JPanel bar = new JPanel(new BorderLayout(12, 0));
        bar.setBackground(Theme.PANEL);
        bar.setBorder(BorderFactory.createEmptyBorder(8, 14, 8, 8));
        bar.add(caption, BorderLayout.CENTER);
        bar.add(buttons, BorderLayout.EAST);
        add(canvas, BorderLayout.CENTER);
        add(bar, BorderLayout.SOUTH);

        bind("LEFT", () -> move(-1));
        bind("RIGHT", () -> move(1));
        bind("ESCAPE", this::dispose);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(Math.max(700, owner.getWidth() * 9 / 10), Math.max(500, owner.getHeight() * 9 / 10));
        setLocationRelativeTo(owner);
        move(0);
    }

    private static JButton button(String text, Runnable action) {
        JButton button = new JButton(text);
        button.setFont(Theme.font(Font.PLAIN, 13));
        button.addActionListener(e -> action.run());
        return button;
    }

    private void bind(String key, Runnable action) {
        getRootPane().getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(key), key);
        getRootPane().getActionMap().put(key, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    private void move(int step) {
        int target = index + step;
        if (target < 0 || target >= photos.size()) return;
        index = target;
        previous.setEnabled(index > 0);
        next.setEnabled(index < photos.size() - 1);
        Path file = photos.get(index);
        caption.setText((index + 1) + " / " + photos.size() + "   " + file.getFileName());
        canvas.show(null);
        canvas.message = "사진을 여는 중…";
        canvas.repaint();
        new SwingWorker<BufferedImage, Void>() {
            private LocalDateTime taken;

            @Override
            protected BufferedImage doInBackground() throws Exception {
                taken = Photos.info(file).taken();
                return Photos.load(file, LOADED);
            }

            @Override
            protected void done() {
                if (photos.isEmpty() || !file.equals(photos.get(index))) return; // 그사이 다른 사진으로 넘겼다.
                try {
                    canvas.show(get());
                    if (taken != null) caption.setText(caption.getText() + "   " + TAKEN.format(taken));
                } catch (InterruptedException | ExecutionException e) {
                    canvas.message = "사진을 열지 못했습니다.";
                }
                canvas.repaint();
            }
        }.execute();
    }

    private static final class Canvas extends JComponent {
        private BufferedImage image;
        String message = "";
        /** 창에 맞춘 크기의 몇 배인지와, 그림 중심이 창 중심에서 벗어난 거리. */
        private double zoom = 1, offsetX, offsetY;

        Canvas() {
            MouseAdapter mouse = new MouseAdapter() {
                private Point last;

                @Override
                public void mousePressed(MouseEvent e) {
                    last = e.getPoint();
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    if (last == null) return;
                    offsetX += e.getX() - last.x;
                    offsetY += e.getY() - last.y;
                    last = e.getPoint();
                    settle();
                }

                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2) zoomTo(zoom > 1 ? 1 : 2.5, e.getPoint());
                }

                @Override
                public void mouseWheelMoved(MouseWheelEvent e) {
                    zoomTo(zoom * Math.pow(1.25, -e.getPreciseWheelRotation()), e.getPoint());
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
            addMouseWheelListener(mouse);
        }

        void show(BufferedImage image) {
            this.image = image;
            zoom = 1;
            offsetX = offsetY = 0;
            repaint();
        }

        private double scale() {
            return zoom * Math.min(1, Math.min((double) getWidth() / image.getWidth(),
                    (double) getHeight() / image.getHeight()));
        }

        /** 가리킨 곳이 제자리에 있도록 확대한다. */
        void zoomTo(double next, Point at) {
            if (image == null) return;
            next = Math.max(1, Math.min(8, next));
            double dx = at.x - getWidth() / 2.0, dy = at.y - getHeight() / 2.0, ratio = next / zoom;
            offsetX = dx - (dx - offsetX) * ratio;
            offsetY = dy - (dy - offsetY) * ratio;
            zoom = next;
            settle();
        }

        /** 그림이 창 밖으로 밀려나 빈 곳이 보이지 않게 한다. */
        private void settle() {
            if (image == null) return;
            double roomX = Math.max(0, (image.getWidth() * scale() - getWidth()) / 2);
            double roomY = Math.max(0, (image.getHeight() * scale() - getHeight()) / 2);
            offsetX = Math.max(-roomX, Math.min(roomX, offsetX));
            offsetY = Math.max(-roomY, Math.min(roomY, offsetY));
            repaint();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Theme.smooth(g);
            g.setColor(Theme.TEXT);
            g.fillRect(0, 0, getWidth(), getHeight());
            if (image == null) {
                g.setColor(Color.WHITE);
                g.setFont(Theme.font(Font.PLAIN, 14));
                g.drawString(message, (getWidth() - g.getFontMetrics().stringWidth(message)) / 2, getHeight() / 2);
            } else {
                double scale = scale();
                int w = (int) Math.round(image.getWidth() * scale), h = (int) Math.round(image.getHeight() * scale);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                int x = (int) Math.round((getWidth() - w) / 2.0 + offsetX), y = (int) Math.round((getHeight() - h) / 2.0 + offsetY);
                g.drawImage(image, x, y, w, h, null);
            }
            g.dispose();
        }
    }
}
