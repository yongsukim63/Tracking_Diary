package com.example.trackingdiary;

import java.util.Locale;

/** 활동 종류. GPX의 type 값을 우선 쓰고, 없으면 속도와 상승 고도로 추정한다. */
public enum Activity {
    HIKING("등산"),
    WALKING("걷기"),
    RUNNING("달리기"),
    CYCLING("자전거"),
    VEHICLE("차량 이동"),
    UNKNOWN("이동");

    public final String label;

    Activity(String label) {
        this.label = label;
    }

    static Activity of(String gpxType, double movingKmh, double distanceM, double ascentM) {
        String type = gpxType == null ? "" : gpxType.toLowerCase(Locale.ROOT);
        if (type.contains("hik") || type.contains("등산") || type.contains("mountaineer")) return HIKING;
        if (type.contains("walk") || type.contains("걷기")) return WALKING;
        if (type.contains("run") || type.contains("달리기")) return RUNNING;
        if (type.contains("cycl") || type.contains("bik") || type.contains("rid") || type.contains("자전거")) return CYCLING;
        if (type.contains("driv")) return VEHICLE;

        if (movingKmh <= 0) return UNKNOWN;
        if (movingKmh < 7) {
            boolean steep = ascentM >= 200 && ascentM / distanceM >= 0.03;
            return steep ? HIKING : WALKING;
        }
        if (movingKmh < 14) return RUNNING;
        if (movingKmh < 40) return CYCLING;
        return VEHICLE;
    }
}
