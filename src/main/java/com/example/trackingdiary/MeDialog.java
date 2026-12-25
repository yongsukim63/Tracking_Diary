package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.filechooser.FileNameExtensionFilter;

/** 닉네임과 프로필 사진을 정하는 창. */
final class MeDialog extends JDialog {
    private final Path root;
    private final JTextField name;
    private final AvatarView preview;
    private BufferedImage avatar;
    private Me saved;

    MeDialog(Window owner, Path root, Me me) {
        super(owner, "내 설정", ModalityType.APPLICATION_MODAL);
        this.root = root;
        avatar = me.avatar();
        preview = new AvatarView(96, avatar);
        name = new JTextField(me.name(), 16);
        name.setFont(Theme.font(Font.PLAIN, 14));
        name.getAccessibleContext().setAccessibleName("닉네임");
        name.addActionListener(e -> save());

        JPanel photo = new JPanel(new GridLayout(0, 1, 0, 6));
        photo.add(button("프로필 사진 고르기", this::choose));
        photo.add(button("기본 그림으로", () -> preview.show(avatar = null)));
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 14, 0));
        top.add(preview);
        top.add(photo);
        JPanel naming = new JPanel(new BorderLayout(10, 0));
        JLabel label = new JLabel("닉네임");
        label.setFont(Theme.font(Font.PLAIN, 13));
        naming.add(label, BorderLayout.WEST);
        naming.add(name, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(button("저장", this::save));
        buttons.add(button("취소", this::dispose));
        JPanel content = new JPanel(new BorderLayout(0, 16));
        content.setBorder(BorderFactory.createEmptyBorder(18, 14, 14, 18));
        content.add(top, BorderLayout.NORTH);
        content.add(naming, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        setContentPane(content);
        pack();
        setLocationRelativeTo(owner);
    }

    /** 저장한 내용. 취소했으면 null. */
    Me saved() {
        return saved;
    }

    private static JButton button(String text, Runnable action) {
        JButton button = new JButton(text);
        button.setFont(Theme.font(Font.PLAIN, 13));
        button.addActionListener(e -> action.run());
        return button;
    }

    private void choose() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("프로필 사진 고르기");
        chooser.setFileFilter(new FileNameExtensionFilter("사진 (JPG, PNG, GIF, BMP)", Photos.extensions()));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            avatar = Me.crop(chooser.getSelectedFile().toPath());
            preview.show(avatar);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "사진을 쓸 수 없습니다: " + e.getMessage(), getTitle(), JOptionPane.WARNING_MESSAGE);
        }
    }

    private void save() {
        Me next = new Me(name.getText().strip(), avatar);
        try {
            next.save(root);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "저장하지 못했습니다: " + e.getMessage(), getTitle(), JOptionPane.WARNING_MESSAGE);
            return;
        }
        saved = next;
        dispose();
    }
}
