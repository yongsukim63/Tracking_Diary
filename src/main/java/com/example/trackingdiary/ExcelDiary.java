package com.example.trackingdiary;

import com.example.trackingdiary.DiaryForm.Field;
import com.example.trackingdiary.ExcelFile.Cell;
import com.example.trackingdiary.ExcelFile.Style;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 일지를 운동일지 엑셀과 같은 열로 내보내고 읽어 들인다. */
final class ExcelDiary {
    /** 엑셀 한 줄. */
    record Row(LocalDate date, DiaryForm form, String text) {}

    /** 엑셀에서 온 줄과 짝이 맞지만 내용이 다른 일지. */
    record Change(Row row, DiaryStore.Track old) {}

    /**
     * 가져오면 달라질 내용.
     *
     * @param same    이미 같은 내용이 있는 줄 수
     * @param undated 내용은 있지만 날짜를 읽지 못한 줄 수
     * @param copies  엑셀과 모든 내용이 똑같은 GPX 없는 일지. 기록 없이 가져온 일지를 찾을 때 쓴다.
     */
    record Plan(List<Row> added, List<Change> changed, int same, int undated, List<ImportLog.Entry> copies) {}

    /** @param cut 엑셀 칸의 한도를 넘어 뒷부분을 자른 글의 수 */
    record Exported(int count, int cut) {}

    private static final List<String> HEADERS = List.of("날짜", "운동명", "장소", "날씨", "시작(시:분)", "종료(시:분:초)",
            "훈련종류", "거리(km)", "체중(kg)", "심박수", "훈련내용", "소속", "공지", "공지종류", "특징", "신발", "특이사항", "상승고도(m)", "하강고도(m)",
            "고친 공지점수", "고친 산행점수", "최고고도(m)", "최저고도(m)"); // 다른 엑셀의 쌓인 점수 열과 헷갈리지 않게 이름을 달리한다.
    private static final int[] WIDTHS = {12, 38, 26, 9, 11, 14, 10, 9, 9, 8, 50, 9, 9, 10, 9, 26, 40, 12, 12, 14, 14, 12, 12};
    private static final Pattern DATE = Pattern.compile("(\\d{4})\\s*[-./년]\\s*(\\d{1,2})\\s*[-./월]\\s*(\\d{1,2}).*");
    private static final Pattern SHOES = Pattern.compile("(?m)^▶\\s*신\\s*발\\s*:(.*)$");
    private static final List<Field> NUMBERS = List.of(Field.DISTANCE, Field.ASCENT, Field.DESCENT, Field.HIGHEST, Field.LOWEST, Field.WEIGHT, Field.HEART,
            Field.NOTICE_SCORE, Field.HIKE_SCORE);
    private static final int DAY_SECONDS = 86_400;

    private ExcelDiary() {}

    static Exported write(DiaryStore store, Predicate<LocalDate> chosen, Path file) throws IOException {
        List<List<Cell>> rows = new ArrayList<>();
        rows.add(HEADERS.stream().map(h -> new Cell(h, false, Style.HEADER)).toList());
        int cut = 0;
        for (LocalDate date : store.dates()) {
            if (!chosen.test(date)) continue;
            List<Row> day = new ArrayList<>();
            for (DiaryStore.Track t : store.journals(date)) {
                DiaryForm form = t.form();
                if (t.summary() != null) form = form.fill(DiaryWriter.form(t.summary(), t.summary().zone()));
                day.add(new Row(date, form, t.text()));
            }
            day.sort(Comparator.comparing(r -> r.form.time(Field.START), Comparator.nullsLast(Comparator.naturalOrder())));
            for (Row row : day) {
                if (row.text.length() > ExcelFile.MAX_TEXT) cut++;
                rows.add(cells(row));
            }
        }
        ExcelFile.write(file, "운동일지", WIDTHS, rows);
        return new Exported(rows.size() - 1, cut);
    }

    private static List<Cell> cells(Row row) {
        DiaryForm f = row.form;
        String text = row.text.length() > ExcelFile.MAX_TEXT ? row.text.substring(0, ExcelFile.MAX_TEXT) : row.text;
        List<Cell> cells = new ArrayList<>();
        cells.add(Cell.number(row.date.toEpochDay() - LocalDate.of(1899, 12, 30).toEpochDay(), Style.DATE));
        for (Field field : List.of(Field.NAME, Field.PLACE, Field.WEATHER, Field.START, Field.END, Field.TYPE,
                Field.DISTANCE, Field.WEIGHT, Field.HEART)) cells.add(cell(f, field));
        cells.add(Cell.text(text));
        for (Field field : DiaryForm.DERIVED) cells.add(Cell.text(f.shown(field)));
        cells.add(cell(f, Field.FEATURE));
        cells.add(cell(f, Field.SHOES));
        String remark = f.get(Field.REMARK);
        cells.add(Cell.text(remark.substring(0, Math.min(remark.length(), ExcelFile.MAX_TEXT))));
        cells.add(cell(f, Field.ASCENT));
        cells.add(cell(f, Field.DESCENT));
        cells.add(cell(f, Field.NOTICE_SCORE));
        cells.add(cell(f, Field.HIKE_SCORE));
        cells.add(cell(f, Field.HIGHEST));
        cells.add(cell(f, Field.LOWEST));
        return cells;
    }

    /** 시각과 수는 엑셀에서 계산할 수 있게 수로 적는다. 알아볼 수 없는 값은 적힌 글 그대로 둔다. */
    private static Cell cell(DiaryForm form, Field field) {
        LocalTime time = field == Field.START || field == Field.END ? form.time(field) : null;
        if (time != null) {
            return Cell.number(time.toSecondOfDay() / (double) DAY_SECONDS, field == Field.START ? Style.MINUTES : Style.SECONDS);
        }
        double number = NUMBERS.contains(field) ? form.number(field) : Double.NaN;
        return Double.isNaN(number) ? Cell.text(form.get(field)) : Cell.number(number, Style.NORMAL);
    }

    /** 엑셀을 읽어 보관 중인 일지와 견준다. 아무것도 바꾸지 않는다. */
    static Plan plan(DiaryStore store, Path file) throws IOException {
        ExcelFile.Book book = ExcelFile.read(file);
        Map<String, String> merged = new ShoeStore(store.root()).merged();
        Set<Row> rows = new LinkedHashSet<>(); // 여러 시트에 겹친 줄은 한 번만 가져온다.
        int undated = 0;
        boolean found = false;
        for (ExcelFile.Sheet sheet : book.sheets()) {
            Map<Integer, String> columns = null;
            for (Map<Integer, Cell> cells : sheet.rows()) {
                if (columns == null) {
                    columns = columns(cells);
                    continue;
                }
                Row row = row(columns, cells, book.from1904());
                if (row == null) continue;
                String shoes = row.form.get(Field.SHOES), kept = merged.get(shoes);
                if (kept != null) row = new Row(row.date, row.form.with(Field.SHOES, kept), ShoeStore.rename(row.text, shoes, kept));
                if (row.date == null) undated++;
                else rows.add(row);
            }
            found |= columns != null;
        }
        if (!found) throw new IOException("'날짜'와 '운동명'(또는 '훈련명') 제목이 있는 표를 찾지 못했습니다.");

        List<Row> added = new ArrayList<>();
        List<Change> changed = new ArrayList<>();
        List<ImportLog.Entry> copies = new ArrayList<>();
        int same = 0;
        Map<LocalDate, List<DiaryStore.Track>> existing = new HashMap<>();
        for (Row row : rows) {
            List<DiaryStore.Track> day = existing.get(row.date);
            if (day == null) existing.put(row.date, day = new ArrayList<>(store.journals(row.date)));
            // 같은 시각에 시작한 일지가 둘이면 이름까지 같은 것을 먼저 고른다.
            DiaryStore.Track old = null;
            for (DiaryStore.Track t : day) {
                if (!matches(row.form, t)) continue;
                boolean named = t.form().get(Field.NAME).equals(row.form.get(Field.NAME));
                if (old == null || named) old = t;
                if (named) break;
            }
            if (old == null) {
                added.add(row);
                continue;
            }
            day.remove(old);
            // 내보낼 때 GPX로 채운 고도는 일지에 없어도 바뀐 것으로 보지 않는다.
            DiaryForm kept = old.form().fill(DiaryWriter.climb(old.summary()));
            boolean equal = tidy(row.form.fill(kept)).equals(tidy(kept))
                    && (row.text.isBlank() || lines(row.text).equals(lines(old.text())));
            if (!equal) {
                changed.add(new Change(row, old));
                continue;
            }
            same++;
            // 엑셀에 없는 내용을 더 적어 둔 일지는 똑같은 것으로 보지 않는다.
            if (old.summary() == null && (old.file() == null || DiaryStore.isNote(old.file()))
                    && tidy(row.form).equals(tidy(old.form())) && lines(row.text).equals(lines(old.text()))) {
                copies.add(ImportLog.Entry.of(row.date, old.file(), old.text(), old.form(), null));
            }
        }
        return new Plan(added, changed, same, undated, copies);
    }

    /** 엑셀의 빈칸은 원래 일지의 값을 남긴다. */
    private static DiaryForm merged(Row row, DiaryStore.Track old) {
        return row.form.fill(old.form());
    }

    /** 일지와 신발을 저장하고, 취소할 수 있게 기록을 남긴다.
     *  @return 새로 만든 일지 가운데 가장 늦은 날짜. 새 일지가 없으면 null */
    static LocalDate apply(DiaryStore store, Plan plan, boolean replace) throws IOException {
        ImportLog log = new ImportLog();
        try {
            LocalDate last = apply(store, plan, replace, log);
            log.shoes.addAll(new ShoeStore(store.root()).addMissing(shoes(plan, replace)));
            return last;
        } finally {
            log.save(store.root()); // 도중에 실패해도 그때까지 넣은 일지는 취소할 수 있게 한다.
        }
    }

    private static LocalDate apply(DiaryStore store, Plan plan, boolean replace, ImportLog log) throws IOException {
        LocalDate last = null;
        for (Row row : plan.added) {
            Path file = store.addJournal(row.date, row.text, row.form);
            log.entries.add(ImportLog.Entry.of(row.date, file, row.text, row.form, null));
            if (last == null || row.date.isAfter(last)) last = row.date;
        }
        if (!replace) return last;
        for (Change c : plan.changed) {
            String text = c.row.text.isBlank() ? c.old.text() : c.row.text;
            DiaryForm form = merged(c.row, c.old);
            log.entries.add(ImportLog.Entry.of(c.row.date, c.old.file(), text, form,
                    new ImportLog.Old(c.old.text(), c.old.form())));
            store.writeText(c.row.date, c.old.file(), text);
            store.writeForm(c.row.date, c.old.file(), form);
        }
        return last;
    }

    /** 신발 목록에 없던 이름. */
    static Set<String> shoes(Plan plan, boolean replace) {
        Set<String> names = new LinkedHashSet<>();
        for (Row row : plan.added) names.add(row.form.get(Field.SHOES));
        if (replace) for (Change c : plan.changed) names.add(c.row.form.get(Field.SHOES));
        names.remove("");
        return names;
    }

    /** 같은 날 출발 시각이 같거나, 이름이 같고 출발 시각이 어긋나지 않으면 같은 일지로 본다. */
    private static boolean matches(DiaryForm row, DiaryStore.Track track) throws IOException {
        DiaryForm old = track.form();
        if (track.summary() != null) old = old.fill(DiaryWriter.form(track.summary(), track.summary().zone()));
        LocalTime a = row.time(Field.START), b = old.time(Field.START);
        if (a != null && b != null) return a.withSecond(0).equals(b.withSecond(0));
        return !row.get(Field.NAME).isEmpty() && row.get(Field.NAME).equals(old.get(Field.NAME));
    }

    /** 같은 값을 다르게 적은 것(5:36과 05:36, 8.90과 8.9)을 맞춘다. */
    private static DiaryForm tidy(DiaryForm form) {
        Map<Field, String> values = new EnumMap<>(Field.class);
        form.values().forEach((field, value) -> {
            if (field == Field.HEART && form.number(field) == 0) return; // 엑셀의 0처럼 재지 않은 것으로 본다.
            LocalTime time = field == Field.START || field == Field.END ? form.time(field) : null;
            boolean number = NUMBERS.contains(field) && !Double.isNaN(form.number(field));
            values.put(field, time != null ? DiaryForm.format(field, time) : number ? plain(form.number(field)) : value);
        });
        return new DiaryForm(values);
    }

    static String lines(String text) {
        return String.join("\n", text.lines().map(String::stripTrailing).toList()).strip();
    }

    /** 제목 줄이면 열 번호와 제목, 아니면 null. */
    private static Map<Integer, String> columns(Map<Integer, Cell> cells) {
        Map<Integer, String> columns = new HashMap<>();
        cells.forEach((column, cell) -> columns.put(column, cell.value().replaceAll("\\s+|\\(.*", "")));
        Set<String> names = new HashSet<>(columns.values());
        return names.contains("날짜") && (names.contains("운동명") || names.contains("훈련명")) ? columns : null;
    }

    private static Row row(Map<Integer, String> columns, Map<Integer, Cell> cells, boolean from1904) {
        LocalDate date = null;
        String text = "";
        DiaryForm form = DiaryForm.EMPTY;
        for (var e : cells.entrySet()) {
            Cell cell = e.getValue();
            switch (columns.getOrDefault(e.getKey(), "")) {
                case "날짜" -> date = date(cell, from1904);
                case "운동명", "훈련명" -> form = form.with(Field.NAME, word(cell));
                case "장소" -> form = form.with(Field.PLACE, word(cell));
                case "날씨" -> form = form.with(Field.WEATHER, word(cell));
                case "시작" -> form = form.with(Field.START, time(cell, Field.START));
                case "종료" -> form = form.with(Field.END, time(cell, Field.END));
                case "운동종류", "훈련종류" -> form = form.with(Field.TYPE, word(cell));
                case "거리" -> form = form.with(Field.DISTANCE, word(cell));
                case "상승고도" -> form = form.with(Field.ASCENT, word(cell));
                case "하강고도" -> form = form.with(Field.DESCENT, word(cell));
                case "최고고도" -> form = form.with(Field.HIGHEST, word(cell));
                case "최저고도" -> form = form.with(Field.LOWEST, word(cell));
                case "고친공지점수" -> form = form.with(Field.NOTICE_SCORE, word(cell));
                case "고친산행점수" -> form = form.with(Field.HIKE_SCORE, word(cell));
                case "체중" -> form = form.with(Field.WEIGHT, word(cell));
                case "심박수" -> form = form.with(Field.HEART, number(cell) == 0 ? "" : word(cell)); // 재지 않은 날은 0이다.
                case "소속" -> form = form.with(Field.CLUB, word(cell));
                case "공지" -> form = form.with(Field.NOTICE, word(cell));
                case "공지종류", "공지내용" -> form = form.with(Field.NOTICE_KIND, word(cell));
                case "특징" -> form = form.with(Field.FEATURE, word(cell));
                case "신발" -> form = form.with(Field.SHOES, word(cell));
                case "특이사항" -> form = form.with(Field.REMARK, cell.value());
                case "운동내용", "훈련내용" -> text = cell.value().replace("\r\n", "\n").replace('\r', '\n');
                default -> { }
            }
        }
        // 날씨나 체중만 미리 채워 둔 줄은 아직 쓰지 않은 일지다.
        DiaryForm filled = form;
        boolean written = !text.isBlank() || List.of(Field.NAME, Field.PLACE, Field.START, Field.TYPE, Field.DISTANCE, Field.REMARK)
                .stream().anyMatch(field -> !filled.get(field).isEmpty());
        if (!written) return null;
        Matcher shoes = SHOES.matcher(text);
        if (form.get(Field.SHOES).isEmpty() && shoes.find()) form = form.with(Field.SHOES, shoes.group(1));
        return new Row(date, form.withoutDerived(), text);
    }

    private static String plain(double number) {
        // 4.6이 4.5999999999999996으로 저장되는 오차를 없앤다.
        BigDecimal value = new BigDecimal(number).round(new MathContext(10)).stripTrailingZeros();
        return value.scale() < 0 ? value.setScale(0).toPlainString() : value.toPlainString();
    }

    private static double number(Cell cell) {
        if (!cell.number()) return Double.NaN;
        try {
            return Double.parseDouble(cell.value());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static String word(Cell cell) {
        double number = number(cell);
        return Double.isNaN(number) ? cell.value() : plain(number);
    }

    private static String time(Cell cell, Field field) {
        double number = number(cell);
        if (!Double.isNaN(number)) {
            long seconds = Math.floorMod(Math.round((number - Math.floor(number)) * DAY_SECONDS), DAY_SECONDS);
            return DiaryForm.format(field, LocalTime.ofSecondOfDay(seconds));
        }
        LocalTime time = DiaryForm.EMPTY.with(field, cell.value()).time(field);
        return time == null ? cell.value() : DiaryForm.format(field, time);
    }

    private static LocalDate date(Cell cell, boolean from1904) {
        double number = number(cell);
        if (!Double.isNaN(number)) {
            if (number < 1 || number > 2_958_465) return null;
            return (from1904 ? LocalDate.of(1904, 1, 1) : LocalDate.of(1899, 12, 30)).plusDays((long) number);
        }
        Matcher m = DATE.matcher(cell.value().strip());
        if (!m.matches()) return null;
        try {
            return LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
        } catch (DateTimeException e) {
            return null;
        }
    }
}
