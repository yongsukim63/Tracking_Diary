package com.example.trackingdiary;

import java.time.DateTimeException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 운동일지 엑셀의 열에 맞춘 일지 한 건의 입력칸. 적지 않은 칸은 빈 글이다. */
record DiaryForm(Map<Field, String> values) {
    enum Field {
        NAME("훈련명"), PLACE("장소"), WEATHER("날씨"), START("시작"), END("종료"), TYPE("훈련종류"),
        DISTANCE("거리(km)"), WEIGHT("체중(kg)"), SHOES("신발"), FEATURE("특징");

        final String label;

        Field(String label) {
            this.label = label;
        }
    }

    static final DiaryForm EMPTY = new DiaryForm(Map.of());
    static final List<String> WEATHERS = List.of("맑음", "구름 조금", "흐림", "안개", "비", "소나기", "눈", "강풍");
    static final List<String> TYPES = List.of("등산", "걷기", "달리기", "자전거", "기타");
    static final List<String> FEATURES = List.of("일반");

    private static final Pattern TIME = Pattern.compile("(\\d{1,2}):(\\d{2})(?::(\\d{2}))?|(\\d{2})(\\d{2})(\\d{2})?");
    private static final DateTimeFormatter MINUTES = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter SECONDS = DateTimeFormatter.ofPattern("HH:mm:ss");

    DiaryForm {
        Map<Field, String> kept = new EnumMap<>(Field.class);
        values.forEach((field, value) -> {
            String clean = value.replaceAll("\\s+", " ").strip();
            if (!clean.isEmpty()) kept.put(field, clean);
        });
        values = Collections.unmodifiableMap(kept);
    }

    String get(Field field) {
        return values.getOrDefault(field, "");
    }

    boolean isEmpty() {
        return values.isEmpty();
    }

    DiaryForm with(Field field, String value) {
        Map<Field, String> next = new EnumMap<>(Field.class);
        next.putAll(values);
        next.put(field, value);
        return new DiaryForm(next);
    }

    /** 빈칸만 채운다. 이미 적은 값은 바꾸지 않는다. */
    DiaryForm fill(DiaryForm defaults) {
        Map<Field, String> next = new EnumMap<>(Field.class);
        next.putAll(defaults.values);
        next.putAll(values);
        return new DiaryForm(next);
    }

    /** 거리나 체중에 적힌 수. 적지 않았거나 수가 아니면 NaN. */
    double number(Field field) {
        String value = get(field).replace(",", "");
        return value.matches("\\d+(\\.\\d*)?|\\.\\d+") ? Double.parseDouble(value) : Double.NaN;
    }

    /** 시작이나 종료 시각. "5:36", "0536", "05:36:10"을 알아보고, 아니면 null. */
    LocalTime time(Field field) {
        Matcher m = TIME.matcher(get(field));
        if (!m.matches()) return null;
        int from = m.group(1) != null ? 1 : 4;
        try {
            return LocalTime.of(Integer.parseInt(m.group(from)), Integer.parseInt(m.group(from + 1)),
                    m.group(from + 2) == null ? 0 : Integer.parseInt(m.group(from + 2)));
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** 알아볼 수 없는 시각이나 수가 적혀 있는지. */
    boolean invalid(Field field) {
        if (get(field).isEmpty()) return false;
        return switch (field) {
            case START, END -> time(field) == null;
            case DISTANCE, WEIGHT -> Double.isNaN(number(field));
            default -> false;
        };
    }

    /** 엑셀과 같이 시작은 시:분, 종료는 시:분:초로 적는다. */
    static String format(Field field, LocalTime time) {
        return (field == Field.END ? SECONDS : MINUTES).format(time);
    }

    /** 훈련명 머리말로 정해지는 소속. 엑셀 K열 수식과 같다. */
    String club() {
        for (String club : List.of("천지", "행산", "(행산)", "그린")) if (get(Field.NAME).startsWith(club)) return club;
        return "개인";
    }

    /** 엑셀 L열 수식과 같다. */
    String notice() {
        for (String head : List.of("천지 공지", "행산 공지", "(행산) 공지")) if (get(Field.NAME).startsWith(head)) return "공지";
        return "비공지";
    }

    /** 엑셀 M열 수식과 같다. */
    String noticeKind() {
        for (String kind : List.of("야등", "근교", "원정")) if (get(Field.NAME).contains(kind)) return kind;
        return get(Field.NAME).contains("해외") ? "해외원정" : "비공지";
    }

    /** 한 줄에 "칸 이름: 값" 하나씩 적는다. */
    String write() {
        return values.entrySet().stream().map(e -> e.getKey().label + ": " + e.getValue() + "\n").collect(Collectors.joining());
    }

    static DiaryForm read(String text) {
        Map<Field, String> values = new EnumMap<>(Field.class);
        for (String line : text.lines().toList()) {
            for (Field field : Field.values()) {
                if (line.startsWith(field.label + ": ")) values.put(field, line.substring(field.label.length() + 2));
            }
        }
        return new DiaryForm(values);
    }
}
