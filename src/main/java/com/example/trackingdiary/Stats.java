package com.example.trackingdiary;

import com.example.trackingdiary.DiaryForm.Field;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/** 일지를 모아 기간별 운동량을 계산한다. */
final class Stats {
    enum Unit {
        DAY("일별"), WEEK("주별"), MONTH("월별"),
        /** 날짜가 아니라 소속으로 묶는다. */
        CLUB("소속별");

        final String label;

        Unit(String label) {
            this.label = label;
        }

        /** 그 날짜가 든 구간의 첫날. 한 주는 달력과 같이 일요일에 시작한다. */
        LocalDate start(LocalDate date) {
            return switch (this) {
                case DAY -> date;
                case WEEK -> date.minusDays(date.getDayOfWeek().getValue() % 7);
                case MONTH -> date.withDayOfMonth(1);
                case CLUB -> throw new IllegalStateException();
            };
        }

        LocalDate next(LocalDate start) {
            return switch (this) {
                case DAY -> start.plusDays(1);
                case WEEK -> start.plusWeeks(1);
                case MONTH -> start.plusMonths(1);
                case CLUB -> throw new IllegalStateException();
            };
        }
    }

    static final String NO_CLUB = "소속 없음";

    /** 일지 한 건의 운동. 적지 않은 거리와 시간은 0이다.
     *  @param announced 공지 칸이 공지인지 */
    record Entry(LocalDate date, String type, String club, boolean announced, double km, Duration time) {}

    /** 운동일지 엑셀의 합계와 같은 갈래. 한 운동이 여러 갈래에 든다. */
    enum Category {
        ALL("전체운동", e -> true),
        /** 자전거를 뺀 운동. */
        BAREFOOT("전체맨발", e -> !e.type.equals("자전거")),
        HIKING("전체산행", e -> e.type.equals("등산")),
        HANGSAN("행산전체", e -> e.club.equals("행산")),
        HANGSAN_NOTICE("행산공지", e -> e.club.equals("행산") && e.announced);

        final String label;
        final java.util.function.Predicate<Entry> has;

        Category(String label, java.util.function.Predicate<Entry> has) {
            this.label = label;
            this.has = has;
        }

        List<Entry> of(List<Entry> entries) {
            return entries.stream().filter(has).toList();
        }
    }

    /** 한 구간의 합계. from과 to는 고른 기간 밖을 뺀 첫날과 끝날이고, name은 소속으로 묶었을 때만 있다. */
    record Bucket(String name, LocalDate from, LocalDate to, double km, Duration time, int count) {
        Bucket plus(Entry e) {
            return new Bucket(name, from, to, km + e.km, time.plus(e.time), count + 1);
        }
    }

    private Stats() {}

    static List<Entry> read(DiaryStore store) throws IOException {
        return read(store, date -> true);
    }

    static List<Entry> read(DiaryStore store, java.util.function.Predicate<LocalDate> wanted) throws IOException {
        List<Entry> result = new ArrayList<>();
        for (LocalDate date : store.dates()) {
            if (!wanted.test(date)) continue;
            DiaryStore.Track route = store.route(date);
            boolean routeUsed = false;
            for (DiaryStore.Track t : store.journals(date, Stats::complete)) {
                TrackSummary measured = t.file() == null && route != null ? route.summary() : t.summary();
                routeUsed |= t.file() == null;
                add(result, date, t.form(), t.text(), measured);
            }
            if (route != null && !routeUsed) add(result, date, DiaryForm.EMPTY, "", route.summary());
        }
        return result;
    }

    /** 통계에 쓰는 값이 모두 적혀 있어 GPX로 잴 필요가 없는지. */
    private static boolean complete(DiaryForm form) {
        return !Double.isNaN(form.number(Field.DISTANCE)) && form.time(Field.START) != null && form.time(Field.END) != null
                && !form.get(Field.TYPE).isEmpty();
    }

    /** 직접 적은 값을 먼저 쓰고, 없으면 GPX로 잰 값을 쓴다. 운동을 적지 않은 일기는 세지 않는다. */
    private static void add(List<Entry> to, LocalDate date, DiaryForm form, String text, TrackSummary measured) {
        double km = form.number(Field.DISTANCE);
        if (Double.isNaN(km)) km = measured != null ? measured.distanceM() / 1000 : DiaryWriter.writtenDistanceM(text) / 1000;
        if (Double.isNaN(km)) km = 0;
        LocalTime start = form.time(Field.START), end = form.time(Field.END);
        Duration time = start != null && end != null ? DiaryWriter.elapsed(start, end)
                : measured != null ? measured.elapsed() : Duration.ZERO;
        String type = form.get(Field.TYPE);
        if (type.isEmpty() && measured != null && measured.activity() != Activity.UNKNOWN) type = measured.activity().label;
        if (DiaryForm.uncounted(type)) return;
        if (km > 0 || !time.isZero() || !type.isEmpty()) {
            String club = club(form.shown(Field.CLUB));
            to.add(new Entry(date, type, club.isEmpty() ? NO_CLUB : club,
                    form.shown(Field.NOTICE).equals("공지"), km, time));
        }
    }

    /** 이름 전체를 괄호로 싼 소속은 괄호가 없는 것과 같다. 예: (행산)은 행산. */
    static String club(String name) {
        String club = name.strip();
        while (club.matches("[(（][^()（）]+[)）]")) club = club.substring(1, club.length() - 1).strip();
        return club;
    }

    /** 기간을 나누지 않은 합계. 날짜는 없다. */
    static Bucket sum(List<Entry> entries) {
        Bucket sum = new Bucket(null, null, null, 0, Duration.ZERO, 0);
        for (Entry e : entries) sum = sum.plus(e);
        return sum;
    }

    private static List<Bucket> byClub(List<Entry> entries, LocalDate from, LocalDate to) {
        java.util.Map<String, Bucket> clubs = new java.util.TreeMap<>();
        for (Entry e : entries) {
            if (e.date.isBefore(from) || e.date.isAfter(to)) continue;
            clubs.put(e.club, clubs.getOrDefault(e.club, new Bucket(e.club, from, to, 0, Duration.ZERO, 0)).plus(e));
        }
        return new ArrayList<>(clubs.values());
    }

    /** 값의 흐름에 가장 가까운 직선. 가로축은 순서(0, 1, 2…)다.
     *  @param slope 한 구간에 늘어나는 양 */
    /** 이동평균을 낼 구간 수. 일별은 7일, 주별은 4주, 월별은 3개월이다. */
    static int window(Unit unit) {
        return switch (unit) {
            case DAY -> 7;
            case WEEK -> 4;
            case MONTH -> 3;
            case CLUB -> 0;
        };
    }

    /**
     * 구간마다 그 구간까지 최근 몇 구간의 평균. 기간 앞의 기록도 써서 첫 구간부터 값이 나오게 하고,
     * 기간 끝에 걸려 잘린 구간은 온전한 값으로 계산한다.
     *
     * @return group의 구간과 같은 순서. 첫 기록보다 앞을 보아야 하거나 아직 끝나지 않은 구간은 NaN.
     *         이을 수 있는 값이 둘보다 적으면 null
     */
    static double[] movingAverage(List<Entry> entries, LocalDate from, LocalDate to, Unit unit, LocalDate today,
                                  java.util.function.ToDoubleFunction<Bucket> value) {
        int window = window(unit);
        LocalDate first = entries.stream().map(Entry::date).min(LocalDate::compareTo).orElse(null);
        if (window == 0 || first == null) return null;
        LocalDate early = unit.start(from);
        for (int i = 1; i < window; i++) early = unit.start(early.minusDays(1));
        List<Bucket> all = group(entries, early, unit.next(unit.start(to)).minusDays(1), unit);
        double[] result = new double[all.size() - window + 1];
        int known = 0;
        for (int i = 0; i < result.length; i++) {
            boolean usable = !all.get(i).from.isBefore(unit.start(first)) && all.get(i + window - 1).to.isBefore(today);
            result[i] = usable ? all.subList(i, i + window).stream().mapToDouble(value).average().orElse(0) : Double.NaN;
            if (usable) known++;
        }
        return known < 2 ? null : result;
    }

    /** 기간을 구간으로 나눈다. 운동하지 않은 구간도 0으로 넣는다. */
    static List<Bucket> group(List<Entry> entries, LocalDate from, LocalDate to, Unit unit) {
        if (unit == Unit.CLUB) return byClub(entries, from, to);
        List<Bucket> result = new ArrayList<>();
        java.util.Map<LocalDate, Integer> index = new java.util.HashMap<>();
        for (LocalDate start = unit.start(from); !start.isAfter(to); start = unit.next(start)) {
            LocalDate last = unit.next(start).minusDays(1);
            index.put(start, result.size());
            result.add(new Bucket(null, start.isBefore(from) ? from : start, last.isAfter(to) ? to : last, 0, Duration.ZERO, 0));
        }
        for (Entry e : entries) {
            if (e.date.isBefore(from) || e.date.isAfter(to)) continue;
            int i = index.get(unit.start(e.date));
            result.set(i, result.get(i).plus(e));
        }
        return result;
    }

    /** 눈금 간격. 1, 2, 5에 10의 거듭제곱을 곱한 수 가운데 눈금이 다섯 칸을 넘지 않는 가장 작은 것. */
    static double step(double max, boolean whole) {
        if (max <= 0) return 1;
        double power = Math.pow(10, Math.floor(Math.log10(max / 5)));
        for (double m : new double[] {1, 2, 5, 10}) {
            double step = m * power;
            if (max / step <= 5 + 1e-9 && (!whole || step >= 1)) return step;
        }
        return whole ? 1 : 10 * power;
    }
}
