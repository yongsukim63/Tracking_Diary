package com.example.trackingdiary;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 고른 사진을 일지 날짜에 찍은 것과 아닌 것으로 나눈 결과.
 *
 * @param same    그날 찍은 사진. 읽을 수 없는 형식도 까닭을 알릴 수 있게 여기에 둔다.
 * @param other   다른 날 찍은 사진
 * @param unknown 촬영 날짜가 적혀 있지 않은 사진
 */
record PhotoDay(List<File> same, List<Other> other, List<File> unknown) {
    record Other(File file, LocalDate taken) {}

    /** 자정을 넘긴 산행에서 도착한 뒤에 찍은 사진도 그날 사진으로 본다. */
    private static final Duration AFTER = Duration.ofHours(1);

    /** 산행한 곳의 시각으로 적은 출발과 도착. */
    private record Hike(ZoneId zone, LocalDateTime start, LocalDateTime end) {}

    /**
     * 해외 산행의 사진을 카메라 시계가 현지 시각일 때와 한국 시각일 때로 나눠 본 결과.
     *
     * @param cameras 어느 시각인지 적혀 있지 않은 사진. 비어 있으면 물을 것이 없다.
     * @param guess   한국 시각으로 볼 때 산행 시간에 드는 사진이 더 많은지
     * @param taken   cameras 첫 사진에 적힌 시각
     * @param moved   그 시각이 한국 시각일 때의 현지 시각
     */
    record Check(PhotoDay local, PhotoDay korean, Set<File> cameras, boolean guess, LocalDateTime taken,
                 LocalDateTime moved, LocalDateTime start, LocalDateTime end) {}

    /** 파일과 시간대를 읽으므로 작업 스레드에서 부른다.
     *  @param tracks 그날의 경로 */
    static Check check(List<File> files, LocalDate date, List<TrackSummary> tracks) {
        List<Hike> hikes = hikes(tracks);
        PhotoDay local = sort(files, date, hikes, Set.of());
        Set<File> cameras = new LinkedHashSet<>();
        Hike first = hikes.isEmpty() ? null : hikes.get(0);
        if (first == null || first.zone.getRules().getOffset(first.start).equals(KoreanClock.OFFSET)) {
            return new Check(local, local, cameras, false, null, null, null, null);
        }
        int asLocal = 0, asKorean = 0;
        LocalDateTime taken = null, moved = null;
        for (File file : files) {
            Photos.Info info = Photos.info(file.toPath());
            // 위치까지 적는 휴대폰은 시계를 현지 시각에 맞춘다.
            if (info.taken() == null || info.offset() != null || info.hasPlace() || !Photos.isReadable(file.toPath())) continue;
            cameras.add(file);
            LocalDateTime korean = local(info.at(KoreanClock.OFFSET), first.zone);
            if (taken == null) {
                taken = info.taken();
                moved = korean;
            }
            if (during(info.taken(), hikes)) asLocal++;
            if (during(korean, hikes)) asKorean++;
        }
        return new Check(local, cameras.isEmpty() ? local : sort(files, date, hikes, cameras), cameras,
                asKorean > asLocal, taken, moved, first.start, first.end);
    }

    private static boolean during(LocalDateTime time, List<Hike> hikes) {
        return hikes.stream().anyMatch(h -> !time.isBefore(h.start) && !time.isAfter(h.end));
    }

    private static List<Hike> hikes(List<TrackSummary> tracks) {
        List<Hike> hikes = new ArrayList<>();
        for (TrackSummary t : tracks) {
            if (!t.hasTime()) continue;
            try {
                ZoneId zone = t.zone();
                hikes.add(new Hike(zone, t.start().atZone(zone).toLocalDateTime(), t.end().atZone(zone).toLocalDateTime()));
            } catch (IOException e) {
                // 시간대를 모르면 사진에 적힌 날짜만 본다.
            }
        }
        return hikes;
    }

    private static PhotoDay sort(List<File> files, LocalDate date, List<Hike> hikes, Set<File> korean) {
        PhotoDay result = new PhotoDay(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (File file : files) {
            Photos.Info info = Photos.info(file.toPath());
            if (korean.contains(file)) info = info.at(KoreanClock.OFFSET);
            if (!Photos.isReadable(file.toPath()) || info.taken() != null && matches(info, date, hikes)) result.same.add(file);
            else if (info.taken() == null) result.unknown.add(file);
            else result.other.add(new Other(file, (hikes.isEmpty() ? info.taken() : local(info, hikes.get(0).zone)).toLocalDate()));
        }
        return result;
    }

    private static boolean matches(Photos.Info info, LocalDate date, List<Hike> hikes) {
        if (hikes.isEmpty()) return info.taken().toLocalDate().equals(date);
        for (Hike hike : hikes) {
            LocalDateTime taken = local(info, hike.zone);
            if (taken.toLocalDate().equals(date)
                    || !taken.isBefore(hike.start) && !taken.isAfter(hike.end.plus(AFTER))) return true;
        }
        return false;
    }

    /** 시차가 적힌 사진은 산행한 곳의 시각으로 바꾼다. 없으면 카메라 시계가 현지 시각이라고 본다. */
    private static LocalDateTime local(Photos.Info info, ZoneId zone) {
        return info.offset() == null ? info.taken() : info.taken().atOffset(info.offset()).atZoneSameInstant(zone).toLocalDateTime();
    }
}
