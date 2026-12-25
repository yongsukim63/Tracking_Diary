package com.example.trackingdiary;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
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
        NAME("운동명"), PLACE("장소"), WEATHER("날씨"), START("시작"), END("종료"), TYPE("훈련종류"),
        DISTANCE("거리(km)"), ASCENT("상승고도(m)"), DESCENT("하강고도(m)"),
        HIGHEST("최고고도(m)"), LOWEST("최저고도(m)"), WEIGHT("체중(kg)"), HEART("심박수"), SHOES("신발"), FEATURE("특징"),
        CLUB("소속"), NOTICE("공지"), NOTICE_KIND("공지종류"),
        /** 직접 고친 점수. 계산한 점수를 그대로 쓰면 비워 둔다. */
        NOTICE_SCORE("공지점수"), HIKE_SCORE("산행점수"),
        /** 여러 줄로 적을 수 있는 유일한 칸. */
        REMARK("특이사항");

        final String label;

        Field(String label) {
            this.label = label;
        }
    }

    static final DiaryForm EMPTY = new DiaryForm(Map.of());
    /** 새 일지에 미리 채워 두는 값. */
    static final DiaryForm DEFAULTS = new DiaryForm(Map.of(Field.WEATHER, "맑음", Field.HEART, "0", Field.FEATURE, "일반"));
    static final List<String> WEATHERS = List.of("맑음", "구름 조금", "흐림", "안개", "비", "소나기", "눈", "강풍");
    static final List<String> TYPES = List.of("등산", "걷기", "조깅", "지속", "인터벌", "달리기", "대체훈련", "자전거", "전기자전거", "배", "차량", "기타");

    /** 제 힘으로 움직이지 않아 통계와 운동 합계에 넣지 않는 훈련종류인지. "차량 이동"은 GPX의 속도로 알아본 이름이다. */
    static boolean uncounted(String type) {
        return List.of("전기자전거", "배", "차량", "차량이동").contains(type.replaceAll("\\s", ""));
    }
    static final List<String> FEATURES = List.of("일반", "정기산행", "교육산행");
    static final List<String> CLUBS = List.of("개인", "천지", "행산", "(행산)", "그린");
    static final List<String> NOTICES = List.of("공지", "비공지");
    static final List<String> NOTICE_KINDS = List.of("비공지", "야등", "근교", "원정", "해외원정");
    /** 운동명으로 정해지지만 직접 고칠 수도 있는 칸. 정해지는 값과 다를 때만 저장한다. */
    static final List<Field> DERIVED = List.of(Field.CLUB, Field.NOTICE, Field.NOTICE_KIND);

    private static final String SCORE = "\\d{1,4}";
    private static final Pattern TIME = Pattern.compile("(\\d{1,2}):(\\d{2})(?::(\\d{2}))?|(\\d{2})(\\d{2})(\\d{2})?");
    private static final DateTimeFormatter MINUTES = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter SECONDS = DateTimeFormatter.ofPattern("HH:mm:ss");

    DiaryForm {
        Map<Field, String> kept = new EnumMap<>(Field.class);
        values.forEach((field, value) -> {
            String clean = value.replaceAll("[\u200B\uFEFF]", "");
            clean = field == Field.REMARK ? String.join("\n", clean.lines().map(String::stripTrailing).toList()).strip()
                    : clean.replaceAll("\\s+", " ").strip();
            if (!clean.isEmpty()) kept.put(field, clean);
        });
        values = Collections.unmodifiableMap(kept);
    }

    String get(Field field) {
        return values.getOrDefault(field, "");
    }

    /** 아직 아무것도 적지 않은 일지면 기본값을, 아니면 적힌 그대로 준다. */
    DiaryForm orDefaults(String text) {
        return isEmpty() && text.isBlank() ? DEFAULTS : this;
    }

    /** 기본값 말고는 적은 것이 없는 일지면 빈 입력칸을 준다. 열어 보기만 한 날에 일지가 생기지 않게 한다. */
    DiaryForm withoutDefaults(String text) {
        return equals(DEFAULTS) && text.isBlank() ? EMPTY : this;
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

    /** 거리, 고도, 체중, 심박수에 적힌 수. 적지 않았거나 수가 아니면 NaN. */
    double number(Field field) {
        String value = get(field).replace(",", "");
        // 바닷가에서는 GPS 고도가 0보다 낮을 수 있다.
        if ((field == Field.HIGHEST || field == Field.LOWEST) && value.matches("-\\d+(\\.\\d*)?")) return Double.parseDouble(value);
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
            case DISTANCE, ASCENT, DESCENT, HIGHEST, LOWEST, WEIGHT, HEART -> Double.isNaN(number(field));
            case NOTICE_SCORE, HIKE_SCORE -> !get(field).matches(SCORE);
            default -> false;
        };
    }

    /** 엑셀과 같이 시작은 시:분, 종료는 시:분:초로 적는다. */
    static String format(Field field, LocalTime time) {
        return (field == Field.END ? SECONDS : MINUTES).format(time);
    }

    /** 운동명으로 정해지는 값. 엑셀의 소속, 공지, 공지종류(공지내용) 열 수식을 따르되,
     *  공지는 띄어 쓴 낱말이면 어디에 있어도 알아본다. "팔공지맥"처럼 낱말 속에 든 것은 공지가 아니다. */
    String derived(Field field) {
        String name = get(Field.NAME);
        if (name.isEmpty()) return "";
        return switch (field) {
            case CLUB -> List.of("천지", "행산", "(행산)", "그린").stream().filter(name::startsWith).findFirst().orElse("개인");
            case NOTICE -> List.of(name.split(" ")).contains("공지") ? "공지" : "비공지";
            case NOTICE_KIND -> List.of("야등", "근교", "해외원정", "원정").stream().filter(name::contains).findFirst()
                    .orElse(name.contains("해외") ? "해외원정" : "비공지");
            default -> "";
        };
    }

    /** 직접 적은 값, 없으면 운동명으로 정해지는 값. */
    String shown(Field field) {
        return get(field).isEmpty() ? derived(field) : get(field);
    }

    /** 고른 소속, 공지, 공지종류를 운동명에 넣는다. 운동명은 "소속 공지 공지종류 나머지" 차례로 적는다.
     *  개인과 비공지는 적지 않고 있던 낱말을 뺀다. 목록에 없는 값이면 그대로 둔다. */
    String nameWith(Field field) {
        String name = get(Field.NAME), value = get(field);
        if (field == Field.NOTICE_KIND) return nameWithKind(name, value);
        if (!(field == Field.CLUB ? CLUBS : NOTICES).contains(value) || value.equals(derived(field))) return name;
        List<String> words = words(name);
        boolean club = !words.isEmpty() && CLUBS.contains(words.get(0));
        if (field == Field.CLUB) {
            if (club) words.remove(0);
            if (!value.equals("개인")) words.add(0, value);
        } else if (value.equals("비공지")) {
            words.removeIf("공지"::equals);
        } else {
            words.add(club ? 1 : 0, value);
            String kind = shown(Field.NOTICE_KIND);
            if (!kind.equals("비공지")) return nameWithKind(String.join(" ", words), kind);
        }
        return String.join(" ", words);
    }

    private static List<String> words(String name) {
        return new ArrayList<>(name.isBlank() ? List.of() : List.of(name.strip().split("\\s+")));
    }

    /** 운동명의 '공지' 뒤에, 없으면 소속 뒤나 맨 앞에 공지종류를 넣는다.
     *  이미 있던 종류는 바꾸고, 비공지면 뺀다. 모르는 종류면 그대로 둔다. */
    static String nameWithKind(String name, String kind) {
        if (!NOTICE_KINDS.contains(kind)) return name;
        List<String> words = words(name);
        int before = words.indexOf("공지");
        if (before < 0 && !words.isEmpty() && CLUBS.contains(words.get(0))) before = 0;
        int next = before + 1;
        boolean none = kind.equals("비공지");
        if (next < words.size() && (NOTICE_KINDS.contains(words.get(next)) || !none && words.get(next).equals("해외"))) words.remove(next);
        if (!none) {
            // "공지 우면산 야등"처럼 뒤에 따로 적은 종류는 앞으로 옮긴다.
            int later = words.lastIndexOf(kind);
            if (later > before) words.remove(later);
            words.add(next, kind);
        }
        String result = String.join(" ", words);
        return result.equals(String.join(" ", words(name))) ? name : result;
    }

    /** 이 일지의 공지점수. 직접 고친 점수가 있으면 그 점수, 없으면 계산한 점수다. */
    int noticeScore() {
        return get(Field.NOTICE_SCORE).matches(SCORE) ? Integer.parseInt(get(Field.NOTICE_SCORE)) : countedNotice();
    }

    /** 이 일지의 산행점수. 직접 고친 점수가 있으면 그 점수, 없으면 계산한 점수다. */
    int hikeScore(LocalDate date) {
        return get(Field.HIKE_SCORE).matches(SCORE) ? Integer.parseInt(get(Field.HIKE_SCORE)) : countedHike(date);
    }

    /** 계산한 행산 공지점수(운동일지 엑셀의 공지여부). 행산 공지는 1점, 그 가운데 해외원정과 교육산행은 2점, 공지가 아닌 교육산행은 1점.
     *  (행산)은 앞선 공지 산행의 연장이라 0점이다. */
    int countedNotice() {
        if (shown(Field.CLUB).equals("(행산)")) return 0;
        boolean lesson = get(Field.FEATURE).equals("교육산행");
        if (!shown(Field.NOTICE).equals("공지")) return lesson ? 1 : 0;
        return !shown(Field.CLUB).equals("행산") ? 0 : lesson || shown(Field.NOTICE_KIND).equals("해외원정") ? 2 : 1;
    }

    /** 계산한 행산 산행점수. 행산 산행은 1점, 2024년부터의 해외원정은 2점이고 정기산행은 1점을 더한다. (행산)은 0점이다. */
    int countedHike(LocalDate date) {
        boolean abroad = abroadCounts(date) && (shown(Field.NOTICE_KIND).equals("해외원정") || get(Field.FEATURE).equals("해외원정"));
        return !shown(Field.CLUB).equals("행산") ? 0 : (abroad ? 2 : 1) + (get(Field.FEATURE).equals("정기산행") ? 1 : 0);
    }

    /** 해외원정의 산행점수를 2점으로 세는 날인지. 그 전에는 다른 산행처럼 1점이다. */
    static boolean abroadCounts(LocalDate date) {
        return date.getYear() >= 2024;
    }

    /** 정해지는 값과 같은 칸은 비워, 운동명을 고치면 따라 바뀌게 한다. */
    DiaryForm withoutDerived() {
        DiaryForm form = this;
        for (Field field : DERIVED) if (get(field).equals(derived(field))) form = form.with(field, "");
        return form;
    }

    /** 한 줄에 "칸 이름: 값" 하나씩 적는다. 특이사항의 줄바꿈은 \\n으로 적는다. */
    String write() {
        return values.entrySet().stream().map(e -> e.getKey().label + ": "
                + (e.getKey() == Field.REMARK ? e.getValue().replace("\\", "\\\\").replace("\n", "\\n") : e.getValue()) + "\n").collect(Collectors.joining());
    }

    static DiaryForm read(String text) {
        Map<Field, String> values = new EnumMap<>(Field.class);
        for (String line : text.lines().toList()) {
            if (line.startsWith("훈련명: ")) values.put(Field.NAME, line.substring(5)); // 0.1.5에서 쓰던 이름
            if (line.startsWith("공지내용: ")) values.put(Field.NOTICE_KIND, line.substring(6)); // 0.1.6까지 쓰던 이름
            for (Field field : Field.values()) {
                if (line.startsWith(field.label + ": ")) values.put(field, line.substring(field.label.length() + 2));
            }
        }
        values.computeIfPresent(Field.REMARK, (field, value) -> Pattern.compile("\\\\(.)").matcher(value)
                .replaceAll(m -> m.group(1).equals("n") ? "\n" : Matcher.quoteReplacement(m.group(1))));
        return new DiaryForm(values);
    }
}
