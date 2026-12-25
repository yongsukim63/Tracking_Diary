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
        DAY("일별"), WEEK("주별"), MONTH("월별");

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
            };
        }

        LocalDate next(LocalDate start) {
            return switch (this) {
                case DAY -> start.plusDays(1);
                case WEEK -> start.plusWeeks(1);
                case MONTH -> start.plusMonths(1);
            };
        }
    }

    /** 일지 한 건의 운동. 적지 않은 거리와 시간은 0이다. */
    record Entry(LocalDate date, String type, double km, Duration time) {}

    /** 한 구간의 합계. from과 to는 고른 기간 밖을 뺀 첫날과 끝날이다. */
    record Bucket(LocalDate from, LocalDate to, double km, Duration time, int count) {
        Bucket plus(Entry e) {
            return new Bucket(from, to, km + e.km, time.plus(e.time), count + 1);
        }
    }

    private Stats() {}

    static List<Entry> read(DiaryStore store) throws IOException {
        List<Entry> result = new ArrayList<>();
        for (LocalDate date : store.dates()) {
            DiaryStore.Track route = store.route(date);
            boolean routeUsed = false;
            for (DiaryStore.Track t : store.journals(date)) {
                TrackSummary measured = t.file() == null && route != null ? route.summary() : t.summary();
                routeUsed |= t.file() == null;
                add(result, date, t.form(), t.text(), measured);
            }
            if (route != null && !routeUsed) add(result, date, DiaryForm.EMPTY, "", route.summary());
        }
        return result;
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
        if (km > 0 || !time.isZero() || !type.isEmpty()) to.add(new Entry(date, type, km, time));
    }

    /** 기간을 구간으로 나눈다. 운동하지 않은 구간도 0으로 넣는다. */
    static List<Bucket> group(List<Entry> entries, LocalDate from, LocalDate to, Unit unit) {
        List<Bucket> result = new ArrayList<>();
        java.util.Map<LocalDate, Integer> index = new java.util.HashMap<>();
        for (LocalDate start = unit.start(from); !start.isAfter(to); start = unit.next(start)) {
            LocalDate last = unit.next(start).minusDays(1);
            index.put(start, result.size());
            result.add(new Bucket(start.isBefore(from) ? from : start, last.isAfter(to) ? to : last, 0, Duration.ZERO, 0));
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
