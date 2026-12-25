package com.example.trackingdiary;

import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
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
 * 저장 폴더/2026-05-03/diary.txt       경로에 딸리지 않은 하루 일기
 * 저장 폴더/2026-05-03/북한산.gpx
 * 저장 폴더/2026-05-03/북한산.gpx.txt  그 경로의 일지
 * 저장 폴더/2026-05-03/places.txt      하루 일기에 찍어 둔 위치
 * 저장 폴더/2026-05-03/places.route    그 위치를 길로 이은 경로(GPX 형식)
 * 저장 폴더/2026-05-03/정상.jpg
 * 저장 폴더/2026-05-03/diary.form      하루 일기의 입력칸. 경로의 일지는 북한산.gpx.form
 * </pre>
 *
 * 경로가 하나뿐이고 그 일지 파일도 찍어 둔 위치도 없으면 diary.txt를 그 경로의 일지로 본다.
 * 예전 버전의 기록과, 일기를 먼저 쓰고 나중에 GPX를 넣은 날이 여기에 해당한다.
 */
public final class DiaryStore {
    /** 보관 중인 GPX 파일과 그 일지. GPX를 읽지 못했으면 summary가 null이다. */
    public record Track(Path file, TrackSummary summary, String text, DiaryForm form) {
        Track(Path file, TrackSummary summary, String text) {
            this(file, summary, text, DiaryForm.EMPTY);
        }
    }

    private static final Comparator<Track> BY_START = Comparator.comparing(
            t -> t.summary() == null ? null : t.summary().start(), Comparator.nullsLast(Comparator.naturalOrder()));

    static final String FORM = ".form";
    private static final String DIARY_FILE = "diary.txt";
    private static final String DIARY_FORM = "diary" + FORM;
    private static final String PLACES_FILE = "places.txt";
    /** 가져온 GPX와 섞이지 않도록 확장자를 다르게 쓴다. */
    private static final String ROUTE_FILE = "places.route";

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

    private static Path ownText(Path track) {
        return track.resolveSibling(track.getFileName() + ".txt");
    }

    private static Path ownForm(Path track) {
        return track.resolveSibling(track.getFileName() + FORM);
    }

    /** 하루 일기의 글과 입력칸을 일지로 쓰는 경로. 없으면 null. */
    private Path diaryOwner(LocalDate date) throws IOException {
        List<Path> tracks = trackFiles(date);
        if (tracks.size() != 1 || Files.exists(ownText(tracks.get(0)))
                || Files.exists(ownForm(tracks.get(0)))) return null;
        if (Files.exists(dir(date).resolve(PLACES_FILE))) return null; // 위치를 찍은 일기는 GPX와 별개의 일지다.
        boolean written = Files.exists(dir(date).resolve(DIARY_FILE)) || Files.exists(dir(date).resolve(DIARY_FORM));
        return written ? tracks.get(0) : null;
    }

    /** 하루 일기를 일지로 쓰는 경로가 있으면, 그 경로의 일지 파일로 옮겨 다른 일지와 섞이지 않게 한다. */
    private void settleOwner(LocalDate date) throws IOException {
        Path owner = diaryOwner(date);
        if (owner == null) return;
        Path text = dir(date).resolve(DIARY_FILE), form = dir(date).resolve(DIARY_FORM);
        if (Files.exists(form)) Files.move(form, ownForm(owner));
        if (Files.exists(text)) Files.move(text, ownText(owner));
    }

    /** 일지의 입력칸. track이 null이면 하루 일기. */
    DiaryForm readForm(LocalDate date, Path track) throws IOException {
        Path owner = diaryOwner(date);
        if (track == null && owner != null) return DiaryForm.EMPTY;
        boolean shared = track == null || track.equals(owner);
        return DiaryForm.read(read(shared ? dir(date).resolve(DIARY_FORM) : ownForm(track)));
    }

    void writeForm(LocalDate date, Path track, DiaryForm form) throws IOException {
        if (track != null) settleOwner(date);
        Path file = track == null ? dir(date).resolve(DIARY_FORM) : ownForm(track);
        if (form.isEmpty()) {
            Files.deleteIfExists(file);
            deleteIfEmpty(dir(date));
        } else {
            write(file, form.write());
        }
    }

    private static String read(Path file) throws IOException {
        return Files.exists(file) ? Files.readString(file) : "";
    }

    /** 경로에 딸리지 않은 하루 일기. */
    public String readText(LocalDate date) throws IOException {
        return diaryOwner(date) == null ? read(dir(date).resolve(DIARY_FILE)) : "";
    }

    /** 경로의 일지. track이 null이면 하루 일기. */
    public String readText(LocalDate date, Path track) throws IOException {
        if (track == null) return readText(date);
        return read(track.equals(diaryOwner(date)) ? dir(date).resolve(DIARY_FILE) : ownText(track));
    }

    public void writeText(LocalDate date, String text) throws IOException {
        Path file = dir(date).resolve(DIARY_FILE);
        if (text.isBlank()) {
            Files.deleteIfExists(file);
            deleteIfEmpty(dir(date));
        } else {
            write(file, text);
        }
    }

    /** 경로의 일지를 저장한다. track이 null이면 하루 일기. */
    public void writeText(LocalDate date, Path track, String text) throws IOException {
        if (track == null) {
            writeText(date, text);
            return;
        }
        settleOwner(date);
        // 비운 일지도 빈 파일로 남겨, 하루 일기가 이 경로의 일지로 잘못 이어지지 않게 한다.
        write(ownText(track), text);
    }

    /** 저장 도중 문제가 생겨도 기존 일기가 남도록 임시 파일에 쓴 뒤 바꾼다. */
    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, text);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    /** 하루 일기에 찍어 둔 위치. 한 줄에 위도, 경도, 이름이 탭으로 나뉘어 있다. */
    public List<TrackPath.Place> places(LocalDate date) throws IOException {
        List<TrackPath.Place> places = new ArrayList<>();
        for (String line : read(dir(date).resolve(PLACES_FILE)).lines().toList()) {
            String[] parts = line.split("\t", 3);
            if (parts.length < 3) continue;
            try {
                double lat = Double.parseDouble(parts[0]), lon = Double.parseDouble(parts[1]);
                if (Math.abs(lat) <= 90 && Math.abs(lon) <= 180) places.add(new TrackPath.Place(parts[2], lat, lon));
            } catch (NumberFormatException e) {
                // 알아볼 수 없는 줄은 건너뛴다.
            }
        }
        return List.copyOf(places);
    }

    private static List<String> coordinates(List<TrackPath.Place> places) {
        return places.stream().map(p -> String.format(Locale.ROOT, "%.6f\t%.6f", p.lat(), p.lon())).toList();
    }

    /** 위치를 이은 경로. 만든 적이 없으면 null. */
    public Track route(LocalDate date) throws IOException {
        Path file = dir(date).resolve(ROUTE_FILE);
        if (!Files.exists(file)) return null;
        TrackSummary summary = cache.get(file);
        if (summary == null) {
            try {
                summary = GpxAnalyzer.analyze(file);
                cache.put(file, summary);
            } catch (IOException e) {
                // 경로가 손상돼도 일기와 위치는 보여 준다.
            }
        }
        return new Track(file, summary, "");
    }

    /** @param gpx 위치를 이은 GPX 내용. null이면 지운다. */
    public void writeRoute(LocalDate date, String gpx) throws IOException {
        Path file = dir(date).resolve(ROUTE_FILE);
        if (gpx == null) Files.deleteIfExists(file);
        else write(file, gpx);
        cache.remove(file);
    }

    /** 위치를 저장한다. 좌표나 순서가 바뀌면 전에 이은 경로는 맞지 않으므로 지운다. */
    public void writePlaces(LocalDate date, List<TrackPath.Place> places) throws IOException {
        if (!coordinates(places).equals(coordinates(places(date)))) writeRoute(date, null);
        Path file = dir(date).resolve(PLACES_FILE);
        if (places.isEmpty()) {
            Files.deleteIfExists(file);
            deleteIfEmpty(dir(date));
            return;
        }
        settleOwner(date);
        StringBuilder text = new StringBuilder();
        for (TrackPath.Place p : places) {
            text.append(coordinates(List.of(p)).get(0)).append('\t').append(p.name().replaceAll("\\s+", " ")).append('\n');
        }
        write(file, text.toString());
    }

    /** 보관 중인 GPX 파일을 이름순으로 늘어놓는다. 내용은 읽지 않는다. */
    public List<Path> trackFiles(LocalDate date) throws IOException {
        return gpxFiles(dir(date));
    }

    /** 보관 중인 경로를 출발한 순서대로 늘어놓는다. */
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
            result.add(new Track(file, summary, readText(date, file), readForm(date, file)));
        }
        result.sort(BY_START);
        return result;
    }

    /** GPX 사본을 해당 날짜에 보관한다. 보관한 파일을 돌려주며, 같은 내용이 이미 있으면 null. */
    public Path addTrack(LocalDate date, Path source, TrackSummary summary) throws IOException {
        Path dir = dir(date);
        String base = source.getFileName().toString().replaceFirst("(?i)\\.gpx$", "");
        settleOwner(date); // 경로가 둘이 되면 하루 일기가 누구의 일지인지 알 수 없다.
        Path target = keep(dir, source, gpxFiles(dir), base, ".gpx");
        if (target == null) return null;
        cache.put(target, summary);
        return target;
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

    /** GPX 사본을 지운다. 일지는 하루 일기에 붙여 남긴다. */
    public void removeTrack(Path file) throws IOException {
        Files.deleteIfExists(file);
        cache.remove(file);
        String text = read(ownText(file));
        Path form = ownForm(file), diaryForm = file.resolveSibling(DIARY_FORM);
        if (Files.exists(form)) {
            // 하루 일기의 입력칸이 이미 차 있으면 글로 옮겨 적는다.
            if (Files.exists(diaryForm)) text = read(form) + text;
            else Files.move(form, diaryForm);
        }
        if (!text.isBlank()) {
            Path diary = file.resolveSibling(DIARY_FILE);
            String current = read(diary).stripTrailing();
            write(diary, current.isEmpty() ? text : current + "\n\n" + text);
        }
        Files.deleteIfExists(ownText(file));
        Files.deleteIfExists(form);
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
