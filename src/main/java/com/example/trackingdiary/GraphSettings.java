package com.example.trackingdiary;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 지도 아래 그래프의 모양.
 *
 * @param elevation 고도 그래프를 보일지
 * @param speed     속도 그래프를 보일지
 * @param scale     처음 높이의 몇 배로 그릴지
 */
record GraphSettings(boolean elevation, boolean speed, double scale) {
    static final GraphSettings DEFAULT = new GraphSettings(true, true, 1);
    static final double MIN = 0.5, MAX = 6;

    GraphSettings {
        scale = Double.isNaN(scale) ? 1 : Math.max(MIN, Math.min(MAX, scale));
    }

    boolean visible() {
        return elevation || speed;
    }

    GraphSettings withElevation(boolean next) {
        return new GraphSettings(next, speed, scale);
    }

    GraphSettings withSpeed(boolean next) {
        return new GraphSettings(elevation, next, scale);
    }

    GraphSettings withScale(double next) {
        return new GraphSettings(elevation, speed, next);
    }

    static GraphSettings load(Path file) {
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(file)) {
            p.load(in);
            return new GraphSettings(Boolean.parseBoolean(p.getProperty("elevation", "true")),
                    Boolean.parseBoolean(p.getProperty("speed", "true")), Double.parseDouble(p.getProperty("scale", "1")));
        } catch (IOException | IllegalArgumentException e) {
            return DEFAULT; // 아직 저장한 적이 없거나 알 수 없는 값
        }
    }

    void save(Path file) throws IOException {
        Properties p = new Properties();
        p.setProperty("elevation", String.valueOf(elevation));
        p.setProperty("speed", String.valueOf(speed));
        p.setProperty("scale", String.valueOf(scale));
        Files.createDirectories(file.getParent());
        try (Writer out = Files.newBufferedWriter(file)) {
            p.store(out, null);
        }
    }
}
