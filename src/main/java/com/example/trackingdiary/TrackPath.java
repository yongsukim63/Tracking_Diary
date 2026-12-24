package com.example.trackingdiary;

import java.util.List;

/** 지도에 그릴 경로 원본. 좌표는 {위도, 경도}이고 솎아 내지 않는다. */
public record TrackPath(List<List<double[]>> segments, List<Place> waypoints, Profile profile) {
    public record Place(String name, double lat, double lon) {}

    public TrackPath(List<List<double[]>> segments, List<Place> waypoints) {
        this(segments, waypoints, Profile.EMPTY);
    }
}
