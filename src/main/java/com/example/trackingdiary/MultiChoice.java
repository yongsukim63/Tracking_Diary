package com.example.trackingdiary;

import java.awt.Dimension;
import java.awt.Font;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;

/** 누르면 체크 상자 목록이 열려 여러 개를 고르는 버튼. 아무것도 고르지 않으면 모두 고른 것으로 본다. */
final class MultiChoice extends JButton {
    private final String all;
    private final Runnable onChange;
    private final Set<String> chosen = new TreeSet<>();
    private List<String> items = List.of();
    private long closed;

    /** @param all 모두 고른 상태의 이름
     *  @param onChange 고른 것이 바뀔 때마다 부른다. */
    MultiChoice(String all, Runnable onChange) {
        this.all = all;
        this.onChange = onChange;
        addActionListener(e -> {
            // 열린 목록은 이 버튼을 누르는 순간 닫히므로, 그때는 다시 열지 않는다.
            if (System.currentTimeMillis() - closed > 200) open();
        });
        showChosen();
    }

    /** 고를 목록을 바꾼다. 골라 둔 것 가운데 아직 있는 것은 그대로 둔다. */
    void setItems(Collection<String> items) {
        this.items = List.copyOf(items);
        chosen.retainAll(this.items);
        showChosen();
    }

    boolean passes(String value) {
        return chosen.isEmpty() || chosen.contains(value);
    }

    void choose(String item, boolean on) {
        if (on) chosen.add(item);
        else chosen.remove(item);
        changed();
    }

    private void showChosen() {
        String names = String.join(", ", chosen);
        String text = chosen.isEmpty() ? all : chosen.size() < 3 ? names
                : chosen.iterator().next() + " 외 " + (chosen.size() - 1) + "개";
        setText((text.length() > 10 ? text.substring(0, 9) + "…" : text) + " ▼");
        setToolTipText(chosen.isEmpty() ? "여러 개를 고를 수 있습니다" : names);
        revalidate();
    }

    private void open() {
        JPopupMenu popup = new JPopupMenu();
        Box list = Box.createVerticalBox();
        list.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 14));
        JCheckBox every = box(all, chosen.isEmpty());
        List<JCheckBox> boxes = new ArrayList<>();
        every.addActionListener(e -> {
            chosen.clear();
            for (JCheckBox box : boxes) box.setSelected(false);
            every.setSelected(true); // 모두를 끄려면 아래에서 하나를 고른다.
            changed();
        });
        list.add(every);
        for (String item : items) {
            JCheckBox box = box(item, chosen.contains(item));
            box.addActionListener(e -> {
                choose(item, box.isSelected());
                every.setSelected(chosen.isEmpty());
            });
            boxes.add(box);
            list.add(box);
        }
        JScrollPane scroll = new JScrollPane(list, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        Dimension size = scroll.getPreferredSize();
        if (size.height > 360) scroll.setPreferredSize(new Dimension(size.width + scroll.getVerticalScrollBar().getPreferredSize().width, 360));
        popup.setLayout(new BoxLayout(popup, BoxLayout.Y_AXIS));
        popup.add(scroll);
        popup.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {}

            @Override
            public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
                closed = System.currentTimeMillis();
            }

            @Override
            public void popupMenuCanceled(PopupMenuEvent e) {}
        });
        popup.show(this, 0, getHeight());
    }

    private static JCheckBox box(String name, boolean selected) {
        JCheckBox box = new JCheckBox(name, selected);
        box.putClientProperty("html.disable", true);
        box.setFont(Theme.font(Font.PLAIN, 13));
        return box;
    }

    private void changed() {
        showChosen();
        onChange.run();
    }
}
