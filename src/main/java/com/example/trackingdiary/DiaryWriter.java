package com.example.trackingdiary;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 분석 결과를 산행기 양식의 일기 초안으로 바꾼다. */
public final class DiaryWriter {
    /** 달력 칸에 제목으로 보여 줄 줄의 머리말. */
    static final String PLACE = "▶ 산 행 지 : ";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd.(E)", Locale.KOREAN);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("MM.dd. HH:mm");

    private static final Pattern DISTANCE = Pattern.compile(
            "(?m)^▶ 거 리 :[^0-9\\n]*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*(km|m)(?![a-z])", Pattern.CASE_INSENSITIVE);

    private DiaryWriter() {}

    static boolean hasForm(String text) {
        return text.lines().anyMatch(line -> line.startsWith("▶ 산 행 일"));
    }

    /** 양식의 거리 칸에 적힌 거리(m). 적지 않았으면 NaN. */
    static double writtenDistanceM(String text) {
        Matcher m = DISTANCE.matcher(text);
        if (!m.find()) return Double.NaN;
        return Double.parseDouble(m.group(1).replace(",", "")) * (m.group(2).equalsIgnoreCase("km") ? 1000 : 1);
    }

    /** GPX로 알 수 없는 산행자와 신발은 직접 적도록 비워 둔다. */
    public static String draft(TrackSummary t, LocalDate date, ZoneId zone) {
        return String.join("\n",
                "▶ 산 행 일 : " + DATE.format(date),
                "▶ 산행시간 : " + timeRange(t, zone),
                "▶ 산 행 자(존칭생략) : ",
                PLACE + place(t),
                "▶ 거 리 : 약 " + String.format(Locale.ROOT, "%.1f km", t.distanceM() / 1000) + " (GPS 오차포함)" + heights(t),
                "▶ 신 발 : ",
                "▶ 발 자 취 : " + String.join(" ~ ", t.waypoints()),
                "▶ 후 기", "");
    }

    /** 따로 있던 GPX 일지를 다른 일지에 넣을 때의 글. 고친 적 없는 초안은 버리고, 직접 쓴 글은 뒤에 붙인다. */
    static String join(String text, DiaryForm form, String gpxText, DiaryForm gpxForm, TrackSummary t, LocalDate date) throws IOException {
        String draft = draft(t, date, t.zone());
        boolean untouched = gpxText.isBlank() || gpxText.strip().equals(draft.strip())
                || gpxText.strip().equals(syncAll(draft, gpxForm).strip());
        if (untouched && hasForm(text)) return text;
        String rest = untouched ? syncAll(draft, form) : gpxText;
        return text.isBlank() ? rest : text.stripTrailing() + "\n\n" + rest;
    }

    /** 고도 정보가 없으면 빈 글. */
    private static String heights(TrackSummary t) {
        if (t.minEle() == null || t.maxEle() == null) return "";
        return String.format(Locale.ROOT, "\n▶ 최고고도 : %,dm\n▶ 최소고도 : %,dm\n▶ 오르내림 : +%,dm -%,dm",
                Math.round(t.maxEle()), Math.round(t.minEle()), Math.round(t.ascentM()), Math.round(t.descentM()));
    }

    /** GPX로 채울 수 있는 입력칸. */
    static DiaryForm form(TrackSummary t, ZoneId zone) {
        DiaryForm form = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, t.name()).with(DiaryForm.Field.PLACE, place(t))
                .with(DiaryForm.Field.TYPE, t.activity() == Activity.UNKNOWN ? "" : t.activity().label)
                .with(DiaryForm.Field.DISTANCE, kilometers(t.distanceM())).fill(climb(t));
        if (!t.hasTime()) return form;
        return form.with(DiaryForm.Field.START, DiaryForm.format(DiaryForm.Field.START, t.start().atZone(zone).toLocalTime()))
                .with(DiaryForm.Field.END, DiaryForm.format(DiaryForm.Field.END, t.end().atZone(zone).toLocalTime()));
    }

    /** GPX로 계산한 상승, 하강, 최고, 최저고도. 고도 정보가 없으면 빈 입력칸. */
    static DiaryForm climb(TrackSummary t) {
        if (t == null || t.maxEle() == null) return DiaryForm.EMPTY;
        return DiaryForm.EMPTY.with(DiaryForm.Field.ASCENT, Long.toString(Math.round(t.ascentM())))
                .with(DiaryForm.Field.DESCENT, Long.toString(Math.round(t.descentM())))
                .with(DiaryForm.Field.HIGHEST, Long.toString(Math.round(t.maxEle())))
                .with(DiaryForm.Field.LOWEST, Long.toString(Math.round(t.minEle())));
    }

    /** 찍어 둔 위치와 그 위치를 이은 경로로 채울 수 있는 입력칸. */
    static DiaryForm form(List<TrackPath.Place> places, TrackSummary route) {
        DiaryForm form = places.isEmpty() ? DiaryForm.EMPTY
                : DiaryForm.EMPTY.with(DiaryForm.Field.PLACE, places.get(0).name());
        return route == null ? form : form.with(DiaryForm.Field.DISTANCE, kilometers(route.distanceM()));
    }

    private static String kilometers(double meters) {
        return String.format(Locale.ROOT, "%.2f", meters / 1000);
    }

    /** 입력칸에 적은 값을 산행기 양식의 같은 줄에 옮긴다. 그 줄이 없거나 다 적지 않은 값이면 그대로 둔다. */
    static String sync(String text, DiaryForm form, DiaryForm.Field field) {
        String value = form.get(field);
        if (form.invalid(field)) return text;
        return switch (field) {
            case PLACE -> setLine(text, "▶ 산 행 지 :", value);
            case SHOES -> setLine(text, "▶ 신 발 :", value);
            case DISTANCE -> setLine(text, "▶ 거 리 :", value.isEmpty() ? "" : "약 " + value + " km");
            case ASCENT, DESCENT -> {
                double up = form.number(DiaryForm.Field.ASCENT), down = form.number(DiaryForm.Field.DESCENT);
                if (Double.isNaN(up) || Double.isNaN(down)) yield text;
                yield setLine(text, "▶ 오르내림 :", String.format(Locale.ROOT, "+%,dm -%,dm", Math.round(up), Math.round(down)));
            }
            case HIGHEST -> value.isEmpty() ? text : setLine(text, "▶ 최고고도 :", height(form.number(field)));
            case LOWEST -> value.isEmpty() ? text : setLine(text, "▶ 최소고도 :", height(form.number(field)));
            case START, END -> {
                LocalTime start = form.time(DiaryForm.Field.START), end = form.time(DiaryForm.Field.END);
                if (start == null || end == null) yield text;
                yield setLine(text, "▶ 산행시간 :", TIME.format(start) + "~" + TIME.format(end)
                        + "(" + duration(elapsed(start, end)) + ")");
            }
            default -> text;
        };
    }

    private static String height(double meters) {
        return String.format(Locale.ROOT, "%,dm", Math.round(meters));
    }

    /** 산행기 양식의 산행일을 바꾼다. 그 줄이 없으면 그대로 둔다. */
    static String withDate(String text, LocalDate date) {
        return setLine(text, "▶ 산 행 일 :", DATE.format(date));
    }

    /** 적어 둔 입력칸을 모두 초안에 옮긴다. */
    static String syncAll(String text, DiaryForm form) {
        for (DiaryForm.Field field : form.values().keySet()) text = sync(text, form, field);
        return text;
    }

    /** 표시하는 시각끼리 뺀 값과 어긋나지 않게 분 단위로 자른 소요 시간. 끝이 이르면 자정을 넘긴 것으로 본다. */
    static Duration elapsed(LocalTime start, LocalTime end) {
        Duration elapsed = Duration.between(start.truncatedTo(ChronoUnit.MINUTES), end.truncatedTo(ChronoUnit.MINUTES));
        return elapsed.isNegative() ? elapsed.plusDays(1) : elapsed;
    }

    private static String setLine(String text, String head, String value) {
        return Pattern.compile("(?m)^" + Pattern.quote(head) + ".*$").matcher(text)
                .replaceFirst(Matcher.quoteReplacement(head + " " + value));
    }

    /** GPX 없이 쓰는 일지의 빈 양식. 산행지와 발자취는 찍어 둔 위치의 이름으로 채운다.
     *  @param route 위치를 이은 경로. 없으면 null이고 거리를 비워 둔다. */
    static String template(LocalDate date, List<TrackPath.Place> places, TrackSummary route) {
        List<String> names = places.stream().map(TrackPath.Place::name).toList();
        return String.join("\n",
                "▶ 산 행 일 : " + DATE.format(date),
                "▶ 산행시간 : ",
                "▶ 산 행 자(존칭생략) : ",
                PLACE + (names.isEmpty() ? "" : names.get(0)),
                "▶ 거 리 : " + (route == null ? "" : "약 "
                        + String.format(Locale.ROOT, "%.1f km", route.distanceM() / 1000) + " (지도 경로 기준)"),
                "▶ 신 발 : ",
                "▶ 발 자 취 : " + String.join(" ~ ", names),
                "▶ 후 기", "");
    }

    private static String timeRange(TrackSummary t, ZoneId zone) {
        if (!t.hasTime()) return "";
        // 표시한 시각끼리 뺀 값과 소요 시간이 어긋나지 않도록 분 단위로 자른다.
        ZonedDateTime start = t.start().atZone(zone).truncatedTo(ChronoUnit.MINUTES);
        ZonedDateTime end = t.end().atZone(zone).truncatedTo(ChronoUnit.MINUTES);
        DateTimeFormatter format = start.toLocalDate().equals(end.toLocalDate()) ? TIME : DATE_TIME;
        return format.format(start) + "~" + format.format(end) + "(" + duration(Duration.between(start, end)) + ")";
    }

    private static String place(TrackSummary t) {
        List<String> points = t.waypoints();
        if (points.size() < 2 || t.name().contains("(")) return t.name();
        return t.name() + "(" + withoutNote(points.get(0)) + "~" + withoutNote(points.get(points.size() - 1)) + ")";
    }

    /** "닭실고개(29번도로)" → "닭실고개" */
    private static String withoutNote(String waypoint) {
        int note = waypoint.indexOf('(');
        return note > 0 ? waypoint.substring(0, note).strip() : waypoint;
    }

    public static String distance(double meters) {
        return meters < 1000
                ? Math.round(meters) + "m"
                : String.format(Locale.ROOT, "%,.1fkm", meters / 1000);
    }

    public static String duration(Duration d) {
        long minutes = d.toMinutes();
        if (minutes == 0) return "1분 미만";
        long hours = minutes / 60;
        minutes %= 60;
        if (hours == 0) return minutes + "분";
        return minutes == 0 ? hours + "시간" : hours + "시간 " + minutes + "분";
    }
}
