package com.example.trackingdiary;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;

/** 분석 결과를 산행기 양식의 일기 초안으로 바꾼다. */
public final class DiaryWriter {
    /** 달력 칸에 제목으로 보여 줄 줄의 머리말. */
    static final String PLACE = "▶ 산 행 지 : ";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd.(E)", Locale.KOREAN);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("MM.dd. HH:mm");

    private DiaryWriter() {}

    /** GPX로 알 수 없는 산행자와 신발은 직접 적도록 비워 둔다. */
    public static String draft(TrackSummary t, LocalDate date, ZoneId zone) {
        return String.join("\n",
                "▶ 산 행 일 : " + DATE.format(date),
                "▶ 산행시간 : " + timeRange(t, zone),
                "▶ 산 행 자(존칭생략) : ",
                PLACE + place(t),
                "▶ 거 리 : 약 " + String.format(Locale.ROOT, "%.1f km", t.distanceM() / 1000) + " (GPS 오차포함)",
                "▶ 신 발 : ",
                "▶ 발 자 취 : " + String.join(" ~ ", t.waypoints()));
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
