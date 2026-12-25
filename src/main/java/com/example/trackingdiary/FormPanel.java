package com.example.trackingdiary;

import com.example.trackingdiary.DiaryForm.Field;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.KeyboardFocusManager;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;

/** 운동일지 엑셀과 같은 입력칸. */
final class FormPanel extends JPanel {
    private final Map<Field, JTextComponent> texts = new EnumMap<>(Field.class);
    private static final List<Field> SCORES = List.of(Field.NOTICE_SCORE, Field.HIKE_SCORE);
    /** 점수 칸에 마지막으로 계산해 넣은 점수. 칸의 값이 이와 같으면 직접 고치지 않은 것이다. */
    private final Map<Field, String> counted = new EnumMap<>(Field.class);
    private LocalDate date = LocalDate.now();
    /** 계산해 보여 주기만 하는 칸. */
    private final JTextField noticeTotal = new JTextField(), hikeTotal = new JTextField();
    private final JComboBox<String> shoes = new JComboBox<>();
    /** 소속, 공지, 공지종류를 마지막으로 맞춘 운동명. */
    private DiaryForm named = DiaryForm.EMPTY;
    private final Consumer<Field> onEdit;
    private final List<JComponent> inputs = new ArrayList<>();
    private boolean loading;
    /** 지금 글이 바뀌고 있는 칸. 바뀌는 도중에는 그 칸을 다시 채울 수 없다. */
    private Field editing;

    /** @param onEdit 사용자가 고친 칸으로 부른다.
     *  @param onManageShoes 신발 목록을 열 때 부른다. */
    FormPanel(Consumer<Field> onEdit, Runnable onManageShoes) {
        super(new GridBagLayout());
        this.onEdit = onEdit;
        setOpaque(false);
        setAlignmentX(Component.LEFT_ALIGNMENT);
        text(Field.NAME, 0, 0, 3);
        text(Field.PLACE, 1, 0, 3);
        choice(Field.WEATHER, DiaryForm.WEATHERS, 2, 0);
        choice(Field.TYPE, DiaryForm.TYPES, 2, 2);
        text(Field.START, 3, 0, 1).setToolTipText("시:분 (예: 05:36)");
        text(Field.END, 3, 2, 1).setToolTipText("시:분:초 (예: 10:27:00). 초는 생략해도 됩니다");
        text(Field.DISTANCE, 4, 0, 1);
        text(Field.WEIGHT, 4, 2, 1);
        text(Field.ASCENT, 5, 0, 1).setToolTipText("오르막을 모두 더한 높이입니다. 비어 있으면 GPX로 계산해 채웁니다");
        text(Field.DESCENT, 5, 2, 1).setToolTipText("내리막을 모두 더한 높이입니다. 비어 있으면 GPX로 계산해 채웁니다");

        text(Field.HIGHEST, 6, 0, 1).setToolTipText("가장 높은 곳의 고도입니다. 비어 있으면 GPX로 채웁니다");
        text(Field.LOWEST, 6, 2, 1).setToolTipText("가장 낮은 곳의 고도입니다. 비어 있으면 GPX로 채웁니다");
        JButton manage = new JButton("신발 목록");
        manage.setFont(Theme.font(Font.PLAIN, 12));
        manage.setToolTipText("신발을 등록하고 누적 거리를 봅니다");
        manage.addActionListener(e -> onManageShoes.run());
        shoes.addActionListener(e -> {
            if (!loading) onEdit.accept(Field.SHOES);
        });
        text(Field.HEART, 7, 0, 1);
        place(Field.SHOES, shoes, 8, 0, 2);
        add(manage, at(8, 3, 1, 0));
        choice(Field.CLUB, DiaryForm.CLUBS, 9, 0);
        choice(Field.NOTICE, DiaryForm.NOTICES, 9, 2);
        choice(Field.NOTICE_KIND, DiaryForm.NOTICE_KINDS, 10, 0);
        choice(Field.FEATURE, DiaryForm.FEATURES, 10, 2);
        score(Field.NOTICE_SCORE, 0, "이번 산행의 공지점수입니다. 행산 공지 1점, 해외원정·교육산행 공지 2점, 공지가 아닌 교육산행 1점");
        score(Field.HIKE_SCORE, 2, "이번 산행의 산행점수입니다. 행산 산행 1점, 해외원정 2점(2024년부터), 정기산행은 1점 추가");
        total("총공지점수", noticeTotal, 12, 0, "이 일지까지 쌓인 행산 공지점수입니다");
        total("총산행점수", hikeTotal, 12, 2, "이 일지까지 쌓인 행산 산행점수입니다");
        remark(13);
        for (Field field : DiaryForm.DERIVED) {
            texts.get(field).setToolTipText("운동명에 적으면 따라 채워지고, 여기서 고르면 운동명에도 들어갑니다");
        }
    }

    private static GridBagConstraints at(int row, int column, int width, double weight) {
        return new GridBagConstraints(column, row, width, 1, weight, 0, GridBagConstraints.WEST,
                GridBagConstraints.HORIZONTAL, new Insets(2, column == 0 ? 0 : 6, 2, 0), 0, 0);
    }

    /** 계산해 채우지만 직접 고칠 수도 있는 점수 칸. */
    private void score(Field field, int column, String help) {
        JTextField input = text(field, 11, column, 1);
        input.setToolTipText("<html>" + help + ".<br>회칙이 다르면 직접 고칠 수 있습니다. 고친 점수는 굵게 나오고, 지우면 다시 자동으로 계산합니다</html>");
        input.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                countScores();
            }
        });
    }

    /** 계산한 점수를 다시 채운다. 직접 고친 점수와 지금 비워 둔 채 적고 있는 칸은 그대로 둔다. */
    private void countScores() {
        DiaryForm form = form();
        boolean outer = loading;
        loading = true;
        for (Field field : SCORES) {
            JTextComponent input = texts.get(field);
            String now = String.valueOf(field == Field.NOTICE_SCORE ? form.countedNotice() : form.countedHike(date));
            boolean auto = input.getText().isBlank() ? !input.isFocusOwner() : input.getText().equals(counted.get(field));
            counted.put(field, now);
            if (auto && field != editing && !input.getText().equals(now)) input.setText(now);
        }
        loading = outer;
        showState();
    }

    private void total(String name, JTextField output, int row, int column, String help) {
        output.setEditable(false);
        output.setFocusable(false);
        output.setDropTarget(null);
        output.setToolTipText(help);
        place(name, output, row, column, 1);
    }

    /** 이 일지의 점수와 이 일지까지 쌓인 점수를 보여 준다. 쌓인 점수는 아직 세지 못했으면 비운다.
     *  @param before 앞의 일지까지 쌓인 공지점수와 산행점수. 모르면 null */
    void showScores(LocalDate date, int[] before) {
        this.date = date;
        countScores();
        DiaryForm form = form();
        int notice = form.noticeScore(), hike = form.hikeScore(date);
        noticeTotal.setText(before == null ? "" : String.valueOf(before[0] + notice));
        hikeTotal.setText(before == null ? "" : String.valueOf(before[1] + hike));
    }

    private void place(Field field, JComponent input, int row, int column, int width) {
        place(field.label, input, row, column, width);
        inputs.add(input);
    }

    private void place(String name, JComponent input, int row, int column, int width) {
        JLabel label = new JLabel(name);
        label.setFont(Theme.font(Font.PLAIN, 12));
        label.setForeground(Theme.MUTED);
        label.setLabelFor(input);
        add(label, at(row, column, 1, 0));
        input.setFont(Theme.font(Font.PLAIN, 13));
        input.getAccessibleContext().setAccessibleName(name);
        input.setPreferredSize(new Dimension(60, 26)); // 긴 글이 칸을 넓히지 않게 한다.
        add(input, at(row, column + 1, width, 1));
    }

    /** 여러 줄을 적는 특이사항 칸. */
    private void remark(int row) {
        JTextArea input = new JTextArea();
        input.setLineWrap(true);
        input.setWrapStyleWord(true);
        input.setFont(Theme.font(Font.PLAIN, 13));
        input.setBorder(BorderFactory.createEmptyBorder(3, 4, 3, 4));
        // Tab은 글자로 넣지 않고 다른 칸처럼 다음 칸으로 옮긴다.
        input.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null);
        input.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, null);
        JScrollPane scroll = new JScrollPane(input, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        scroll.addMouseWheelListener(e -> { // 안에서 굴릴 것이 없으면 전체를 굴린다.
            Component page = SwingUtilities.getAncestorOfClass(JScrollPane.class, this);
            if (page != null && !scroll.getVerticalScrollBar().isShowing()) page.dispatchEvent(SwingUtilities.convertMouseEvent(scroll, e, page));
        });
        place(Field.REMARK, scroll, row, 0, 3);
        scroll.setPreferredSize(new Dimension(60, 62));
        scroll.setMinimumSize(new Dimension(60, 62));
        input.getAccessibleContext().setAccessibleName(Field.REMARK.label);
        inputs.set(inputs.indexOf(scroll), input);
        listen(Field.REMARK, input);
    }

    private JTextField text(Field field, int row, int column, int width) {
        JTextField input = new JTextField();
        place(field, input, row, column, width);
        listen(field, input);
        return input;
    }

    private void choice(Field field, List<String> choices, int row, int column) {
        JComboBox<String> input = new JComboBox<>(choices.toArray(String[]::new));
        input.setEditable(true); // 목록에 없는 값도 적을 수 있다.
        input.setSelectedItem("");
        place(field, input, row, column, 1);
        listen(field, (JTextComponent) input.getEditor().getEditorComponent());
    }

    private void listen(Field field, JTextComponent input) {
        texts.put(field, input);
        input.setDropTarget(null); // 칸 위에 놓은 GPX 파일도 창이 받게 한다.
        input.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                changed(field);
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                changed(field);
            }

            @Override
            public void changedUpdate(DocumentEvent e) {}
        });
        if (field != Field.START && field != Field.END) return;
        input.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                LocalTime time = form().time(field);
                if (time == null || input.getText().equals(DiaryForm.format(field, time))) return;
                input.setText(DiaryForm.format(field, time));
            }
        });
    }

    private void changed(Field field) {
        if (loading) return;
        editing = field;
        try {
            follow(field);
        } finally {
            editing = null;
        }
    }

    private void follow(Field field) {
        if (field == Field.NAME) followName();
        if (DiaryForm.DERIVED.contains(field)) putInName(field);
        countScores();
        onEdit.accept(field);
    }

    /** 운동명을 고치면 소속, 공지, 공지종류도 맞춘다. 직접 고친 칸은 운동명에 새 값을 적었을 때만 바꾼다. */
    private void followName() {
        DiaryForm next = DiaryForm.EMPTY.with(Field.NAME, texts.get(Field.NAME).getText());
        loading = true;
        for (Field field : DiaryForm.DERIVED) {
            JTextComponent input = texts.get(field);
            String before = named.derived(field), now = next.derived(field);
            boolean written = !now.equals(before) && !List.of("", "개인", "비공지").contains(now);
            if (written || input.getText().isBlank() || input.getText().equals(before)) input.setText(now);
        }
        loading = false;
        named = next;
    }

    /** 고른 소속, 공지, 공지종류를 운동명에 넣는다. */
    private void putInName(Field field) {
        JTextComponent input = texts.get(Field.NAME);
        DiaryForm form = DiaryForm.EMPTY.with(Field.NAME, input.getText());
        for (Field each : DiaryForm.DERIVED) form = form.with(each, texts.get(each).getText());
        String name = form.nameWith(field);
        if (name.equals(form.get(Field.NAME)) || name.equals(input.getText())) return;
        loading = true; // 운동명을 따라 칸을 다시 바꾸지 않게 한다.
        input.setText(name);
        loading = false;
        named = DiaryForm.EMPTY.with(Field.NAME, name);
    }

    /** 알아볼 수 없는 값을 붉게 표시한다. */
    private void showState() {
        DiaryForm form = form();
        texts.forEach((field, input) -> input.setForeground(form.invalid(field) ? Theme.SUNDAY : Theme.TEXT));
        for (Field field : SCORES) texts.get(field).setFont(Theme.font(form.get(field).isEmpty() ? Font.PLAIN : Font.BOLD, 13));
    }

    DiaryForm form() {
        Map<Field, String> values = new EnumMap<>(Field.class);
        texts.forEach((field, input) -> values.put(field, input.getText().strip().equals(counted.get(field)) ? "" : input.getText()));
        values.put(Field.SHOES, shoes.getSelectedItem() == null ? "" : shoes.getSelectedItem().toString());
        return new DiaryForm(values).withoutDerived();
    }

    void show(LocalDate date, DiaryForm form, List<String> shoeNames, boolean editable) {
        loading = true;
        this.date = date;
        counted.clear();
        texts.forEach((field, input) -> {
            if (input.getText().equals(form.shown(field))) return;
            input.setText(form.shown(field));
            input.setCaretPosition(0);
        });
        named = form;
        setShoes(shoeNames, form.get(Field.SHOES));
        inputs.forEach(input -> input.setEnabled(editable));
        // 새로 보여 준 일지의 빈 점수 칸은 커서가 있어도 채운다.
        counted.put(Field.NOTICE_SCORE, String.valueOf(form.countedNotice()));
        counted.put(Field.HIKE_SCORE, String.valueOf(form.countedHike(date)));
        for (Field field : SCORES) if (form.get(field).isEmpty()) texts.get(field).setText(counted.get(field));
        loading = false;
        showState();
    }

    /** 빈칸에만 값을 보여 준다. 사용자가 고친 것이 아니므로 알리지 않는다. */
    void fillBlanks(DiaryForm values) {
        boolean outer = loading;
        loading = true;
        values.values().forEach((field, value) -> {
            JTextComponent input = texts.get(field);
            if (input.isEnabled() && !input.isFocusOwner() && input.getText().isBlank()) input.setText(value);
        });
        loading = outer;
        showState();
    }

    /** 고를 신발을 바꾼다. 일지에 적힌 신발은 목록에 없어도 남긴다. */
    void setShoes(List<String> names, String selected) {
        boolean outer = loading;
        loading = true;
        List<String> items = new ArrayList<>(names);
        items.add(0, "");
        if (!items.contains(selected)) items.add(selected);
        shoes.setModel(new DefaultComboBoxModel<>(items.toArray(String[]::new)));
        shoes.setSelectedItem(selected);
        loading = outer;
    }
}
