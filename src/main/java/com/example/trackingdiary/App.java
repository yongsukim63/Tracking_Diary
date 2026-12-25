package com.example.trackingdiary;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

public class App {
    private static final String TITLE = "트래킹 다이어리";

    public static void main(String[] args) {
        // 일부 그래픽 드라이버에서 Java의 Direct3D 가속이 JVM을 강제 종료시키므로 끈다. AWT를 쓰기 전에 설정해야 한다.
        System.setProperty("sun.java2d.d3d", "false");
        // 저장 폴더는 내 설정에서 바꾼다. -Dtrackingdiary.home=경로 를 주면 그 폴더만 쓴다.
        String home = System.getProperty("trackingdiary.home");
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception e) {
                // 기본 모양으로 계속 실행한다.
            }
            if (home != null) {
                new MainFrame(new DiaryStore(Path.of(home))).setVisible(true);
                return;
            }
            Storage storage = new Storage(Path.of(System.getProperty("user.home")));
            Path root = findRoot(storage);
            if (root == null) System.exit(0);
            new MainFrame(new DiaryStore(root), storage).setVisible(true);
        });
    }

    /** 저장 폴더가 안 보이면 빈 일지로 시작하지 않고 어떻게 할지 묻는다. 그만두면 null. */
    private static Path findRoot(Storage storage) {
        while (true) {
            Path root = storage.root();
            if (storage.isAvailable(root)) return root;
            String[] options = {"다시 확인", "다른 폴더 고르기", "끝내기"};
            int choice = JOptionPane.showOptionDialog(null, "저장 폴더를 찾을 수 없습니다.\n"
                    + (root == null ? "" : root + "\n")
                    + "\n외장 드라이브나 네트워크 드라이브라면 연결한 뒤 '다시 확인'을 눌러 주세요.",
                    TITLE, JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
            if (choice == 1) choose(storage);
            else if (choice != 0) return null;
        }
    }

    private static void choose(Storage storage) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("일지가 있는 저장 폴더 선택");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return;
        try {
            Path target = Storage.target(chooser.getSelectedFile().toPath());
            if (!Storage.hasDiary(target) && JOptionPane.showConfirmDialog(null,
                    "이 폴더에는 일지가 없습니다. 여기서 새로 시작할까요?\n" + target, TITLE,
                    JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
            Files.createDirectories(target);
            storage.use(target);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(null, "이 폴더를 쓸 수 없습니다.\n" + e.getMessage(), TITLE, JOptionPane.WARNING_MESSAGE);
        }
    }
}
