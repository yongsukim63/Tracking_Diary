package com.example.trackingdiary;

import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.time.YearMonth;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;

/** 한 달과 그해의 갈래별 거리와 시간을 나란히 적은 표. 지도 위에 띄운다. */
final class SumTable extends JPanel {
    /** @param year 그해의 모든 운동 */
    SumTable(YearMonth month, List<Stats.Entry> year) {
        super(new GridBagLayout());
        setBackground(Theme.BACKGROUND);
        setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Theme.LINE),
                BorderFactory.createEmptyBorder(6, 10, 8, 10)));
        List<Stats.Entry> own = year.stream().filter(e -> YearMonth.from(e.date()).equals(month)).toList();
        put(month.getYear() + "년 " + month.getMonthValue() + "월", 1, 0, 2, Font.BOLD, SwingConstants.CENTER);
        put(month.getYear() + "년 전체", 3, 0, 2, Font.BOLD, SwingConstants.CENTER);
        for (int i = 0; i < 4; i++) put(i % 2 == 0 ? "거리" : "시간", 1 + i, 1, 1, Font.PLAIN, SwingConstants.RIGHT).setForeground(Theme.MUTED);
        for (Stats.Category c : Stats.Category.values()) {
            int row = 2 + c.ordinal();
            put(c.label, 0, row, 1, Font.PLAIN, SwingConstants.LEFT);
            int column = 1;
            for (List<Stats.Entry> entries : List.of(own, year)) {
                Stats.Bucket sum = Stats.sum(c.of(entries));
                boolean none = sum.count() == 0;
                put(none ? "-" : StatsChart.kilometers(sum.km()), column++, row, 1, Font.BOLD, SwingConstants.RIGHT);
                put(none ? "-" : StatsChart.hours(sum.time()), column++, row, 1, Font.PLAIN, SwingConstants.RIGHT);
            }
        }
    }

    private JLabel put(String text, int x, int y, int width, int style, int align) {
        JLabel label = new JLabel(text, align);
        label.setFont(Theme.font(style, 13));
        label.setForeground(Theme.TEXT);
        GridBagConstraints at = new GridBagConstraints();
        at.gridx = x;
        at.gridy = y;
        at.gridwidth = width;
        at.fill = GridBagConstraints.HORIZONTAL;
        at.insets = new Insets(2, x == 0 ? 0 : x == 3 ? 24 : 14, 2, 0);
        add(label, at);
        return label;
    }
}
