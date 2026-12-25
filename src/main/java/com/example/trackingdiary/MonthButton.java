package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;

/** 달력의 연월. 누르면 연도와 달을 고르는 판이 열리고, 두 번 누르면 그 달의 경로를 지도에서 본다. */
final class MonthButton extends JButton {
    private static final int COLUMNS = 6;
    private final Supplier<Collection<LocalDate>> dates;
    private final Consumer<YearMonth> onChoose;
    private YearMonth month = YearMonth.now();
    private final Runnable onMap;
    private JPopupMenu popup;
    private long closed;

    /** @param dates 일지가 있는 날짜
     *  @param onChoose 연도나 달을 고를 때마다 부른다.
     *  @param onMap 보고 있는 달의 경로를 모두 지도에서 본다. 이미 그 지도이면 null */
    MonthButton(Supplier<Collection<LocalDate>> dates, Consumer<YearMonth> onChoose, Runnable onMap) {
        this.dates = dates;
        this.onChoose = onChoose;
        this.onMap = onMap;
        setFont(Theme.font(Font.BOLD, onMap == null ? 17 : 24));
        setForeground(Theme.TEXT);
        setContentAreaFilled(false);
        setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setToolTipText(onMap == null ? "누르면 연도와 달을 고릅니다" : "누르면 연도와 달을 고르고, 두 번 누르면 이 달의 궤적을 모두 지도에서 봅니다");
        setText("2000년 12월"); // 달을 넘겨도 옆의 화살표가 움직이지 않게 가장 긴 글자에 맞춘다.
        setPreferredSize(getPreferredSize());
        addActionListener(e -> {
            // 열린 판은 이 버튼을 누르는 순간 닫히므로, 그때는 다시 열지 않는다.
            if (System.currentTimeMillis() - closed > 200) open();
        });
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (onMap == null || e.getButton() != MouseEvent.BUTTON1 || e.getClickCount() != 2) return;
                if (popup != null) popup.setVisible(false); // 첫 번째 클릭에 열린 판
                onMap.run();
            }
        });
        show(month);
    }

    void show(YearMonth month) {
        this.month = month;
        setText(month.getYear() + "년 " + month.getMonthValue() + "월");
    }

    /** 고를 수 있는 연도. 첫 일지부터 마지막 일지까지이며 올해와 보고 있는 해를 꼭 넣는다. */
    static List<Integer> years(Collection<LocalDate> dates, int shown, int now) {
        int first = Math.min(shown, now), last = Math.max(shown, now);
        for (LocalDate date : dates) {
            first = Math.min(first, date.getYear());
            last = Math.max(last, date.getYear());
        }
        List<Integer> years = new ArrayList<>();
        for (int year = first; year <= last; year++) years.add(year);
        return years;
    }

    private void open() {
        Collection<LocalDate> written = dates.get();
        Set<YearMonth> months = new TreeSet<>();
        for (LocalDate date : written) months.add(YearMonth.from(date));
        JPopupMenu popup = new JPopupMenu();
        this.popup = popup;
        List<JButton> yearButtons = new ArrayList<>(), monthButtons = new ArrayList<>();
        Runnable refresh = () -> {
            for (JButton b : yearButtons) {
                int year = Integer.parseInt(b.getText());
                paint(b, year == month.getYear(), months.stream().anyMatch(m -> m.getYear() == year));
            }
            for (int i = 0; i < 12; i++) paint(monthButtons.get(i), i + 1 == month.getMonthValue(), months.contains(month.withMonth(i + 1)));
        };
        JPanel years = new JPanel(new GridLayout(0, COLUMNS, 4, 4));
        for (int year : years(written, month.getYear(), LocalDate.now().getYear())) {
            JButton b = cell(String.valueOf(year));
            b.addActionListener(e -> {
                onChoose.accept(month.withYear(year)); // 이어서 달을 고를 수 있게 판을 열어 둔다.
                refresh.run();
            });
            yearButtons.add(b);
            years.add(b);
        }
        JPanel monthGrid = new JPanel(new GridLayout(0, COLUMNS, 4, 4));
        for (int i = 1; i <= 12; i++) {
            int value = i;
            JButton b = cell(i + "월");
            b.addActionListener(e -> {
                popup.setVisible(false);
                onChoose.accept(month.withMonth(value));
            });
            monthButtons.add(b);
            monthGrid.add(b);
        }
        refresh.run();

        JScrollPane scroll = new JScrollPane(years, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        Dimension size = scroll.getPreferredSize();
        if (size.height > 300) scroll.setPreferredSize(new Dimension(size.width + scroll.getVerticalScrollBar().getPreferredSize().width, 300));
        JPanel bottom = new JPanel(new BorderLayout(0, 8));
        bottom.add(monthGrid, BorderLayout.CENTER);
        JLabel hint = new JLabel("굵은 글씨는 일지가 있는 해와 달입니다");
        hint.setFont(Theme.font(Font.PLAIN, 12));
        JButton all = cell("이 달의 궤적 모두 지도에서 보기");
        all.addActionListener(e -> {
            popup.setVisible(false);
            onMap.run();
        });
        JPanel foot = new JPanel(new BorderLayout(0, 8));
        foot.add(hint, BorderLayout.NORTH);
        if (onMap != null) foot.add(all, BorderLayout.SOUTH);
        bottom.add(foot, BorderLayout.SOUTH);
        JPanel content = new JPanel(new BorderLayout(0, 14));
        content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        content.add(scroll, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        popup.add(content);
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
        for (JButton b : yearButtons) {
            if (b.getText().equals(String.valueOf(month.getYear()))) years.scrollRectToVisible(b.getBounds());
        }
    }

    private static JButton cell(String text) {
        JButton b = new JButton(text);
        b.setFont(Theme.font(Font.BOLD, 14));
        b.setMargin(new Insets(4, 6, 4, 6));
        b.setPreferredSize(new Dimension(64, 32));
        b.setFocusPainted(false);
        return b;
    }

    private static void paint(JButton b, boolean current, boolean written) {
        b.setFont(Theme.font(written ? Font.BOLD : Font.PLAIN, 14));
        b.setBorder(BorderFactory.createLineBorder(current ? Theme.ACCENT : Theme.LINE, current ? 2 : 1));
        b.setBackground(Theme.BACKGROUND);
        b.setForeground(current ? Theme.ACCENT : written ? Theme.TEXT : Theme.MUTED);
    }
}
