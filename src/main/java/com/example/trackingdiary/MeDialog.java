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

/** 닉네임과 프로필 사진, 저장 폴더를 정하는 창. */
final class MeDialog extends JDialog {
    private final Path root;
    private final JTextField name;
    private final AvatarView preview;
    private BufferedImage avatar;
    private Me saved;
    private boolean moving;
    private boolean switching;

    /** @param movable 저장 폴더를 바꿀 수 있는지 */
    MeDialog(Window owner, Path root, Me me, boolean movable) {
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
        JTextField folder = new JTextField(root.toAbsolutePath().toString(), 24);
        folder.setFont(Theme.font(Font.PLAIN, 13));
        folder.setEditable(false);
        folder.setCaretPosition(0);
        folder.setToolTipText(folder.getText());
        folder.getAccessibleContext().setAccessibleName("저장 폴더");
        JLabel folderLabel = new JLabel("저장 폴더");
        folderLabel.setFont(Theme.font(Font.PLAIN, 13));
        JButton move = button("바꾸기", this::move);
        move.setToolTipText("일지와 사진, 영상, 설정을 다른 드라이브의 폴더로 옮깁니다");
        move.setEnabled(movable);
        JPanel storage = new JPanel(new BorderLayout(10, 0));
        storage.add(folderLabel, BorderLayout.WEST);
        storage.add(folder, BorderLayout.CENTER);
        storage.add(move, BorderLayout.EAST);
        label.setPreferredSize(folderLabel.getPreferredSize());
        JPanel fields = new JPanel(new GridLayout(0, 1, 0, 10));
        fields.add(naming);
        fields.add(storage);
        JButton people = button("다른 사람으로 바꾸기", this::switchPerson);
        people.setToolTipText("함께 쓰는 사람의 일지를 열거나 새 사람을 추가합니다");
        people.setEnabled(movable);
        photo.add(people);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(button("저장", this::save));
        buttons.add(button("취소", this::dispose));
        JPanel content = new JPanel(new BorderLayout(0, 16));
        content.setBorder(BorderFactory.createEmptyBorder(18, 14, 14, 18));
        content.add(top, BorderLayout.NORTH);
        content.add(fields, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        setContentPane(content);
        pack();
        setLocationRelativeTo(owner);
    }

    /** 저장한 내용. 취소했으면 null. */
    Me saved() {
        return saved;
    }

    /** 저장 폴더를 바꾸겠다고 했는지. */
    boolean moving() {
        return moving;
    }

    /** 다른 사람의 일지로 바꾸겠다고 했는지. */
    boolean switching() {
        return switching;
    }

    private void switchPerson() {
        save();
        switching = saved != null;
    }

    /** 고친 프로필을 먼저 저장하고 창을 닫는다. 옮기는 일은 부른 쪽에서 한다. */
    private void move() {
        save();
        moving = saved != null;
    }

    private static JButton button(String text, Runnable action) {
        JButton button = new JButton(text);
        button.setFont(Theme.font(Font.PLAIN, 13));
        button.addActionListener(e -> action.run());
        return button;
    }

    private void choose() {
        JFileChooser chooser = PhotoChooser.create(root, "profile", "프로필 사진 고르기");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            avatar = Me.crop(chooser.getSelectedFile().toPath());
            preview.show(avatar);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "사진을 쓸 수 없습니다: " + e.getMessage(), getTitle(), JOptionPane.WARNING_MESSAGE);
        }
    }

    private void save() {
        if (name.getText().isBlank()) {
            JOptionPane.showMessageDialog(this, "닉네임을 적어 주세요. 닉네임으로 저장 폴더를 만듭니다.", getTitle(), JOptionPane.WARNING_MESSAGE);
            name.requestFocusInWindow();
            return;
        }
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
