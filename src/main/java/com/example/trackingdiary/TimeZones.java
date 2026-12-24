package com.example.trackingdiary;

import java.lang.ref.WeakReference;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.iakovlev.timeshape.TimeZoneEngine;

/** 좌표가 속한 나라(지역)의 시간대를 찾는다. 경계 자료는 프로그램에 들어 있어 인터넷이 필요 없다. */
final class TimeZones {
    private static final Map<List<Double>, ZoneId> FOUND = new HashMap<>();
    /** 전 세계 경계는 메모리를 200MB 넘게 쓰므로, 잇달아 찾는 동안만 두고 회수되게 한다. */
    private static WeakReference<TimeZoneEngine> loaded = new WeakReference<>(null);

    private TimeZones() {}

    /** 찾지 못하면 PC의 시간대. 처음 찾는 곳은 1~2초 걸리므로 작업 스레드에서 부른다. */
    static synchronized ZoneId at(double lat, double lon) {
        return FOUND.computeIfAbsent(List.of(lat, lon), k -> find(lat, lon).orElseGet(ZoneId::systemDefault));
    }

    static synchronized Optional<ZoneId> find(double lat, double lon) {
        try {
            TimeZoneEngine engine = loaded.get();
            if (engine == null) {
                engine = TimeZoneEngine.initialize();
                loaded = new WeakReference<>(engine);
            }
            return engine.query(lat, lon);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }
}
