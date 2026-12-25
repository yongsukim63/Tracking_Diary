package com.example.trackingdiary;

import com.example.trackingdiary.DiaryForm.Field;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** 엑셀에서 한 번에 가져온 일지의 기록. 가져오기를 취소할 때 그사이 고친 일지를 가려낸다. */
final class ImportLog {
    /**
     * 가져온 일지 하나.
     *
     * @param journal 일지 파일의 앞부분 이름. 하루 일기면 빈 글
     * @param text    가져온 직후의 글
     * @param old     바꾸기 전의 내용. 새로 추가한 일지면 null
     */
    record Entry(LocalDate date, String journal, String text, DiaryForm form, Old old) {
        static Entry of(LocalDate date, Path file, String text, DiaryForm form, Old old) {
            return new Entry(date, file == null ? "" : file.getFileName().toString(), text, form, old);
        }

        Path file(DiaryStore store) {
            return journal.isEmpty() ? null : store.root().resolve(date.toString()).resolve(journal);
        }
    }

    record Old(String text, DiaryForm form) {}

    /** @param entries 가져온 그대로여서 취소할 일지
     *  @param kept    그 뒤에 고치거나 옮겨서 남길 일지의 수 */
    record Undo(List<Entry> entries, int kept) {
        long removed() {
            return entries.stream().filter(e -> e.old == null).count();
        }
    }

    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("'import-'yyyyMMdd-HHmmss'.undo'");
    private static final int VERSION = 1;

    final List<Entry> entries = new ArrayList<>();
    /** 가져오면서 신발 목록에 더한 이름. */
    final List<String> shoes = new ArrayList<>();

    /** 가장 최근에 가져온 기록 파일. 없으면 null. */
    static Path latest(Path root) throws IOException {
        if (!Files.isDirectory(root)) return null;
        try (Stream<Path> files = Files.list(root)) {
            return files.filter(f -> f.getFileName().toString().matches("import-\\d{8}-\\d{6}\\.undo"))
                    .max(Path::compareTo).orElse(null);
        }
    }

    static LocalDateTime time(Path file) {
        return LocalDateTime.parse(file.getFileName().toString(), NAME);
    }

    void save(Path root) throws IOException {
        if (entries.isEmpty()) return;
        LocalDateTime time = LocalDateTime.now();
        while (Files.exists(root.resolve(NAME.format(time)))) time = time.plusSeconds(1);
        Path file = root.resolve(NAME.format(time)), temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                new GZIPOutputStream(Files.newOutputStream(temp))))) {
            out.writeInt(VERSION);
            out.writeInt(shoes.size());
            for (String name : shoes) write(out, name);
            out.writeInt(entries.size());
            for (Entry e : entries) {
                write(out, e.date.toString());
                write(out, e.journal);
                write(out, e.text);
                write(out, e.form.write());
                out.writeBoolean(e.old != null);
                if (e.old == null) continue;
                write(out, e.old.text);
                write(out, e.old.form.write());
            }
        }
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    static ImportLog load(Path file) throws IOException {
        ImportLog log = new ImportLog();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new GZIPInputStream(Files.newInputStream(file))))) {
            if (in.readInt() != VERSION) throw new IOException("새 버전에서 만든 가져오기 기록입니다.");
            for (int i = in.readInt(); i > 0; i--) log.shoes.add(read(in));
            for (int i = in.readInt(); i > 0; i--) {
                LocalDate date = LocalDate.parse(read(in));
                String journal = read(in), text = read(in);
                DiaryForm form = DiaryForm.read(read(in));
                log.entries.add(new Entry(date, journal, text, form,
                        in.readBoolean() ? new Old(read(in), DiaryForm.read(read(in))) : null));
            }
        }
        return log;
    }

    /** writeUTF는 64KB를 넘는 글을 쓰지 못한다. */
    private static void write(DataOutputStream out, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String read(DataInputStream in) throws IOException {
        return new String(in.readNBytes(in.readInt()), StandardCharsets.UTF_8);
    }

    /** 지금 일지와 견준다. 아무것도 바꾸지 않는다. */
    Undo check(DiaryStore store) throws IOException {
        Map<String, String> merged = new ShoeStore(store.root()).merged();
        List<Entry> same = new ArrayList<>();
        for (Entry e : entries) {
            DiaryForm form = e.form;
            String text = e.text, shoe = form.get(Field.SHOES), kept = merged.get(shoe);
            if (kept != null) { // 신발을 합쳐 이름만 바뀐 일지는 고친 것으로 보지 않는다.
                form = form.with(Field.SHOES, kept);
                text = ShoeStore.rename(text, shoe, kept);
            }
            if (store.readForm(e.date, e.file(store)).equals(form)
                    && ExcelDiary.lines(store.readText(e.date, e.file(store))).equals(ExcelDiary.lines(text))) same.add(e);
        }
        return new Undo(same, entries.size() - same.size());
    }

    /** 추가한 일지는 지우고 바꾼 일지는 되돌린다. 더는 쓰지 않고 적어 둔 것도 없는 신발은 목록에서 뺀다. */
    void undo(DiaryStore store, Undo undo) throws IOException {
        for (Entry e : undo.entries) {
            if (e.old == null) {
                store.removeJournal(e.date, e.file(store));
            } else {
                store.writeText(e.date, e.file(store), e.old.text);
                store.writeForm(e.date, e.file(store), e.old.form);
            }
        }
        ShoeStore shoeStore = new ShoeStore(store.root());
        Set<String> unused = new HashSet<>(shoes);
        unused.removeAll(shoeStore.usage().keySet());
        List<ShoeStore.Shoe> list = shoeStore.load();
        if (list.removeIf(s -> unused.contains(s.name()) && s.bought().isEmpty() && s.memo().isEmpty())) shoeStore.save(list);
    }
}
