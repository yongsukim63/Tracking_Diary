package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/** 화면 왼쪽 위의 프로필 사진과 닉네임. 정하지 않은 것은 빈칸으로 둔다. */
final class MeView extends JPanel {
    private final AvatarView avatar;
    private final JLabel name = new JLabel();

    /** @param onClick 누르면 부른다. */
    MeView(int size, Me me, Runnable onClick) {
        super(new BorderLayout(8, 0));
        avatar = new AvatarView(size, null, true);
        setOpaque(false);
        add(avatar, BorderLayout.WEST);
        add(name, BorderLayout.CENTER);
        name.putClientProperty("html.disable", true);
        name.setFont(Theme.font(Font.BOLD, 14));
        name.setForeground(Theme.TEXT);
        setToolTipText("누르면 프로필 사진과 닉네임을 넣거나 바꿉니다");
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) onClick.run();
            }
        });
        show(me);
    }

    void show(Me me) {
        avatar.show(me.avatar());
        name.setText(me.name());
        name.setPreferredSize(null);
        Dimension size = name.getPreferredSize();
        // 긴 닉네임은 줄이고, 없으면 누를 자리를 비워 둔다.
        name.setPreferredSize(new Dimension(me.name().isEmpty() ? 60 : Math.min(90, size.width), Math.max(20, size.height)));
        name.revalidate();
    }
}
