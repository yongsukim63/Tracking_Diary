package com.example.trackingdiary;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/**
 * GPX 파일 하나를 분석한 결과.
 *
 * @param start     첫 기록 시각. 시간 정보가 없으면 null
 * @param end       마지막 기록 시각. 시간 정보가 없으면 null
 * @param moving    멈춰 있던 시간을 뺀 이동 시간
 * @param minEle    최저 고도(m). 고도 정보가 없으면 null
 * @param maxEle    최고 고도(m). 고도 정보가 없으면 null
 * @param waypoints 경로에서 지나간 순서대로 늘어놓은 웨이포인트 이름
 * @param route     그리기용으로 솎아 낸 경로. 구간(segment)별 {위도, 경도} 목록
 */
public record TrackSummary(
        String name,
        Activity activity,
        Instant start,
        Instant end,
        Duration moving,
        double distanceM,
        double ascentM,
        double descentM,
        Double minEle,
        Double maxEle,
        List<String> waypoints,
        List<List<double[]>> route) {

    public boolean hasTime() {
        return start != null;
    }

    /** 출발한 곳의 시간대. 시간 정보가 없으면 쓸 일이 없으므로 PC의 시간대를 준다. 알 수 없으면 예외를 던진다. */
    ZoneId zone() throws IOException {
        if (!hasTime()) return ZoneId.systemDefault();
        double[] first = route.get(0).get(0);
        return TimeZones.at(first[0], first[1]);
    }

    public Duration elapsed() {
        return hasTime() ? Duration.between(start, end) : Duration.ZERO;
    }

    static double kmh(double meters, Duration time) {
        return time.isZero() ? 0 : meters / time.toMillis() * 3600;
    }
}
