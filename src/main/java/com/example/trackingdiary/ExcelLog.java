package com.example.trackingdiary;

import com.example.trackingdiary.DiaryForm.Field;
import com.example.trackingdiary.ExcelFile.Cell;
import com.example.trackingdiary.ExcelFile.Style;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** 일지를 운동일지 통합 문서의 전체운동일지, 행산산행일지, 행산공지산행 시트와 같은 표로 내보낸다. */
final class ExcelLog {
    private static final Set<String> BAREFOOT = Set.of("등산", "달리기", "걷기", "대체훈련", "인터벌", "지속");
    private static final List<String> SUMS = List.of("운동회수", "전체운동", "맨발횟수", "전체맨발", "산행횟수", "전체산행",
            "행산산행거리", "행산산행회수", "행산공지거리", "행산공지회수", "야등공지횟수", "원정공지횟수", "근교공지횟수",
            "천지산행횟수", "천지전체", "그린산행횟수", "근교공지횟수", "원정공지횟수", "야등공지횟수", "천지공지횟수", "천지공지");
    private static final String[] CLIMB = {"상승고도(m)", "하강고도(m)", "최고고도(m)", "최저고도(m)"};
    /** 달마다 적는 합계의 수. 뒤의 천지와 그린은 맨 위 누적에만 적는다. */
    private static final int MONTHLY = 13;
    private static final Set<Integer> KILOMETERS = Set.of(1, 3, 5, 6, 8, 14, 20);
    private static final Set<Integer> RED = Set.of(0, 7, 9, 10, 11, 12, 13, 17);
    private static final int[] ALL_WIDTHS = {9, 12, 9, 8, 9, 11, 44, 10, 13, 13, 7, 7, 13, 10, 10, 10, 10, 10, 12, 11,
            11, 12, 11, 12, 11, 12, 14, 14, 14, 14, 14, 14, 14, 14, 12, 14, 14, 14, 14, 14, 12, 13, 13, 13, 13};
    private static final int[] CLUB_WIDTHS = {8, 10, 12, 10, 9, 9, 11, 50, 10, 13, 13, 7, 7, 13, 12, 11, 13, 13, 13, 13};

    private ExcelLog() {}

    /** 일지 한 줄. 연번과 공지수, 누적은 처음부터 센 값이다. */
    private static final class Entry {
        LocalDate date;
        String name, type, club, kind, feature;
        /** 공지 칸이 공지인지. 공지종류는 공지가 아닌 산행에도 있다. */
        boolean announced;
        double km;
        /** 시각을 적지 않았으면 -1. */
        int minutes = -1;
        /** 상승, 하강, 최고, 최저고도(m). 모르면 NaN. */
        /** 합계에 넣는 거리. 전기자전거, 배, 차량은 0이다. */
        final double counted;
        double ascent, descent, highest, lowest;
        int notice, score, number, noticeSum, scoreSum;
        double kmSum;

        Entry(LocalDate date, DiaryForm f) {
            this.date = date;
            name = f.get(Field.NAME);
            type = f.get(Field.TYPE);
            club = f.shown(Field.CLUB);
            kind = f.shown(Field.NOTICE_KIND);
            announced = f.shown(Field.NOTICE).equals("공지");
            feature = f.get(Field.FEATURE);
            double number = f.number(Field.DISTANCE);
            km = Double.isNaN(number) ? 0 : number;
            counted = DiaryForm.uncounted(type) ? 0 : km;
            LocalTime start = f.time(Field.START), end = f.time(Field.END);
            if (start != null && end != null) minutes = (int) DiaryWriter.elapsed(start, end).toMinutes();
            ascent = f.number(Field.ASCENT);
            descent = f.number(Field.DESCENT);
            highest = f.number(Field.HIGHEST);
            lowest = f.number(Field.LOWEST);
            notice = f.noticeScore();
            score = f.hikeScore(date);
        }

        boolean is(String value) {
            return club.equals(value);
        }

        boolean hangsan() {
            return is("행산") || is("(행산)");
        }

        double hangsanKm() {
            return hangsan() ? counted : 0;
        }

        double noticeKm() {
            return announced ? hangsanKm() : 0;
        }

        double[] sums() {
            double[] s = new double[SUMS.size()];
            if (DiaryForm.uncounted(type)) return s;
            s[0] = 1;
            s[1] = km;
            s[2] = BAREFOOT.contains(type) ? 1 : 0;
            s[3] = type.equals("자전거") ? 0 : km;
            s[4] = type.equals("등산") ? 1 : 0;
            s[5] = type.equals("등산") ? km : 0;
            s[6] = hangsanKm();
            s[8] = noticeKm();
            if (is("행산")) {
                s[7] = 1 + (kind.equals("해외원정") && DiaryForm.abroadCounts(date) ? 1 : 0) + (feature.equals("정기산행") ? 1 : 0);
                s[10] = announced && kind.equals("야등") ? 1 : 0;
                s[11] = !announced ? 0 : kind.equals("원정") ? 1 : kind.equals("해외원정") ? 2 : 0;
                s[12] = announced && kind.equals("근교") ? 1 : 0;
                s[9] = s[10] + s[11] + s[12];
            } else if (is("천지")) {
                s[13] = 1;
                s[14] = km;
                s[16] = kind.equals("근교") ? 1 : 0;
                s[17] = kind.equals("원정") || kind.equals("해외원정") ? 1 : 0;
                s[18] = kind.equals("야등") ? 1 : 0;
                s[19] = s[16] + s[17] + s[18];
                s[20] = kind.equals("비공지") ? 0 : km;
            } else if (is("그린")) {
                s[15] = 1;
            }
            return s;
        }
    }

    /** 정한 달의 일지. 앞의 일지는 연번과 누적에만 넣는다. */
    static ExcelDiary.Exported month(DiaryStore store, YearMonth month, Path file) throws IOException {
        YearMonth before = month.minusMonths(1);
        return write(store, month.atDay(1), month.plusMonths(1).atDay(1), false, "~" + before.getYear() + "년 " + before.getMonthValue() + "월",
                month.getYear() + "년 " + month.getMonthValue() + "월", file);
    }

    /** 정한 해부터의 일지. 행산 시트에는 그 전의 산행도 모두 넣는다. */
    static ExcelDiary.Exported since(DiaryStore store, int year, Path file) throws IOException {
        return write(store, LocalDate.of(year, 1, 1), LocalDate.MAX, true, "~" + (year - 1) + "년", year + "년~", file);
    }

    private static ExcelDiary.Exported write(DiaryStore store, LocalDate from, LocalDate to, boolean allClub,
                                             String before, String label, Path file) throws IOException {
        ScoreBase base = ScoreBase.load(store.root());
        List<Entry> entries = read(store, from, to, allClub, base);
        List<Entry> chosen = entries.stream().filter(e -> !e.date.isBefore(from)).toList();
        List<Entry> club = (allClub ? entries : chosen).stream().filter(Entry::hangsan).toList();
        ExcelFile.write(file, List.of(
                new ExcelFile.Table("전체운동일지", ALL_WIDTHS, 4, 0, all(entries, from, before, label)),
                new ExcelFile.Table("행산산행일지", CLUB_WIDTHS, 2, 1, club(club, entries, true)),
                new ExcelFile.Table("행산공지산행", without(CLUB_WIDTHS, 1), 2, 1,
                        club(club.stream().filter(e -> e.announced).toList(), entries, false))));
        return new ExcelDiary.Exported(chosen.size(), 0);
    }

    private static int[] without(int[] values, int index) {
        int[] result = Arrays.copyOf(values, values.length - 1);
        System.arraycopy(values, index + 1, result, index, result.length - index);
        return result;
    }

    private static List<Entry> read(DiaryStore store, LocalDate from, LocalDate to, boolean allClub, ScoreBase base) throws IOException {
        List<LocalDate> dates = store.dates().stream().filter(date -> date.isBefore(to)).toList();
        List<List<DiaryForm>> days;
        try { // GPX를 읽는 데 오래 걸려 여러 날짜를 함께 읽는다.
            days = dates.parallelStream().map(date -> {
                try {
                    return day(store, date, !date.isBefore(from), allClub);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }).toList();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < dates.size(); i++) {
            LocalDate date = dates.get(i);
            for (DiaryForm form : days.get(i)) {
                Entry e = new Entry(date, form), last = entries.isEmpty() ? null : entries.get(entries.size() - 1);
                e.number = entries.size() + 1;
                // 점수를 정해 둔 날이 지나면 그 점수에서 이어 센다.
                boolean first = last == null || !base.covers(last.date);
                e.noticeSum = e.notice + (first && base.covers(date) ? base.notice() : last == null ? 0 : last.noticeSum);
                e.scoreSum = e.score + (first && base.covers(date) ? base.hike() : last == null ? 0 : last.scoreSum);
                e.kmSum = e.counted + (last == null ? 0 : last.kmSum);
                entries.add(e);
            }
        }
        return entries;
    }

    /** 그날의 운동을 시작한 차례로 읽는다.
     *  @param shown 전체운동일지에 나오는 날인지 */
    private static List<DiaryForm> day(DiaryStore store, LocalDate date, boolean shown, boolean allClub) throws IOException {
        List<DiaryForm> day = new ArrayList<>();
        // 표에 쓸 값이 다 적힌 일지는 GPX를 읽지 않아 빨리 끝난다. 표에 나오지 않는 일지의 고도는 몰라도 된다.
        for (DiaryStore.Track t : store.journals(date, f -> complete(f) && (hasClimb(f)
                || !shown && !(allClub && f.shown(Field.CLUB).contains("행산"))))) {
            DiaryForm form = t.form();
            if (t.summary() != null) form = form.fill(DiaryWriter.form(t.summary(), t.summary().zone()));
            // 운동을 적지 않은 하루 일기는 세지 않는다.
            if (List.of(Field.NAME, Field.TYPE, Field.DISTANCE).stream().allMatch(f -> t.form().get(f).isEmpty())
                    && t.summary() == null) continue;
            day.add(form);
        }
        day.sort(Comparator.comparing(f -> f.time(Field.START), Comparator.nullsLast(Comparator.naturalOrder())));
        return day;
    }

    private static boolean hasClimb(DiaryForm form) {
        return List.of(Field.ASCENT, Field.DESCENT, Field.HIGHEST, Field.LOWEST).stream().noneMatch(f -> form.get(f).isEmpty());
    }

    private static boolean complete(DiaryForm form) {
        return !form.get(Field.NAME).isEmpty() && !form.get(Field.TYPE).isEmpty() && !Double.isNaN(form.number(Field.DISTANCE))
                && form.time(Field.START) != null && form.time(Field.END) != null;
    }

    private static List<List<Cell>> all(List<Entry> entries, LocalDate from, String before, String label) {
        double[] past = new double[SUMS.size()], now = new double[SUMS.size()], month = new double[SUMS.size()];
        List<List<Cell>> rows = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (e.date.isBefore(from)) {
                add(past, e.sums());
                continue;
            }
            add(now, e.sums());
            add(month, e.sums());
            List<Cell> row = new ArrayList<>(List.of(whole(e.number, Style.LABEL), day(e.date), whole(e.notice, Style.LABEL),
                    whole(e.noticeSum, Style.LABEL), text(e.club, Style.LABEL), text(e.kind, Style.LABEL),
                    text(e.name, Style.FILL), text(e.type, Style.FILL)));
            row.addAll(time(e));
            for (double km : new double[] {e.counted, e.type.equals("자전거") ? 0 : e.counted, e.type.equals("등산") ? e.km : 0,
                    e.hangsanKm(), e.noticeKm(), e.kmSum}) row.add(decimal(km, Style.BOX_DECIMAL));
            row.add(text(e.feature, Style.LABEL));
            // 달의 마지막 줄에 그달의 합계를 적는다.
            if (i + 1 == entries.size() || !YearMonth.from(entries.get(i + 1).date).equals(YearMonth.from(e.date))) {
                row.addAll(sums(month, MONTHLY));
                Arrays.fill(month, 0);
            }
            // 원본의 열 자리가 밀리지 않게 고도는 맨 뒤에 적는다.
            while (row.size() < 20 + SUMS.size()) row.add(null);
            row.addAll(climb(e));
            rows.add(row);
        }
        double[] total = past.clone();
        add(total, now);
        List<List<Cell>> table = new ArrayList<>();
        table.add(top("전체누적", total));
        table.add(top(before, past));
        table.add(top(label, now));
        List<Cell> titles = new ArrayList<>(titles("연번", "산행일", "공지여부", "공지수", "소속", "공지내용", "산행명", "운동종류",
                "운동거리(km)", "운동시간(분)", "시간", "분", "페이스(km/h)", "전체운동", "전체맨발", "전체산행", "행산전체", "행산공지", "전체누적", "특징"));
        for (int i = 0; i < SUMS.size(); i++) titles.add(text(SUMS.get(i), RED.contains(i) ? Style.TITLE_RED : Style.LABEL));
        titles.addAll(titles(CLIMB));
        table.add(titles);
        table.addAll(rows);
        return table;
    }

    /** @param score 산행점수 열을 넣을지. 행산공지산행에는 없다. */
    private static List<List<Cell>> club(List<Entry> chosen, List<Entry> entries, boolean score) {
        // 앞의 산행은 표에 없어도 연번과 누적에 넣는다.
        List<List<Cell>> rows = new ArrayList<>();
        int number = 0;
        double sum = 0, shown = 0;
        Set<Entry> wanted = new java.util.HashSet<>(chosen);
        for (Entry e : entries) {
            if (!e.hangsan() || !score && !e.announced) continue;
            number++;
            sum += e.counted;
            if (!wanted.contains(e)) continue;
            shown += e.counted;
            List<Cell> row = new ArrayList<>(List.of(whole(number, Style.BOX)));
            if (score) row.add(whole(e.scoreSum, Style.BOX));
            row.addAll(List.of(day(e.date), whole(e.notice, Style.LABEL), whole(e.noticeSum, Style.LABEL), text(e.club, Style.LABEL),
                    text(e.kind, Style.LABEL), text(e.name, Style.FILL), text(e.type, Style.FILL)));
            row.addAll(time(e));
            row.add(decimal(sum, Style.BOX_DECIMAL));
            row.add(text(e.feature, Style.LABEL));
            row.addAll(climb(e));
            rows.add(row);
        }
        List<Cell> titles = new ArrayList<>(titles("연번", "산행점수", "산행일", "공지여부", "공지수", "소속", "공지내용", "산행명", "운동종류",
                "운동거리(km)", "운동시간(분)", "시간", "분", "페이스(km/h)", "전체누적", "특징"));
        if (!score) titles.remove(1);
        int columns = titles.size();
        titles.addAll(titles(CLIMB));
        List<Cell> top = new ArrayList<>(java.util.Collections.nCopies(columns - 3, null));
        top.add(text("산행거리", Style.SUM_RED));
        top.add(decimal(shown, Style.SUM_RED_DECIMAL));
        List<List<Cell>> table = new ArrayList<>(List.of(top, titles));
        table.addAll(rows);
        return table;
    }

    private static List<Cell> climb(Entry e) {
        return Arrays.stream(new double[] {e.ascent, e.descent, e.highest, e.lowest})
                .mapToObj(m -> Double.isNaN(m) ? text("", Style.BOX) : whole((int) Math.round(m), Style.BOX)).toList();
    }

    /** 거리, 시간(분), 시간, 분, 페이스. */
    private static List<Cell> time(Entry e) {
        List<Cell> cells = new ArrayList<>(List.of(decimal(e.km, Style.FILL_DECIMAL)));
        boolean known = e.minutes >= 0;
        cells.add(known ? whole(e.minutes, Style.FILL) : text("", Style.FILL));
        cells.add(known ? whole(e.minutes / 60, Style.BOX) : text("", Style.BOX));
        cells.add(known ? whole(e.minutes % 60, Style.BOX) : text("", Style.BOX));
        cells.add(e.minutes > 0 ? decimal(e.km / e.minutes * 60, Style.BOX_DECIMAL) : text("", Style.BOX));
        return cells;
    }

    private static List<Cell> top(String label, double[] sums) {
        List<Cell> row = new ArrayList<>(java.util.Collections.nCopies(18, null));
        row.add(text(label, Style.LABEL));
        row.add(null);
        row.addAll(sums(sums, SUMS.size()));
        return row;
    }

    private static List<Cell> sums(double[] sums, int count) {
        List<Cell> cells = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            cells.add(KILOMETERS.contains(i) ? decimal(sums[i], Style.SUM_DECIMAL)
                    : whole((int) sums[i], RED.contains(i) ? Style.SUM_RED : Style.SUM));
        }
        return cells;
    }

    private static void add(double[] to, double[] more) {
        for (int i = 0; i < to.length; i++) to[i] += more[i];
    }

    private static List<Cell> titles(String... names) {
        Set<String> filled = Set.of("산행일", "산행명", "운동종류", "운동거리(km)", "운동시간(분)");
        return Arrays.stream(names).map(n -> text(n, filled.contains(n) ? Style.TITLE_FILL : Style.LABEL)).toList();
    }

    private static Cell text(String value, Style style) {
        return new Cell(value, false, style);
    }

    private static Cell whole(int value, Style style) {
        return new Cell(Integer.toString(value), true, style);
    }

    /** 더하면서 생기는 끝자리 오차를 없앤다. */
    private static Cell decimal(double value, Style style) {
        return Cell.number(Math.round(value * 10_000) / 10_000.0, style);
    }

    private static Cell day(LocalDate date) {
        return Cell.number(date.toEpochDay() - LocalDate.of(1899, 12, 30).toEpochDay(), Style.FILL_DATE);
    }
}
