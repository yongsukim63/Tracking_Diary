package com.example.trackingdiary;

import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 지도에 올릴 사진 한 장.
 *
 * @param taken  경로와 같은 시간대로 맞춘 촬영 시각. 사진에 시차가 없으면 적힌 시각 그대로. 모르면 null
 * @param byTime GPS가 없어 촬영 시각을 경로와 맞춰 찾은 위치인지
 */
record PhotoPin(Path file, double lat, double lon, LocalDateTime taken, boolean byTime) {
    /** 기록을 켜기 직전이나 끈 직후에 찍은 사진도 출발점과 도착점에 놓는다. */
    private static final Duration MARGIN = Duration.ofMinutes(10);

    /** 위치를 알 수 있는 사진만 찍은 순서대로 돌려준다. */
    static List<PhotoPin> place(List<Path> photos, List<TrackPath> tracks) {
        List<PhotoPin> pins = new ArrayList<>();
        for (Path file : photos) {
            Photos.Info info = Photos.info(file);
            Profile.Sample at = info.taken() == null ? null : sampleAt(info, tracks);
            LocalDateTime taken = info.taken();
            // 해외에서도 한국 시각으로 둔 휴대폰의 사진을, 경로와 같은 현지 시각으로 보고 견준다.
            if (at != null && info.offset() != null) {
                taken = taken.atOffset(info.offset()).atZoneSameInstant(at.time().getZone()).toLocalDateTime();
            }
            if (info.hasPlace()) pins.add(new PhotoPin(file, info.lat(), info.lon(), taken, false));
            else if (at != null) pins.add(new PhotoPin(file, at.lat(), at.lon(), taken, true));
        }
        pins.sort(Comparator.comparing(PhotoPin::taken, Comparator.nullsLast(Comparator.naturalOrder())));
        return pins;
    }

    /** 사진을 찍은 때 지나던 경로 위의 점. 기록 시간 밖이면 null. */
    private static Profile.Sample sampleAt(Photos.Info info, List<TrackPath> tracks) {
        Profile.Sample best = null;
        Duration nearest = null;
        for (TrackPath track : tracks) {
            boolean before = false, after = false;
            Profile.Sample closest = null;
            Duration gap = null;
            for (Profile.Sample s : track.profile().samples()) {
                if (s.time() == null) continue;
                // 사진에 시차가 없으면 카메라 시계가 현지 시각에 맞춰져 있다고 본다.
                Duration d = info.offset() == null
                        ? Duration.between(s.time().toLocalDateTime(), info.taken())
                        : Duration.between(s.time().toInstant(), info.taken().toInstant(info.offset()));
                if (d.isNegative()) after = true;
                else before = true;
                if (gap != null && d.abs().compareTo(gap) >= 0) continue;
                gap = d.abs();
                closest = s;
            }
            if (closest == null || !(before && after) && gap.compareTo(MARGIN) > 0) continue;
            if (nearest != null && gap.compareTo(nearest) >= 0) continue;
            nearest = gap;
            best = closest;
        }
        return best;
    }
}
