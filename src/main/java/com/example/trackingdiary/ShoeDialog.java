package com.example.trackingdiary;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;

/** 신발을 등록하고 누적 거리를 보는 창. 고치는 대로 저장한다. */
final class ShoeDialog extends JDialog {
    private static final String[] COLUMNS = {"신발", "구입일", "사용 중", "누적 거리", "횟수", "메모"};

    private final ShoeStore store;
    private final List<ShoeStore.Shoe> shoes;
    private final Map<String, ShoeStore.Usage> usage;
    private final Model model = new Model();
    private final JTable table = new JTable(model);

    ShoeDialog(Window owner, ShoeStore store) throws IOException {
        super(owner, "신발 목록", ModalityType.APPLICATION_MODAL);
        this.store = store;
        shoes = store.load();
        usage = store.usage();
        table.setFont(Theme.font(Font.PLAIN, 13));
        table.getTableHeader().setFont(Theme.font(Font.PLAIN, 12));
        table.setRowHeight(26);
        table.putClientProperty("terminateEditOnFocusLost", true);
        int[] widths = {210, 90, 60, 80, 50, 170};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(680, 280));

        JLabel hint = new JLabel("구입일과 메모는 칸을 두 번 클릭해 적습니다. '사용 중'을 끄면 고르는 목록에서 빠집니다.");
        hint.setFont(Theme.font(Font.PLAIN, 12));
        hint.setForeground(Theme.MUTED);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(button("신발 추가", this::add));
        buttons.add(button("목록에서 삭제", this::remove));
        buttons.add(button("닫기", this::dispose));
        JPanel south = new JPanel(new BorderLayout(0, 8));
        south.add(hint, BorderLayout.NORTH);
        south.add(buttons, BorderLayout.CENTER);
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBorder(BorderFactory.createEmptyBorder(14, 14, 12, 14));
        root.add(scroll, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        setContentPane(root);
        pack();
        setLocationRelativeTo(owner);
    }

    private static JButton button(String text, Runnable action) {
        JButton button = new JButton(text);
        button.setFont(Theme.font(Font.PLAIN, 13));
        button.addActionListener(e -> action.run());
        return button;
    }

    private void add() {
        String name = JOptionPane.showInputDialog(this, "신발 이름을 적어 주세요.", "신발 추가", JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.isBlank()) return;
        ShoeStore.Shoe shoe = new ShoeStore.Shoe(name, "", true, "");
        if (shoes.stream().anyMatch(s -> s.name().equals(shoe.name()))) {
            JOptionPane.showMessageDialog(this, "이미 목록에 있는 신발입니다.", getTitle(), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        List<ShoeStore.Shoe> next = new ArrayList<>(shoes);
        next.add(shoe);
        save(next);
    }

    private void remove() {
        int row = table.getSelectedRow();
        if (row < 0) return;
        String question = shoes.get(row).name() + "\n목록에서 삭제할까요? 일지에 적힌 신발 이름은 그대로 남습니다.";
        if (JOptionPane.showConfirmDialog(this, question, getTitle(), JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        List<ShoeStore.Shoe> next = new ArrayList<>(shoes);
        next.remove(row);
        save(next);
    }

    private void save(List<ShoeStore.Shoe> next) {
        try {
            store.save(next);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "저장하지 못했습니다: " + e.getMessage(), getTitle(), JOptionPane.WARNING_MESSAGE);
            return;
        }
        shoes.clear();
        shoes.addAll(next);
        model.fireTableDataChanged();
    }

    private final class Model extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return shoes.size();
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
        public Class<?> getColumnClass(int column) {
            return column == 2 ? Boolean.class : String.class;
        }

        /** 이름을 바꾸면 이미 쓴 일지와 이어지지 않으므로 고치지 못하게 한다. */
        @Override
        public boolean isCellEditable(int row, int column) {
            return column == 1 || column == 2 || column == 5;
        }

        @Override
        public Object getValueAt(int row, int column) {
            ShoeStore.Shoe shoe = shoes.get(row);
            ShoeStore.Usage used = usage.getOrDefault(shoe.name(), ShoeStore.Usage.NONE);
            return switch (column) {
                case 0 -> shoe.name();
                case 1 -> shoe.bought();
                case 2 -> shoe.active();
                case 3 -> String.format(Locale.ROOT, "%,.1f km", used.km());
                case 4 -> used.count() + "회";
                default -> shoe.memo();
            };
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            ShoeStore.Shoe old = shoes.get(row);
            List<ShoeStore.Shoe> next = new ArrayList<>(shoes);
            next.set(row, switch (column) {
                case 1 -> new ShoeStore.Shoe(old.name(), value.toString(), old.active(), old.memo());
                case 2 -> new ShoeStore.Shoe(old.name(), old.bought(), (Boolean) value, old.memo());
                default -> new ShoeStore.Shoe(old.name(), old.bought(), old.active(), value.toString());
            });
            save(next);
        }
    }
}
