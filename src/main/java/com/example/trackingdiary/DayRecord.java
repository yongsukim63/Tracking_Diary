package com.example.trackingdiary;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** 화면에 보여 줄 하루치 기록. */
record DayRecord(String text, List<DiaryStore.Track> tracks, List<Path> photos) {
    static final DayRecord EMPTY = new DayRecord("", List.of(), List.of());

    List<TrackSummary> summaries() {
        return tracks.stream().map(DiaryStore.Track::summary).filter(Objects::nonNull).toList();
    }

    double distanceM() {
        return summaries().stream().mapToDouble(TrackSummary::distanceM).sum();
    }

    /** 달력 칸에 보여 줄 제목. 산행지가 있으면 산행지, 없으면 일기 첫 줄. */
    String headline() {
        for (String line : text.lines().toList()) {
            if (line.startsWith(DiaryWriter.PLACE)) return line.substring(DiaryWriter.PLACE.length()).strip();
        }
        return text.lines().map(String::strip).filter(s -> !s.isEmpty()).findFirst().orElse("");
    }
}
