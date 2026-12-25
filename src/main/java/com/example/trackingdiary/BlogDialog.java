package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.net.URI;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.text.JTextComponent;

/** 네이버 글쓰기 창에 제목, 본문, 사진을 차례로 옮기도록 돕는 창. 네이버는 외부 프로그램이 글을 올리는 기능을 주지 않는다. */
final class BlogDialog extends JDialog {
    /** 로그인한 사람의 블로그 글쓰기로 이어지는 주소. */
    static final String WRITE_PAGE = "https://blog.naver.com/GoBlogWrite.naver";

    private final JLabel status = new JLabel(" ");

    BlogDialog(Window owner, BlogPost post) {
        super(owner, "네이버 블로그에 올리기", ModalityType.MODELESS);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setAlwaysOnTop(true); // 브라우저 위에 떠 있어야 번갈아 복사하기 쉽다.
        JTextField title = new JTextField(post.title(), 34);
        JTextArea body = new JTextArea(post.body(), 12, 34);
        body.setLineWrap(true);
        body.setWrapStyleWord(true);
        body.setCaretPosition(0);
        title.getAccessibleContext().setAccessibleName("제목");
        body.getAccessibleContext().setAccessibleName("본문");
        for (JTextComponent text : new JTextComponent[] {title, body}) text.setFont(Theme.font(Font.PLAIN, 13));

        JPanel steps = new JPanel();
        steps.setLayout(new BoxLayout(steps, BoxLayout.Y_AXIS));
        steps.add(step("1. 글쓰기 창을 열고 로그인합니다.", button("네이버 글쓰기 열기", () -> {
            Desktop.getDesktop().browse(URI.create(WRITE_PAGE));
            status.setText("브라우저에서 글쓰기 창을 열었습니다.");
        })));
        steps.add(step("2. 제목을 복사해 제목 칸에 붙여넣습니다(Ctrl+V).", button("제목 복사", () -> copy(title, "제목"))));
        steps.add(left(title));
        steps.add(step("3. 본문을 복사해 본문 칸에 붙여넣습니다(Ctrl+V).", button("본문 복사", () -> copy(body, "본문"))));
        steps.add(left(new JScrollPane(body)));
        if (post.images() > 0) {
            steps.add(step("4. 폴더의 그림 " + post.images() + "장을 본문에 끌어다 놓습니다.", button("사진 폴더 열기", () -> {
                Desktop.getDesktop().open(post.folder().toFile());
                status.setText("사진에 든 촬영 위치 정보는 뺐습니다.");
            })));
        }
        status.setFont(Theme.font(Font.PLAIN, 12));
        status.setForeground(Theme.MUTED);
        if (!post.skipped().isEmpty()) status.setText("읽지 못해 뺀 사진: " + String.join(", ", post.skipped()));
        JPanel south = new JPanel(new BorderLayout(8, 0));
        south.add(status, BorderLayout.CENTER);
        south.add(button("닫기", this::dispose), BorderLayout.EAST);

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBorder(BorderFactory.createEmptyBorder(8, 16, 14, 16));
        root.add(steps, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        setContentPane(root);
        pack();
        setMinimumSize(new Dimension(460, 420));
        setLocationRelativeTo(owner);
    }

    private interface Action {
        void run() throws IOException;
    }

    private JButton button(String text, Action action) {
        JButton button = new JButton(text);
        button.setFont(Theme.font(Font.PLAIN, 13));
        button.addActionListener(e -> {
            try {
                action.run();
            } catch (IOException | IllegalStateException | UnsupportedOperationException ex) {
                // 다른 프로그램이 클립보드를 쓰고 있거나 열 프로그램이 없을 때
                status.setText("하지 못했습니다. 잠시 뒤 다시 눌러 주세요.");
            }
        });
        return button;
    }

    private void copy(JTextComponent text, String name) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text.getText()), null);
        status.setText(name + "을 복사했습니다. 글쓰기 창에서 Ctrl+V를 누르세요.");
    }

    private static Component step(String text, JButton button) {
        JLabel label = new JLabel(text);
        label.setFont(Theme.font(Font.PLAIN, 13));
        JPanel row = new JPanel(new BorderLayout(12, 0));
        row.setBorder(BorderFactory.createEmptyBorder(10, 0, 6, 0));
        row.add(label, BorderLayout.CENTER);
        row.add(button, BorderLayout.EAST);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        return left(row);
    }

    private static <T extends javax.swing.JComponent> T left(T part) {
        part.setAlignmentX(LEFT_ALIGNMENT);
        if (part instanceof JTextField) part.setMaximumSize(new Dimension(Integer.MAX_VALUE, part.getPreferredSize().height));
        return part;
    }
}
