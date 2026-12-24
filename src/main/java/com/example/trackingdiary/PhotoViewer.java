package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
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

/** 사진을 크게 보여 주는 창. 화살표 키로 넘기고 Esc로 닫는다. */
final class PhotoViewer extends JDialog {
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
        canvas.image = null;
        canvas.message = "사진을 여는 중…";
        canvas.repaint();
        Dimension screen = getToolkit().getScreenSize();
        new SwingWorker<BufferedImage, Void>() {
            @Override
            protected BufferedImage doInBackground() throws Exception {
                return Photos.load(file, Math.max(screen.width, screen.height));
            }

            @Override
            protected void done() {
                if (photos.isEmpty() || !file.equals(photos.get(index))) return; // 그사이 다른 사진으로 넘겼다.
                try {
                    canvas.image = get();
                } catch (InterruptedException | ExecutionException e) {
                    canvas.message = "사진을 열지 못했습니다.";
                }
                canvas.repaint();
            }
        }.execute();
    }

    private static final class Canvas extends JComponent {
        BufferedImage image;
        String message = "";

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
                double scale = Math.min(1, Math.min((double) getWidth() / image.getWidth(),
                        (double) getHeight() / image.getHeight()));
                int w = (int) Math.round(image.getWidth() * scale), h = (int) Math.round(image.getHeight() * scale);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                Rectangle r = new Rectangle((getWidth() - w) / 2, (getHeight() - h) / 2, w, h);
                g.drawImage(image, r.x, r.y, r.width, r.height, null);
            }
            g.dispose();
        }
    }
}
