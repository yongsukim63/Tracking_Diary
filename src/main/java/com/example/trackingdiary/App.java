package com.example.trackingdiary;

import java.nio.file.Path;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

public class App {
    public static void main(String[] args) {
        // 일부 그래픽 드라이버에서 Java의 Direct3D 가속이 JVM을 강제 종료시키므로 끈다. AWT를 쓰기 전에 설정해야 한다.
        System.setProperty("sun.java2d.d3d", "false");
        // 기본 저장 위치는 사용자 홈의 TrackingDiary 폴더. -Dtrackingdiary.home=경로 로 바꿀 수 있다.
        String home = System.getProperty("trackingdiary.home");
        Path root = home != null ? Path.of(home) : Path.of(System.getProperty("user.home"), "TrackingDiary");
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception e) {
                // 기본 모양으로 계속 실행한다.
            }
            new MainFrame(new DiaryStore(root)).setVisible(true);
        });
    }
}
