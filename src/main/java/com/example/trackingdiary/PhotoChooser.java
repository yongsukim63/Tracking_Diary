package com.example.trackingdiary;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.HeadlessException;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.swing.DefaultListCellRenderer;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.filechooser.FileNameExtensionFilter;

/** 사진을 큰 미리보기로 늘어놓고 고르는 창. */
final class PhotoChooser extends FolderChooser {
    private static final int PICTURE = 128;
    private static final int LOADED = 160; // 화면 배율이 125%여도 선명하게
    private static final Dimension CELL = new Dimension(PICTURE + 20, PICTURE + 34);
    private static final String READ_ONLY = "FileChooser.readOnly";

    /** 읽은 그림. 읽을 수 없는 파일은 기본 아이콘을 둔다. EDT에서만 쓴다. */
    private final Map<File, Icon> pictures = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<File, Icon> eldest) {
            return size() > 500;
        }
    };
    private final Set<File> waiting = new HashSet<>();
    private ThreadPoolExecutor workers;
    private JList<?> list;

    private PhotoChooser(Path root, String kind) {
        super(root, kind);
    }

    static PhotoChooser create(Path root, String kind, String title) {
        Object before = UIManager.get(READ_ONLY);
        PhotoChooser chooser;
        try {
            UIManager.put(READ_ONLY, true); // 사진을 천천히 두 번 눌러 파일 이름이 바뀌는 일을 막는다.
            chooser = new PhotoChooser(root, kind);
        } finally {
            UIManager.put(READ_ONLY, before);
        }
        chooser.setDialogTitle(title);
        chooser.setFileFilter(new FileNameExtensionFilter("사진 (JPG, PNG, GIF, BMP)", Photos.extensions()));
        chooser.setPreferredSize(new Dimension(940, 660));
        chooser.enlarge();
        return chooser;
    }

    /** 이름만 늘어놓는 목록을 큰 그림 목록으로 바꾼다. 목록을 찾지 못하면 원래 모양으로 쓴다. */
    private void enlarge() {
        list = findList(this);
        if (list == null) return;
        list.setCellRenderer(new Renderer());
        list.setLayoutOrientation(JList.HORIZONTAL_WRAP);
        list.setVisibleRowCount(-1);
        list.setFixedCellWidth(CELL.width);
        list.setFixedCellHeight(CELL.height);
        if (SwingUtilities.getAncestorOfClass(JScrollPane.class, list) instanceof JScrollPane scroll) {
            scroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
            scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        }
        addPropertyChangeListener(DIRECTORY_CHANGED_PROPERTY, e -> forgetWaiting());
    }

    private static JList<?> findList(Container parent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JList<?> found) return found;
            JList<?> inside = child instanceof Container c ? findList(c) : null;
            if (inside != null) return inside;
        }
        return null;
    }

    @Override
    public int showOpenDialog(Component parent) throws HeadlessException {
        // 방금 화면에 나온 사진부터 읽도록 나중 것을 먼저 꺼낸다.
        workers = new ThreadPoolExecutor(3, 3, 0, TimeUnit.SECONDS, new LinkedBlockingDeque<>() {
            @Override
            public boolean offer(Runnable task) {
                return super.offerFirst(task);
            }
        }, r -> {
            Thread t = new Thread(r, "photo-chooser");
            t.setDaemon(true);
            return t;
        });
        try {
            return super.showOpenDialog(parent);
        } finally {
            workers.shutdownNow();
        }
    }

    /** 다른 폴더로 옮기면 아직 읽지 않은 사진은 그만둔다. */
    private void forgetWaiting() {
        if (workers != null) workers.getQueue().clear();
        waiting.clear();
    }

    private Icon picture(File file) {
        Icon icon = pictures.get(file);
        if (icon != null || workers == null || workers.isShutdown() || !waiting.add(file)) return icon;
        workers.execute(() -> {
            Icon loaded = load(file);
            SwingUtilities.invokeLater(() -> {
                pictures.put(file, loaded);
                waiting.remove(file);
                list.repaint();
            });
        });
        return null;
    }

    private Icon load(File file) {
        try {
            if (!file.isDirectory()) return new ImageIcon(Photos.load(file.toPath(), LOADED));
        } catch (IOException | RuntimeException e) {
            // 손상된 사진은 파일 아이콘으로 보여 준다.
        }
        try {
            Icon icon = getFileSystemView().getSystemIcon(file, 64, 64);
            if (icon != null) return icon;
        } catch (RuntimeException e) {
            // 아래의 작은 아이콘을 쓴다.
        }
        return UIManager.getIcon(file.isDirectory() ? "FileView.directoryIcon" : "FileView.fileIcon");
    }

    private final class Renderer extends DefaultListCellRenderer implements Icon {
        private Icon shown;

        Renderer() {
            putClientProperty("html.disable", true);
        }

        @Override
        public Component getListCellRendererComponent(JList<?> owner, Object value, int index, boolean selected, boolean focused) {
            File file = (File) value;
            String name = getFileChooserName(file);
            super.getListCellRendererComponent(owner, name, index, selected, focused);
            shown = picture(file);
            setIcon(this);
            setHorizontalAlignment(CENTER);
            setHorizontalTextPosition(SwingConstants.CENTER);
            setVerticalTextPosition(SwingConstants.BOTTOM);
            setToolTipText(name);
            return this;
        }

        @Override
        public Dimension getPreferredSize() {
            return CELL;
        }

        @Override
        public int getIconWidth() {
            return PICTURE;
        }

        @Override
        public int getIconHeight() {
            return PICTURE;
        }

        /** 사진은 칸에 맞춰 줄이고, 폴더 아이콘은 원래 크기로 가운데 그린다. */
        @Override
        public void paintIcon(Component c, Graphics graphics, int x, int y) {
            if (shown == null) return;
            int w = shown.getIconWidth(), h = shown.getIconHeight();
            if (shown instanceof ImageIcon image && image.getImage() instanceof BufferedImage photo) {
                double scale = Math.min(1, (double) PICTURE / Math.max(w, h));
                int width = Math.max(1, (int) Math.round(w * scale)), height = Math.max(1, (int) Math.round(h * scale));
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(photo, x + (PICTURE - width) / 2, y + (PICTURE - height) / 2, width, height, null);
                g.dispose();
            } else {
                shown.paintIcon(c, graphics, x + (PICTURE - w) / 2, y + (PICTURE - h) / 2);
            }
        }
    }

    private String getFileChooserName(File file) {
        String name = getName(file);
        return name == null ? file.getName() : name;
    }
}
