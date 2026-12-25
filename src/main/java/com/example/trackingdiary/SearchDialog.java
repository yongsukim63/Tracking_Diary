package com.example.trackingdiary;

import com.example.trackingdiary.DiaryForm.Field;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;

/** 일지를 찾아 목록으로 보여 주는 창. 열어 둔 채 일지를 볼 수 있다. */
final class SearchDialog extends JDialog {
    private static final String[] COLUMNS = {"날짜", "운동명", "장소", "거리(km)", "찾은 내용"};
    private static final String HELP = "운동명, 장소, 후기 글, 신발 등에서 찾습니다. 여러 낱말을 띄어 쓰면 모두 들어 있는 일지만 나옵니다. (예: 행산 관악산, 2024-05 야등)";

    private final DiaryStore store;
    private final Consumer<JournalSearch.Entry> onOpen;
    private final JTextField input = new JTextField();
    private final JLabel status = new JLabel(HELP);
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final Timer typing = new Timer(150, e -> search());
    /** 아직 읽지 못했으면 null. */
    private List<JournalSearch.Entry> entries;
    private int loadId;

    /** @param onOpen 고른 일지로 부른다. */
    SearchDialog(Window owner, DiaryStore store, Consumer<JournalSearch.Entry> onOpen) {
        super(owner, "일지 검색", ModalityType.MODELESS);
        this.store = store;
        this.onOpen = onOpen;
        typing.setRepeats(false);
        input.setFont(Theme.font(Font.PLAIN, 15));
        input.getAccessibleContext().setAccessibleName("검색어");
        input.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                typing.restart();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                typing.restart();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {}
        });
        on(input, KeyEvent.VK_ENTER, this::openSelected);
        on(input, KeyEvent.VK_DOWN, () -> {
            if (table.getRowCount() == 0) return;
            if (table.getSelectedRow() < 0) table.setRowSelectionInterval(0, 0);
            table.requestFocusInWindow();
        });
        status.setFont(Theme.font(Font.PLAIN, 12));
        status.setForeground(Theme.MUTED);

        table.setFont(Theme.font(Font.PLAIN, 13));
        table.getTableHeader().setFont(Theme.font(Font.PLAIN, 12));
        table.getTableHeader().setReorderingAllowed(false);
        table.setRowHeight(26);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        int[] widths = {90, 270, 130, 65, 345};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        on(table, KeyEvent.VK_ENTER, this::openSelected);
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && table.rowAtPoint(e.getPoint()) >= 0) openSelected();
            }
        });
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(900, 420));

        JPanel top = new JPanel(new BorderLayout(0, 6));
        top.add(input, BorderLayout.NORTH);
        top.add(status, BorderLayout.CENTER);
        JLabel hint = new JLabel("두 번 클릭하거나 Enter를 누르면 그 일지를 엽니다.");
        hint.setFont(Theme.font(Font.PLAIN, 12));
        hint.setForeground(Theme.MUTED);
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBorder(BorderFactory.createEmptyBorder(14, 14, 12, 14));
        root.add(top, BorderLayout.NORTH);
        root.add(scroll, BorderLayout.CENTER);
        root.add(hint, BorderLayout.SOUTH);
        root.registerKeyboardAction(e -> setVisible(false), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        setContentPane(root);
        pack();
        setLocationRelativeTo(owner);
    }

    private static void on(JComponent component, int key, Runnable action) {
        component.getInputMap().put(KeyStroke.getKeyStroke(key, 0), "search" + key);
        component.getActionMap().put("search" + key, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    /** 창을 앞에 띄우고, 그사이 바뀐 일지까지 찾도록 다시 읽는다. */
    void open() {
        setVisible(true);
        toFront();
        input.requestFocusInWindow();
        input.selectAll();
        load();
    }

    private void load() {
        int id = ++loadId;
        if (entries == null) status.setText("일지를 읽는 중입니다…");
        new SwingWorker<List<JournalSearch.Entry>, Void>() {
            @Override
            protected List<JournalSearch.Entry> doInBackground() throws Exception {
                return JournalSearch.load(store);
            }

            @Override
            protected void done() {
                if (id != loadId) return;
                try {
                    entries = get();
                    search();
                } catch (InterruptedException | ExecutionException e) {
                    status.setText("일지를 읽지 못했습니다: " + (e.getCause() == null ? e : e.getCause()).getMessage());
                }
            }
        }.execute();
    }

    private void search() {
        if (entries == null) return; // 다 읽으면 다시 찾는다.
        String query = input.getText();
        JournalSearch.Entry before = selected();
        model.show(JournalSearch.find(entries, query), query);
        int row = before == null ? -1 : model.indexOf(before);
        if (row < 0 && table.getRowCount() > 0) row = 0;
        if (row >= 0) {
            table.setRowSelectionInterval(row, row);
            table.scrollRectToVisible(table.getCellRect(row, 0, true));
        }
        status.setText(query.isBlank() ? HELP : model.found.isEmpty() ? "찾은 일지가 없습니다." : String.format("%,d건을 찾았습니다. 최근 일지부터 보여 줍니다.", model.found.size()));
    }

    private JournalSearch.Entry selected() {
        int row = table.getSelectedRow();
        return row < 0 ? null : model.found.get(row);
    }

    private void openSelected() {
        if (typing.isRunning()) { // 방금 적은 검색어의 결과가 아닌 일지를 열지 않는다.
            typing.stop();
            search();
        }
        JournalSearch.Entry entry = selected();
        if (entry != null) onOpen.accept(entry);
    }

    private static final class Model extends AbstractTableModel {
        private List<JournalSearch.Entry> found = List.of();
        private String query = "";

        void show(List<JournalSearch.Entry> found, String query) {
            this.found = found;
            this.query = query;
            fireTableDataChanged();
        }

        /** 다시 읽어도 같은 일지를 고른 채로 둔다. */
        int indexOf(JournalSearch.Entry entry) {
            for (int i = 0; i < found.size(); i++) {
                JournalSearch.Entry e = found.get(i);
                if (e.date().equals(entry.date()) && java.util.Objects.equals(e.file(), entry.file())) return i;
            }
            return -1;
        }

        @Override
        public int getRowCount() {
            return found.size();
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
            JournalSearch.Entry e = found.get(row);
            return switch (column) {
                case 0 -> e.date().toString();
                case 1 -> e.name();
                case 2 -> e.form().get(Field.PLACE);
                case 3 -> e.form().get(Field.DISTANCE);
                default -> e.excerpt(query);
            };
        }
    }
}
