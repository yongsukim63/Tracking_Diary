package com.example.trackingdiary;

import com.example.trackingdiary.DiaryForm.Field;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;

/** 운동일지 엑셀과 같은 입력칸. */
final class FormPanel extends JPanel {
    private final Map<Field, JTextComponent> texts = new EnumMap<>(Field.class);
    private final JComboBox<String> shoes = new JComboBox<>();
    /** 훈련명에 따라 자동으로 정해지는 칸. */
    private final JTextField club = new JTextField(), notice = new JTextField(), noticeKind = new JTextField();
    private final Consumer<Field> onEdit;
    private final List<JComponent> inputs = new ArrayList<>();
    private boolean loading;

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

        JButton manage = new JButton("신발 목록");
        manage.setFont(Theme.font(Font.PLAIN, 12));
        manage.setToolTipText("신발을 등록하고 누적 거리를 봅니다");
        manage.addActionListener(e -> onManageShoes.run());
        shoes.addActionListener(e -> {
            if (!loading) onEdit.accept(Field.SHOES);
        });
        place(Field.SHOES, shoes, 5, 0, 2);
        add(manage, at(5, 3, 1, 0));
        derived("소속", club, 6, 0);
        derived("공지", notice, 6, 2);
        derived("공지내용", noticeKind, 7, 0);
        choice(Field.FEATURE, DiaryForm.FEATURES, 7, 2);
    }

    private static GridBagConstraints at(int row, int column, int width, double weight) {
        return new GridBagConstraints(column, row, width, 1, weight, 0, GridBagConstraints.WEST,
                GridBagConstraints.HORIZONTAL, new Insets(2, column == 0 ? 0 : 6, 2, 0), 0, 0);
    }

    private void derived(String name, JTextField output, int row, int column) {
        output.setEditable(false);
        output.setFocusable(false);
        output.setToolTipText("훈련명에 따라 자동으로 정해집니다");
        place(name, output, row, column, 1);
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
        showState();
        onEdit.accept(field);
    }

    /** 알아볼 수 없는 값을 붉게 표시하고, 훈련명으로 정해지는 칸을 보여 준다. */
    private void showState() {
        DiaryForm form = form();
        texts.forEach((field, input) -> input.setForeground(form.invalid(field) ? Theme.SUNDAY : Theme.TEXT));
        boolean named = !form.get(Field.NAME).isEmpty();
        club.setText(named ? form.club() : "");
        notice.setText(named ? form.notice() : "");
        noticeKind.setText(named ? form.noticeKind() : "");
    }

    DiaryForm form() {
        Map<Field, String> values = new EnumMap<>(Field.class);
        texts.forEach((field, input) -> values.put(field, input.getText()));
        values.put(Field.SHOES, shoes.getSelectedItem() == null ? "" : shoes.getSelectedItem().toString());
        return new DiaryForm(values);
    }

    void show(DiaryForm form, List<String> shoeNames, boolean editable) {
        loading = true;
        texts.forEach((field, input) -> {
            if (input.getText().equals(form.get(field))) return;
            input.setText(form.get(field));
            input.setCaretPosition(0);
        });
        setShoes(shoeNames, form.get(Field.SHOES));
        inputs.forEach(input -> input.setEnabled(editable));
        loading = false;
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
