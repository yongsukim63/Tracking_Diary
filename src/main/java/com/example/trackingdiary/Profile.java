package com.example.trackingdiary;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/** 경로를 따라가며 본 고도와 속도. */
public record Profile(List<Sample> samples, List<Mark> marks) {
    static final Profile EMPTY = new Profile(List.of(), List.of());

    /**
     * 경로 위의 한 점.
     *
     * @param meters       출발점부터 이동한 거리
     * @param ele          고도(m). 없으면 NaN
     * @param kmh          속도. 알 수 없으면 NaN
     * @param time         그곳 시간대로 나타낸 기록 시각. 없으면 null
     * @param segmentStart 기록이 끊겼다가 다시 시작된 점인지
     */
    public record Sample(double meters, double lat, double lon, double ele, double kmh, ZonedDateTime time,
                         boolean segmentStart) {}

    /** 웨이포인트를 지나간 곳. */
    public record Mark(String name, Sample at) {}

    /** 오르막과 내리막을 따로 더한 높이. 일지의 상승고도, 하강고도와 같은 방법으로 센다. */
    static final class Climb {
        /** GPS 고도 오차가 누적 상승에 쌓이지 않도록, 이보다 작은 변화는 무시한다. */
        private static final double NOISE_M = 5;
        double ascent, descent;
        private double reference = Double.NaN;

        /** 기록이 끊긴 곳. 그 사이의 높이 차이는 세지 않는다. */
        void restart() {
            reference = Double.NaN;
        }

        void add(double ele) {
            if (Double.isNaN(reference)) {
                reference = ele;
            } else if (Math.abs(ele - reference) >= NOISE_M) {
                double change = ele - reference;
                if (change > 0) ascent += change;
                else descent -= change;
                reference = ele;
            }
        }
    }

    double meters() {
        return samples.isEmpty() ? 0 : samples.get(samples.size() - 1).meters();
    }

    /** 1km마다(긴 경로는 5km마다) 하나씩 고른 지점. */
    List<Mark> kilometers() {
        int step = meters() > 30_000 ? 5 : 1, next = step;
        List<Mark> result = new ArrayList<>();
        for (Sample s : samples) {
            if (s.meters() < next * 1000.0) continue;
            int km = (int) (s.meters() / 1000) / step * step; // 점 사이가 멀면 몇 지점을 건너뛸 수 있다.
            result.add(new Mark(km + "km", s));
            next = km + step;
        }
        return result;
    }
}
