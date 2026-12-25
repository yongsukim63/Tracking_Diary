package com.example.trackingdiary;

import com.example.trackingdiary.StatsChart.Measure;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.table.AbstractTableModel;

/** 고른 기간의 운동량을 일, 주, 월로 묶어 그래프와 표로 보여 준다. */
final class StatsPanel extends JPanel {
    private static final String ALL_TYPES = "모든 종류", ALL_CLUBS = "모든 소속";

    private enum Period {
        MONTH("최근 1개월"), QUARTER("최근 3개월"), YEAR("최근 1년"), THIS_YEAR("올해"), LAST_YEAR("작년"),
        ALL("전체 기간"), CUSTOM("직접 지정");

        final String label;

        Period(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private final DiaryStore store;
    private final JComboBox<Period> period = new JComboBox<>(Period.values());
    private final JTextField from = new JTextField(9), to = new JTextField(9);
    private final JComboBox<String> type = new JComboBox<>(), club = new JComboBox<>();
    private final JCheckBox trendLine = new JCheckBox("추세선", true);
    private final StatsChart chart = new StatsChart();
    private final JScrollPane scroll = new JScrollPane(chart, JScrollPane.VERTICAL_SCROLLBAR_NEVER,
            JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private final Model model = new Model();
    private final JLabel distance = new JLabel(), time = new JLabel(), count = new JLabel(), average = new JLabel();
    private final JLabel message = new JLabel(" ");
    private List<Stats.Entry> entries = List.of();
    private List<Stats.Bucket> buckets = List.of();
    private Stats.Unit unit = Stats.Unit.MONTH;
    private Measure measure = Measure.DISTANCE;
    private boolean loading;

    StatsPanel(DiaryStore store, Runnable onBack) {
        super(new BorderLayout());
        this.store = store;
        setBackground(Theme.BACKGROUND);

        JButton back = new JButton("← 달력");
        back.setFont(Theme.font(Font.PLAIN, 13));
        back.setToolTipText("달력으로 돌아가기 (Esc)");
        back.addActionListener(e -> onBack.run());
        JLabel title = label("운동 통계", Font.BOLD, 15);
        title.setForeground(Theme.TEXT);
        JPanel header = row(12, back, title);
        header.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.LINE),
                BorderFactory.createEmptyBorder(9, 0, 9, 6)));

        period.setSelectedItem(Period.YEAR);
        for (JComponent input : List.of(period, from, to, type, club, trendLine)) input.setFont(Theme.font(Font.PLAIN, 13));
        from.setToolTipText("시작 날짜 (예: 2026-01-01)");
        to.setToolTipText("끝 날짜 (예: 2026-12-31)");
        from.getAccessibleContext().setAccessibleName("시작 날짜");
        to.getAccessibleContext().setAccessibleName("끝 날짜");
        period.addActionListener(e -> {
            if (loading) return;
            fillPeriod();
            refresh();
        });
        for (JComboBox<String> filter : List.of(type, club)) {
            filter.addActionListener(e -> {
                if (!loading) refresh();
            });
        }
        trendLine.setOpaque(false);
        trendLine.setToolTipText("늘거나 줄어드는 흐름을 직선으로 보여 줍니다");
        trendLine.addActionListener(e -> refresh());
        for (JTextField field : List.of(from, to)) {
            field.addActionListener(e -> customPeriod());
            field.addFocusListener(new java.awt.event.FocusAdapter() {
                @Override
                public void focusLost(java.awt.event.FocusEvent e) {
                    customPeriod();
                }
            });
        }
        JPanel filters = row(6, choices(List.of(Stats.Unit.values()), unit, u -> u.label, u -> unit = u),
                gap(), choices(List.of(Measure.values()), measure, m -> m.label, m -> measure = m),
                gap(), period, from, label("~", Font.PLAIN, 13), to, gap(), type, club);
        filters.setBorder(BorderFactory.createEmptyBorder(12, 6, 4, 6));

        JPanel tiles = new JPanel(new GridLayout(1, 4, 12, 0));
        tiles.setOpaque(false);
        tiles.setBorder(BorderFactory.createEmptyBorder(8, 18, 8, 18));
        tiles.add(tile("총 거리", distance));
        tiles.add(tile("총 시간", time));
        tiles.add(tile("운동 횟수", count));
        tiles.add(tile("1회 평균 거리", average));

        scroll.setBorder(null);
        scroll.setRowHeaderView(chart.axis);
        scroll.getRowHeader().setBackground(Theme.BACKGROUND);
        scroll.getHorizontalScrollBar().setUnitIncrement(60);
        JTable table = new JTable(model);
        table.setFont(Theme.font(Font.PLAIN, 13));
        table.getTableHeader().setFont(Theme.font(Font.PLAIN, 12));
        table.setRowHeight(26);
        table.getColumnModel().getColumn(0).setPreferredWidth(260);
        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        body.setOpaque(false);
        body.setBorder(BorderFactory.createEmptyBorder(4, 18, 4, 18));
        body.add(scroll, "그래프");
        body.add(tableScroll, "표");

        message.setFont(Theme.font(Font.PLAIN, 12));
        message.setForeground(Theme.MUTED);
        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        south.setBorder(BorderFactory.createEmptyBorder(4, 18, 12, 12));
        south.add(message, BorderLayout.WEST);
        south.add(row(8, trendLine, choices(List.of("그래프", "표"), "그래프", s -> s, s -> cards.show(body, s))), BorderLayout.EAST);

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(header, BorderLayout.NORTH);
        top.add(filters, BorderLayout.CENTER);
        top.add(tiles, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);
        add(body, BorderLayout.CENTER);
        add(south, BorderLayout.SOUTH);

        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ESCAPE"), "back");
        getActionMap().put("back", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                onBack.run();
            }
        });
    }

    private static JLabel label(String text, int style, int size) {
        JLabel label = new JLabel(text);
        label.setFont(Theme.font(style, size));
        label.setForeground(Theme.MUTED);
        return label;
    }

    private static JPanel row(int gap, Component... parts) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, gap, 0));
        row.setOpaque(false);
        for (Component part : parts) row.add(part);
        return row;
    }

    private static Component gap() {
        return javax.swing.Box.createHorizontalStrut(8);
    }

    private static JPanel tile(String name, JLabel value) {
        JPanel tile = new JPanel(new BorderLayout(0, 2));
        tile.setBackground(Theme.PANEL);
        tile.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));
        value.setFont(Theme.font(Font.BOLD, 20));
        value.setForeground(Theme.TEXT);
        tile.add(label(name, Font.PLAIN, 12), BorderLayout.NORTH);
        tile.add(value, BorderLayout.CENTER);
        return tile;
    }

    /** 하나만 고를 수 있는 나란한 버튼. */
    private <T> JPanel choices(List<T> items, T selected, java.util.function.Function<T, String> name, Consumer<T> onChoose) {
        JPanel panel = row(0);
        ButtonGroup group = new ButtonGroup();
        for (T item : items) {
            JToggleButton button = new JToggleButton(name.apply(item), item.equals(selected));
            button.setFont(Theme.font(Font.PLAIN, 13));
            button.addActionListener(e -> {
                onChoose.accept(item);
                refresh();
            });
            group.add(button);
            panel.add(button);
        }
        return panel;
    }

    /** 일지를 다시 읽는다. 처음에는 GPX를 분석하느라 시간이 걸릴 수 있다. */
    void load() {
        message.setText("일지를 모으는 중…");
        new SwingWorker<List<Stats.Entry>, Void>() {
            @Override
            protected List<Stats.Entry> doInBackground() throws IOException {
                return Stats.read(store);
            }

            @Override
            protected void done() {
                try {
                    entries = get();
                } catch (InterruptedException | ExecutionException e) {
                    message.setText("일지를 읽지 못했습니다: " + e.getCause().getMessage());
                    return;
                }
                loading = true;
                fill(type, ALL_TYPES, Stats.Entry::type);
                fill(club, ALL_CLUBS, Stats.Entry::club);
                loading = false;
                fillPeriod();
                refresh();
            }
        }.execute();
    }

    /** 일지에 나온 값으로 고를 목록을 만든다. 골라 둔 값이 아직 있으면 그대로 둔다. */
    private void fill(JComboBox<String> box, String all, java.util.function.Function<Stats.Entry, String> value) {
        Object old = box.getSelectedItem();
        TreeSet<String> found = new TreeSet<>();
        for (Stats.Entry e : entries) if (!value.apply(e).isEmpty()) found.add(value.apply(e));
        DefaultComboBoxModel<String> names = new DefaultComboBoxModel<>();
        names.addElement(all);
        names.addAll(found);
        box.setModel(names);
        box.setSelectedItem(old != null && found.contains(old.toString()) ? old : all);
    }

    private static boolean passes(JComboBox<String> box, String all, String value) {
        Object chosen = box.getSelectedItem();
        return chosen == null || chosen.equals(all) || chosen.equals(value);
    }

    /** 고른 기간의 날짜를 칸에 적는다. */
    private void fillPeriod() {
        LocalDate today = LocalDate.now(), start, end = today;
        switch ((Period) period.getSelectedItem()) {
            case MONTH -> start = today.minusMonths(1).plusDays(1);
            case QUARTER -> start = today.minusMonths(3).plusDays(1);
            case YEAR -> start = today.minusYears(1).plusDays(1);
            case THIS_YEAR -> start = today.withDayOfYear(1);
            case LAST_YEAR -> {
                start = today.minusYears(1).withDayOfYear(1);
                end = today.withDayOfYear(1).minusDays(1);
            }
            case ALL -> {
                start = entries.stream().map(Stats.Entry::date).min(LocalDate::compareTo).orElse(today);
                end = entries.stream().map(Stats.Entry::date).max(LocalDate::compareTo).orElse(today);
            }
            default -> {
                return;
            }
        }
        from.setText(start.toString());
        to.setText(end.toString());
    }

    private void customPeriod() {
        LocalDate start = date(from), end = date(to);
        if (start == null || end == null || buckets.isEmpty()) {
            refresh();
            return;
        }
        if (start.equals(buckets.get(0).from()) && end.equals(buckets.get(buckets.size() - 1).to())) return;
        loading = true;
        period.setSelectedItem(Period.CUSTOM);
        loading = false;
        refresh();
    }

    private static LocalDate date(JTextField field) {
        try {
            String[] parts = field.getText().strip().split("[-./]");
            LocalDate date = parts.length != 3 ? null : LocalDate.of(Integer.parseInt(parts[0].strip()),
                    Integer.parseInt(parts[1].strip()), Integer.parseInt(parts[2].strip()));
            return date == null || date.getYear() < 1900 || date.getYear() > 2200 ? null : date;
        } catch (NumberFormatException | DateTimeException e) {
            return null;
        }
    }

    private void refresh() {
        LocalDate start = date(from), end = date(to);
        boolean ordered = start == null || end == null || !start.isAfter(end);
        from.setForeground(start == null || !ordered ? Theme.SUNDAY : Theme.TEXT);
        to.setForeground(end == null || !ordered ? Theme.SUNDAY : Theme.TEXT);
        if (start == null || end == null || !ordered) {
            message.setText(ordered ? "날짜는 2026-01-31처럼 적어 주세요." : "시작 날짜가 끝 날짜보다 늦습니다.");
            return;
        }
        List<Stats.Entry> matching = entries.stream()
                .filter(e -> passes(type, ALL_TYPES, e.type()) && passes(club, ALL_CLUBS, e.club())).toList();
        buckets = Stats.group(matching, start, end, unit);
        boolean clubs = unit == Stats.Unit.CLUB;
        if (clubs) { // 많은 소속부터 늘어놓는다.
            buckets = buckets.stream().sorted(Comparator.comparingDouble(measure.value).reversed()).toList();
        }
        trendLine.setEnabled(!clubs);
        Stats.Trend trend = trendLine.isSelected() ? Stats.trend(buckets, unit, LocalDate.now(), measure.value) : null;
        chart.show(buckets, unit, measure, trend);
        model.fireTableDataChanged();
        double km = buckets.stream().mapToDouble(Stats.Bucket::km).sum();
        int total = buckets.stream().mapToInt(Stats.Bucket::count).sum();
        distance.setText(StatsChart.kilometers(km));
        time.setText(StatsChart.hours(buckets.stream().map(Stats.Bucket::time).reduce(Duration.ZERO, Duration::plus)));
        count.setText(total + "회");
        long measured = matching.stream().filter(e -> e.km() > 0 && !e.date().isBefore(start) && !e.date().isAfter(end)).count();
        average.setText(measured == 0 ? "-" : StatsChart.kilometers(km / measured));
        message.setText((trend == null ? "" : describe(trend) + "   ") + (unit == Stats.Unit.WEEK ? "한 주는 일요일부터 토요일까지입니다." : " "));
        SwingUtilities.invokeLater(() -> { // 길면 최근 쪽부터 보여 준다.
            JScrollBar bar = scroll.getHorizontalScrollBar();
            bar.setValue(clubs ? 0 : bar.getMaximum());
        });
    }

    private String describe(Stats.Trend trend) {
        String each = switch (unit) {
            case DAY -> "하루";
            case WEEK -> "한 주";
            default -> "한 달";
        };
        double change = Math.abs(trend.slope());
        String amount = measure == Measure.TIME ? String.format(Locale.ROOT, "%.1f분", change * 60)
                : String.format(Locale.ROOT, change < 0.1 ? "%.3f" : "%.2f", change) + (measure == Measure.COUNT ? "회" : " km");
        if (amount.matches("0\\.0+\\D.*")) return "추세선(점선): 거의 변화가 없습니다.";
        return "추세선(점선): " + each + "에 " + amount + "씩 " + (trend.slope() > 0 ? "늘고" : "줄고") + " 있습니다.";
    }

    private final class Model extends AbstractTableModel {
        private static final String[] COLUMNS = {"구분", "거리", "시간", "횟수"};

        @Override
        public int getRowCount() {
            return buckets.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            Stats.Bucket b = buckets.get(unit == Stats.Unit.CLUB ? row : buckets.size() - 1 - row); // 최근 것이 위로 온다.
            return switch (column) {
                case 0 -> StatsChart.period(b, unit);
                case 1 -> StatsChart.kilometers(b.km());
                case 2 -> StatsChart.hours(b.time());
                default -> b.count() + "회";
            };
        }
    }
}
