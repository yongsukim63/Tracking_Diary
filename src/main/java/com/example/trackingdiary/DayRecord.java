package com.example.trackingdiary;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 화면에 보여 줄 하루치 기록.
 *
 * @param text   경로에 딸리지 않은 하루 일기. 경로의 일지는 tracks에 있다.
 * @param places 하루 일기에 찍어 둔 위치
 * @param route  그 위치를 길로 이은 경로. 없으면 null
 * @param form   하루 일기의 입력칸
 * @param notes  GPX 없이 쓴 일지 가운데 하루 일기 다음의 것들
 * @param videos 그날 만든 경로 영상
 */
record DayRecord(String text, List<DiaryStore.Track> tracks, List<Path> photos, List<TrackPath.Place> places,
                 DiaryStore.Track route, DiaryForm form, List<DiaryStore.Track> notes, List<Path> videos) {
    static final DayRecord EMPTY = new DayRecord("", List.of(), List.of());

    DayRecord(String text, List<DiaryStore.Track> tracks, List<Path> photos) {
        this(text, tracks, photos, List.of(), null);
    }

    DayRecord(String text, List<DiaryStore.Track> tracks, List<Path> photos, List<TrackPath.Place> places,
              DiaryStore.Track route) {
        this(text, tracks, photos, places, route, DiaryForm.EMPTY);
    }

    DayRecord(String text, List<DiaryStore.Track> tracks, List<Path> photos, List<TrackPath.Place> places,
              DiaryStore.Track route, DiaryForm form) {
        this(text, tracks, photos, places, route, form, List.of(), List.of());
    }

    /** 가져온 경로와 위치를 이은 경로. */
    List<DiaryStore.Track> allTracks() {
        List<DiaryStore.Track> all = new ArrayList<>(tracks);
        if (route != null) all.add(route);
        return all;
    }

    /** 그날의 모든 일지. 하루 일기는 file이 null이다. */
    List<DiaryStore.Track> journals() {
        List<DiaryStore.Track> all = new ArrayList<>(tracks);
        if (!text.isBlank() || !form.isEmpty()) all.add(new DiaryStore.Track(null, null, text, form));
        all.addAll(notes);
        return all;
    }

    /** GPX가 없는 일지가 있는지. */
    boolean hasLooseJournal() {
        return !text.isBlank() || !form.isEmpty() || !notes.isEmpty();
    }

    List<TrackSummary> summaries() {
        return allTracks().stream().map(DiaryStore.Track::summary).filter(Objects::nonNull).toList();
    }

    /** 가져온 GPX 거리에 GPX 없이 쓴 하루 일기의 거리를 더한다.
     *  위치를 이은 경로는 계산한 것이므로, 직접 적은 거리가 있으면 그 값을 쓴다. */
    double distanceM() {
        double total = tracks.stream().map(DiaryStore.Track::summary).filter(Objects::nonNull)
                .mapToDouble(TrackSummary::distanceM).sum();
        for (DiaryStore.Track note : notes) {
            double meters = note.form().number(DiaryForm.Field.DISTANCE) * 1000;
            if (Double.isNaN(meters)) meters = DiaryWriter.writtenDistanceM(note.text());
            if (!Double.isNaN(meters)) total += meters;
        }
        double written = form.number(DiaryForm.Field.DISTANCE) * 1000;
        // 예전에 여러 GPX의 초안을 모아 쓴 글이면 이미 더한 거리이므로 세지 않는다.
        if (Double.isNaN(written) && (route != null || tracks.isEmpty())) written = DiaryWriter.writtenDistanceM(text);
        if (!Double.isNaN(written)) return total + written;
        return route == null || route.summary() == null ? total : total + route.summary().distanceM();
    }

    /** 일지 하나만 바꾼 기록. track이 null이면 하루 일기를 바꾼다. */
    DayRecord withDiary(Path track, String newText, DiaryForm newForm) {
        if (track == null) return new DayRecord(newText, tracks, photos, places, route, newForm, notes, videos);
        return new DayRecord(text, replace(tracks, track, newText, newForm), photos, places, route, form,
                replace(notes, track, newText, newForm), videos);
    }

    private static List<DiaryStore.Track> replace(List<DiaryStore.Track> diaries, Path file, String newText, DiaryForm newForm) {
        return diaries.stream().map(t -> t.file().equals(file) ? new DiaryStore.Track(t.file(), t.summary(), newText, newForm) : t).toList();
    }

    DayRecord withPlaces(List<TrackPath.Place> newPlaces, DiaryStore.Track newRoute) {
        return new DayRecord(text, tracks, photos, newPlaces, newRoute, form, notes, videos);
    }

    /** 달력 칸에 보여 줄 제목. GPX가 있으면 그 파일 이름이다. 일지가 여럿이면 첫 제목 뒤에 나머지 수를 붙인다. */
    String headline() {
        List<String> titles = new ArrayList<>();
        for (DiaryStore.Track track : tracks) titles.add(track.fileName());
        titles.add(headline(text, form));
        for (DiaryStore.Track note : notes) titles.add(headline(note.text(), note.form()));
        titles.removeIf(String::isEmpty);
        if (titles.isEmpty()) return places.isEmpty() ? "" : places.get(0).name();
        return titles.get(0) + (titles.size() > 1 ? " 외 " + (titles.size() - 1) + "개" : "");
    }

    /** 운동명, 산행지, 장소, 일기 첫 줄 가운데 먼저 있는 것. */
    private static String headline(String text, DiaryForm form) {
        if (!form.get(DiaryForm.Field.NAME).isEmpty()) return form.get(DiaryForm.Field.NAME);
        for (String line : text.lines().toList()) {
            if (!line.startsWith(DiaryWriter.PLACE)) continue;
            String place = line.substring(DiaryWriter.PLACE.length()).strip();
            if (!place.isEmpty()) return place;
        }
        if (!form.get(DiaryForm.Field.PLACE).isEmpty()) return form.get(DiaryForm.Field.PLACE);
        return text.lines().map(String::strip).filter(s -> !s.isEmpty()).findFirst().orElse("");
    }
}
