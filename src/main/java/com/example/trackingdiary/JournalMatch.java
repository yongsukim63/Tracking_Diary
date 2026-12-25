package com.example.trackingdiary;

import com.example.trackingdiary.DiaryForm.Field;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;

/** 불러온 GPX를 그날 먼저 써 둔 일지 가운데 어디에 넣을지 정한다. */
final class JournalMatch {
    /** 새 일지로 두는 것을 뜻하는 번호. */
    static final int NEW = -1;
    /** 시작 시각이 이보다 많이 다르면 다른 운동으로 본다. */
    private static final long LIMIT = Duration.ofHours(2).toMinutes();
    private static final String ADD = "새 일지로 추가";

    /** @param start 출발한 시각. 모르면 null */
    record Item(LocalDate date, String name, LocalTime start) {}

    private JournalMatch() {}

    /** 하루치 GPX와 일지를 시작 시각이 가까운 것부터 하나씩 짝짓는다. 시각을 모르는 것은 마지막에 순서대로 짝짓는다.
     *  @return GPX마다 일지의 번호. 맞는 것이 없으면 NEW */
    static int[] match(List<LocalTime> tracks, List<LocalTime> journals) {
        record Pair(int track, int journal, long minutes) {}
        List<Pair> pairs = new ArrayList<>();
        for (int t = 0; t < tracks.size(); t++) {
            for (int j = 0; j < journals.size(); j++) {
                LocalTime a = tracks.get(t), b = journals.get(j);
                long minutes = a == null || b == null ? LIMIT + 1 : Math.abs(Duration.between(a, b).toMinutes());
                if (a == null || b == null || minutes <= LIMIT) pairs.add(new Pair(t, j, minutes));
            }
        }
        pairs.sort(Comparator.comparingLong(Pair::minutes));
        int[] result = new int[tracks.size()];
        Arrays.fill(result, NEW);
        Set<Integer> used = new HashSet<>();
        for (Pair p : pairs) if (result[p.track] == NEW && used.add(p.journal)) result[p.track] = p.journal;
        return result;
    }

    /** 일지를 알아볼 수 있게 시작 시각, 이름, 거리를 이어 적는다. */
    static String label(DiaryStore.Track journal) {
        DiaryForm form = journal.form();
        String name = new DayRecord(journal.text(), List.of(), List.of(), List.of(), null, form).headline();
        if (name.isEmpty()) name = "하루 일기";
        if (name.length() > 40) name = name.substring(0, 39) + "…";
        String distance = form.get(Field.DISTANCE);
        return (form.get(Field.START) + " " + name).strip() + (distance.isEmpty() ? "" : " (" + distance + "km)");
    }

    /**
     * GPX마다 넣을 일지를 묻는다. 시각이 맞는 일지를 미리 골라 둔다.
     *
     * @param journals 날짜마다 GPX가 없는 일지. 하나도 없는 날짜의 GPX는 묻지 않는다.
     * @param joining 이미 보관한 GPX의 일지를 합치는 중인지. 그러면 새 일지로 두는 선택은 없다.
     * @return GPX마다 그날 일지의 번호나 NEW. 취소하면 null
     */
    static int[] ask(Component parent, List<Item> items, Map<LocalDate, List<DiaryStore.Track>> journals, boolean joining) {
        int[] result = new int[items.size()];
        Arrays.fill(result, NEW);
        List<JComboBox<String>> boxes = new ArrayList<>();
        JPanel rows = new JPanel(new GridBagLayout());
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            List<DiaryStore.Track> choices = journals.getOrDefault(item.date, List.of());
            JComboBox<String> box = null;
            if (!choices.isEmpty()) {
                box = new JComboBox<>();
                box.setRenderer(plain());
                for (DiaryStore.Track journal : choices) box.addItem(label(journal));
                if (!joining) box.addItem(ADD);
                box.setFont(Theme.font(Font.PLAIN, 13));
                JLabel name = new JLabel();
                name.putClientProperty("html.disable", true);
                name.setText(item.date + (item.start == null ? "" : " " + DiaryForm.format(Field.START, item.start)) + "  " + item.name);
                name.setFont(Theme.font(Font.PLAIN, 13));
                name.setLabelFor(box);
                rows.add(name, new GridBagConstraints(0, i, 1, 1, 0, 0, GridBagConstraints.WEST, 0, new Insets(3, 0, 3, 14), 0, 0));
                rows.add(box, new GridBagConstraints(1, i, 1, 1, 1, 0, GridBagConstraints.WEST, GridBagConstraints.HORIZONTAL, new Insets(3, 0, 3, 0), 0, 0));
            }
            boxes.add(box);
        }
        if (boxes.stream().allMatch(b -> b == null)) return result;
        for (LocalDate date : journals.keySet()) preselect(date, items, journals.get(date), boxes, joining);

        JScrollPane scroll = new JScrollPane(rows);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        Dimension size = scroll.getPreferredSize();
        scroll.setPreferredSize(new Dimension(Math.min(860, size.width + 24), Math.min(360, size.height + 4)));
        String lead = joining ? "어느 텍스트 일지와 합칠까요?\n두 일지에 다르게 적은 값은 텍스트 일지의 것을 남기고, 빈칸은 GPX 일지로 채웁니다."
                : "그날 먼저 쓴 일지가 있습니다. 궤적을 넣을 일지를 골라 주세요.\n일지에 적은 내용은 그대로 두고 빈칸만 GPX로 채웁니다.";
        String warning = "";
        while (true) {
            Object[] options = {joining ? "합치기" : "넣기", "취소"};
            if (JOptionPane.showOptionDialog(parent, new Object[] {lead + warning, scroll}, joining ? "일지 합치기" : "GPX를 넣을 일지", JOptionPane.DEFAULT_OPTION,
                    JOptionPane.QUESTION_MESSAGE, null, options, options[0]) != 0) return null;
            Set<String> used = new HashSet<>();
            boolean twice = false;
            for (int i = 0; i < items.size(); i++) {
                JComboBox<String> box = boxes.get(i);
                if (box == null) continue;
                result[i] = !joining && box.getSelectedIndex() == box.getItemCount() - 1 ? NEW : box.getSelectedIndex();
                if (result[i] != NEW && !used.add(items.get(i).date + "/" + result[i])) twice = true;
            }
            if (!twice) return result;
            warning = "\n\n같은 일지를 두 번 골랐습니다. 일지 하나에는 GPX를 하나만 넣을 수 있습니다.";
        }
    }

    private static void preselect(LocalDate date, List<Item> items, List<DiaryStore.Track> journals, List<JComboBox<String>> boxes,
                                  boolean joining) {
        List<Integer> indexes = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) if (items.get(i).date.equals(date) && boxes.get(i) != null) indexes.add(i);
        List<LocalTime> starts = new ArrayList<>(), written = new ArrayList<>();
        for (int i : indexes) starts.add(items.get(i).start);
        for (DiaryStore.Track journal : journals) written.add(journal.form().time(Field.START));
        int[] best = match(starts, written);
        for (int n = 0; n < best.length; n++) {
            JComboBox<String> box = boxes.get(indexes.get(n));
            box.setSelectedIndex(best[n] != NEW ? best[n] : joining ? 0 : box.getItemCount() - 1);
        }
    }

    /** 일지에 적은 글이 HTML로 읽히지 않게 한다. */
    private static DefaultListCellRenderer plain() {
        DefaultListCellRenderer renderer = new DefaultListCellRenderer();
        renderer.putClientProperty("html.disable", true);
        return renderer;
    }
}
