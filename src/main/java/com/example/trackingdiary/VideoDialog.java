package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Desktop;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.function.Function;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JTextField;
import javax.swing.SwingWorker;

/** 경로 영상의 모양을 고르고 만드는 창. */
final class VideoDialog extends JDialog {
    private final Path folder;
    private final Function<String, Path> target;
    private final String subtitle;
    private final TileSource tiles;
    private final MapSettings settings;
    private final List<TrackPath> tracks;
    private final List<Path> photos;
    private Me me;
    private final JTextField title;
    private final JComboBox<String> kind = new JComboBox<>(new String[] {"3D (산을 입체로)", "평면 지도"});
    private final JComboBox<String> length = new JComboBox<>(new String[] {"짧게 (20초)", "보통 (40초)", "길게 (80초)"});
    private final JComboBox<String> shape = new JComboBox<>(new String[] {"가로 (1280×720)", "세로 (720×1280)"});
    private final JComboBox<String> background;
    private final JCheckBox usePhotos;
    private final JButton choose = button("사진 고르기", this::chooseAvatar);
    private final JButton create = button("영상 만들기", this::create);
    private final JButton close = button("닫기", this::cancelOrClose);
    private final JButton open = button("영상 보기", this::openVideo);
    private final JButton download = button("다운로드", this::download);
    private final JProgressBar bar = new JProgressBar(0, 1000);
    private final JLabel status = new JLabel(" ");
    private final AvatarView preview;
    private SwingWorker<Void, Double> worker;
    private Path made;
    private Path toDownload;

    /** @param folder 프로필을 둔 저장 폴더
     *  @param target 제목으로 저장할 파일을 정한다. */
    VideoDialog(Window owner, Path folder, Function<String, Path> target, TileSource tiles, MapSettings settings, List<TrackPath> tracks, List<Path> photos,
                String name, String date, Me me) {
        super(owner, "경로 영상 만들기", ModalityType.APPLICATION_MODAL);
        this.folder = folder;
        this.target = target;
        this.me = me;
        preview = new AvatarView(76, me.avatar());
        subtitle = date;
        this.tiles = tiles;
        this.settings = settings;
        this.tracks = tracks;
        this.photos = photos;
        title = new JTextField(name, 24);
        length.setSelectedIndex(1);
        background = new JComboBox<>();
        if (settings.base().storable()) background.addItem("지금 보는 지도 (" + settings.label() + ")");
        if (settings.base() != MapSource.SATELLITE) background.addItem("위성사진 (Sentinel-2)");
        usePhotos = new JCheckBox("이 날짜의 사진 " + photos.size() + "장 넣기", !photos.isEmpty());
        usePhotos.setEnabled(!photos.isEmpty());

        JPanel form = new JPanel(new GridBagLayout());
        JPanel face = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        face.add(preview);
        face.add(choose);
        choose.setVisible(me.avatar() == null); // 내 설정에 등록한 사진이 있으면 그것을 쓴다.
        row(form, 0, "프로필", face);
        row(form, 1, "제목", title);
        row(form, 2, "보기", kind);
        row(form, 3, "길이", length);
        row(form, 4, "모양", shape);
        row(form, 5, "지도", background);
        row(form, 6, "사진", usePhotos);
        for (JComponent input : List.of(title, kind, background, length, shape, usePhotos)) input.setFont(Theme.font(Font.PLAIN, 13));

        bar.setVisible(false);
        status.setFont(Theme.font(Font.PLAIN, 12));
        status.setForeground(Theme.MUTED);
        status.setText("사진 한 장마다 1~3초씩 길어집니다. 영상에 출발·도착 위치가 나옵니다.");
        open.setVisible(false);
        download.setVisible(false);
        download.setToolTipText("영상 파일을 다른 폴더에 저장합니다");
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(open);
        buttons.add(download);
        buttons.add(create);
        buttons.add(close);
        JPanel south = new JPanel(new BorderLayout(0, 8));
        south.add(status, BorderLayout.NORTH);
        south.add(bar, BorderLayout.CENTER);
        south.add(buttons, BorderLayout.SOUTH);
        JPanel root = new JPanel(new BorderLayout(0, 14));
        root.setBorder(BorderFactory.createEmptyBorder(16, 16, 14, 16));
        root.add(form, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        setContentPane(root);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                cancelOrClose();
            }
        });
        pack();
        setLocationRelativeTo(owner);
    }

    private static void row(JPanel form, int y, String name, JComponent input) {
        JLabel label = new JLabel(name);
        label.setFont(Theme.font(Font.PLAIN, 13));
        label.setForeground(Theme.MUTED);
        form.add(label, new GridBagConstraints(0, y, 1, 1, 0, 0, GridBagConstraints.WEST, 0, new Insets(4, 0, 4, 16), 0, 0));
        input.getAccessibleContext().setAccessibleName(name);
        form.add(input, new GridBagConstraints(1, y, 1, 1, 1, 0, GridBagConstraints.WEST,
                input instanceof JTextField ? GridBagConstraints.HORIZONTAL : 0, new Insets(4, 0, 4, 0), 0, 0));
    }

    private static JButton button(String text, Runnable action) {
        JButton button = new JButton(text);
        button.setFont(Theme.font(Font.PLAIN, 13));
        button.addActionListener(e -> action.run());
        return button;
    }

    private void chooseAvatar() {
        JFileChooser chooser = PhotoChooser.create(folder, "profile", "프로필 사진 고르기");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            me = new Me(me.name(), Me.crop(chooser.getSelectedFile().toPath()));
            me.save(folder);
            preview.show(me.avatar());
            choose.setVisible(false);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "사진을 쓸 수 없습니다: " + e.getMessage(), getTitle(), JOptionPane.WARNING_MESSAGE);
        }
    }

    private void create() {
        Path file = target.apply(title.getText());
        boolean wide = shape.getSelectedIndex() == 0;
        int seconds = new int[] {20, 40, 80}[length.getSelectedIndex()];
        RouteVideo.Options options = new RouteVideo.Options(wide ? 1280 : 720, wide ? 720 : 1280, seconds, me.avatar(),
                title.getText().isBlank() ? "나의 기록" : title.getText().strip(), me.name().isEmpty() ? subtitle : me.name() + "  ·  " + subtitle,
                kind.getSelectedIndex() == 0);
        MapSettings used = background.getSelectedIndex() == 0 && settings.base().storable() ? settings : settings.withBase(MapSource.SATELLITE);
        List<Path> chosen = usePhotos.isSelected() ? photos : List.of();
        working(true);
        status.setText("지도와 고도 자료를 받는 중…");
        bar.setValue(0);
        long started = System.nanoTime();
        worker = new SwingWorker<>() {
            @Override
            protected Void doInBackground() throws Exception {
                RouteVideo.write(file, options, tiles, used, tracks, chosen, part -> {
                    publish(part);
                    return !isCancelled();
                });
                return null;
            }

            @Override
            protected void process(List<Double> parts) {
                double part = parts.get(parts.size() - 1);
                if (part <= 0 || isDone()) return;
                bar.setValue((int) (part * 1000));
                double left = (System.nanoTime() - started) / 1e9 * (1 - part) / part;
                status.setText("영상을 만드는 중… " + (int) (part * 100) + "%"
                        + (part > 0.05 ? ", 약 " + (int) Math.ceil(left / 5) * 5 + "초 남음" : ""));
            }

            @Override
            protected void done() {
                working(false);
                try {
                    get();
                    made = file;
                    open.setVisible(true);
                    download.setVisible(true);
                    pack();
                    status.setText("일지의 특이사항 아래에 넣었습니다.");
                    status.setToolTipText(file.toString());
                } catch (CancellationException e) {
                    status.setText("만들기를 취소했습니다.");
                } catch (InterruptedException | ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    status.setText("만들지 못했습니다: " + (cause instanceof OutOfMemoryError ? "메모리가 모자랍니다."
                            : cause.getMessage()));
                }
            }
        };
        worker.execute();
    }

    private void working(boolean on) {
        bar.setVisible(on);
        open.setVisible(false);
        download.setVisible(false);
        for (JComponent part : List.of(choose, title, kind, length, shape, background, create)) part.setEnabled(!on);
        usePhotos.setEnabled(!on && !photos.isEmpty());
        close.setText(on ? "취소" : "닫기");
        pack();
    }

    private void cancelOrClose() {
        if (worker != null && !worker.isDone()) worker.cancel(false);
        else dispose();
    }

    /** 다운로드를 누르고 닫았으면 그 영상, 아니면 null. 저장할 곳은 부른 쪽에서 묻는다. */
    Path toDownload() {
        return toDownload;
    }

    private void download() {
        toDownload = made;
        dispose();
    }

    private void openVideo() {
        try {
            Desktop.getDesktop().open(made.toFile());
        } catch (IOException | IllegalArgumentException | UnsupportedOperationException e) {
            status.setText("영상을 열 프로그램을 찾지 못했습니다: " + made);
        }
    }
}
