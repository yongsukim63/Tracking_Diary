package com.example.trackingdiary;

import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * 날짜별 폴더에 일기와 GPX 사본을 보관한다.
 *
 * <pre>
 * 저장 폴더/2026-05-03/diary.txt
 * 저장 폴더/2026-05-03/북한산.gpx
 * </pre>
 */
public final class DiaryStore {
    /** 보관 중인 GPX 파일. 읽지 못했으면 summary가 null이다. */
    public record Track(Path file, TrackSummary summary) {}

    private static final String DIARY_FILE = "diary.txt";

    private final Path root;
    private final Map<Path, TrackSummary> cache = new ConcurrentHashMap<>();

    public DiaryStore(Path root) {
        this.root = root;
    }

    public Path root() {
        return root;
    }

    private Path dir(LocalDate date) {
        return root.resolve(date.toString());
    }

    public String readText(LocalDate date) throws IOException {
        Path file = dir(date).resolve(DIARY_FILE);
        return Files.exists(file) ? Files.readString(file) : "";
    }

    public void writeText(LocalDate date, String text) throws IOException {
        Path dir = dir(date);
        Path file = dir.resolve(DIARY_FILE);
        if (text.isBlank()) {
            Files.deleteIfExists(file);
            deleteIfEmpty(dir);
            return;
        }
        Files.createDirectories(dir);
        // 저장 도중 문제가 생겨도 기존 일기가 남도록 임시 파일에 쓴 뒤 바꾼다.
        Path temp = dir.resolve(DIARY_FILE + ".tmp");
        Files.writeString(temp, text);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    public List<Track> tracks(LocalDate date) throws IOException {
        List<Track> result = new ArrayList<>();
        for (Path file : gpxFiles(dir(date))) {
            TrackSummary summary = cache.get(file);
            if (summary == null) {
                try {
                    summary = GpxAnalyzer.analyze(file);
                    cache.put(file, summary);
                } catch (IOException e) {
                    // 파일 하나가 손상돼도 나머지는 보여 준다.
                }
            }
            result.add(new Track(file, summary));
        }
        return result;
    }

    /** GPX 사본을 해당 날짜에 보관한다. 같은 내용이 이미 있으면 false. */
    public boolean addTrack(LocalDate date, Path source, TrackSummary summary) throws IOException {
        Path dir = dir(date);
        for (Path existing : gpxFiles(dir)) {
            if (Files.mismatch(existing, source) == -1) return false;
        }
        Files.createDirectories(dir);
        String base = source.getFileName().toString().replaceFirst("(?i)\\.gpx$", "");
        Path target = dir.resolve(base + ".gpx");
        for (int i = 2; Files.exists(target); i++) {
            target = dir.resolve(base + " (" + i + ").gpx");
        }
        Files.copy(source, target);
        cache.put(target, summary);
        return true;
    }

    public void removeTrack(Path file) throws IOException {
        Files.deleteIfExists(file);
        cache.remove(file);
        deleteIfEmpty(file.getParent());
    }

    private static List<Path> gpxFiles(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".gpx"))
                    .sorted().toList();
        }
    }

    private static void deleteIfEmpty(Path dir) throws IOException {
        try {
            Files.deleteIfExists(dir);
        } catch (DirectoryNotEmptyException e) {
            // 다른 기록이 남아 있으면 그대로 둔다.
        }
    }
}
