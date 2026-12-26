package com.example.trackingdiary;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

public class App {
    private static final String TITLE = "TrackingDiaryHS";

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
            Me me = Me.load(root).name().isBlank() ? askNickname(root) : Me.load(root);
            if (me == null) System.exit(0);
            String problem = null;
            try {
                root = storage.arrange(root, me.name()); // 예전 버전의 폴더를 닉네임 폴더로 옮긴다.
            } catch (IOException e) {
                problem = e.getMessage();
            }
            MainFrame frame = new MainFrame(new DiaryStore(root), storage);
            frame.setVisible(true);
            if (problem != null) {
                JOptionPane.showMessageDialog(frame, "닉네임으로 폴더를 나누지 못해 지금 폴더를 그대로 씁니다. 다음에 켤 때 다시 해 봅니다.\n" + problem,
                        TITLE, JOptionPane.WARNING_MESSAGE);
            }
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

    /** 닉네임은 저장 폴더의 이름이 되므로 시작하기 전에 꼭 정하게 한다. 그만두면 null. */
    private static Me askNickname(Path root) {
        String hint = "";
        while (true) {
            String name = JOptionPane.showInputDialog(null, hint + "사용할 닉네임을 적어 주세요.\n"
                    + "이 닉네임으로 폴더를 만들어 일지를 저장합니다. 나중에 내 설정에서 바꿀 수 있습니다.",
                    TITLE, JOptionPane.QUESTION_MESSAGE);
            if (name == null) return null;
            hint = "닉네임을 정해야 시작할 수 있습니다.\n\n";
            if (name.isBlank()) continue;
            Me me = new Me(name.strip(), Me.load(root).avatar());
            try {
                me.save(root);
                return me;
            } catch (IOException e) {
                hint = "닉네임을 저장하지 못했습니다: " + e.getMessage() + "\n\n";
            }
        }
    }

    private static void choose(Storage storage) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("일지가 있는 저장 폴더 선택");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return;
        try {
            Path target = Storage.target(chooser.getSelectedFile().toPath(), "");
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
