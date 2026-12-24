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
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * 날짜별 폴더에 일기와 GPX, 사진 사본을 보관한다.
 *
 * <pre>
 * 저장 폴더/2026-05-03/diary.txt
 * 저장 폴더/2026-05-03/북한산.gpx
 * 저장 폴더/2026-05-03/정상.jpg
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
        String base = source.getFileName().toString().replaceFirst("(?i)\\.gpx$", "");
        Path target = keep(dir, source, gpxFiles(dir), base, ".gpx");
        if (target == null) return false;
        cache.put(target, summary);
        return true;
    }

    public List<Path> photos(LocalDate date) throws IOException {
        return files(dir(date), Photos::isReadable);
    }

    /** 사진 사본을 해당 날짜에 보관한다. 같은 사진이 이미 있으면 false. */
    public synchronized boolean addPhoto(LocalDate date, Path source) throws IOException {
        Photos.load(source, 16); // 읽을 수 없는 파일은 보관하지 않는다.
        String name = source.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return keep(dir(date), source, photos(date), name.substring(0, dot), name.substring(dot)) != null;
    }

    public void removePhoto(Path file) throws IOException {
        Files.deleteIfExists(file);
        Photos.forget(file);
        deleteIfEmpty(file.getParent());
    }

    /** 이름이 겹치지 않게 복사한다. 같은 내용이 이미 있으면 null. */
    private static Path keep(Path dir, Path source, List<Path> existing, String base, String extension) throws IOException {
        for (Path file : existing) {
            if (Files.mismatch(file, source) == -1) return null;
        }
        Files.createDirectories(dir);
        Path target = dir.resolve(base + extension);
        for (int i = 2; Files.exists(target); i++) {
            target = dir.resolve(base + " (" + i + ")" + extension);
        }
        Files.copy(source, target);
        return target;
    }

    public void removeTrack(Path file) throws IOException {
        Files.deleteIfExists(file);
        cache.remove(file);
        deleteIfEmpty(file.getParent());
    }

    private static List<Path> gpxFiles(Path dir) throws IOException {
        return files(dir, f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".gpx"));
    }

    private static List<Path> files(Path dir, Predicate<Path> filter) throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(filter).sorted().toList();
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
