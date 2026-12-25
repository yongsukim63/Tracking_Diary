package com.example.trackingdiary;

import java.util.List;

/**
 * 지도에 그릴 경로 원본. 좌표는 {위도, 경도}이고 솎아 내지 않는다.
 *
 * @param name 여러 날의 경로를 함께 볼 때 출발점에 적을 이름. 하루의 경로를 볼 때는 null
 */
public record TrackPath(List<List<double[]>> segments, List<Place> waypoints, Profile profile, String name) {
    public record Place(String name, double lat, double lon) {}

    public TrackPath(List<List<double[]>> segments, List<Place> waypoints) {
        this(segments, waypoints, Profile.EMPTY);
    }

    public TrackPath(List<List<double[]>> segments, List<Place> waypoints, Profile profile) {
        this(segments, waypoints, profile, null);
    }

    /** 지점과 그래프를 빼고 이름만 붙인 경로. */
    TrackPath named(String name) {
        return new TrackPath(segments, List.of(), Profile.EMPTY, name);
    }
}
