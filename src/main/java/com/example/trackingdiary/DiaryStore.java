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
 * 저장 폴더/2026-05-03/note-2.txt      GPX 없는 일지가 하루에 더 있을 때
 * 저장 폴더/2026-05-03/북한산.gpx
 * 저장 폴더/2026-05-03/북한산.gpx.txt  그 경로의 일지
 * 저장 폴더/2026-05-03/places.txt      하루 일기에 찍어 둔 위치
 * 저장 폴더/2026-05-03/places.route    그 위치를 길로 이은 경로(GPX 형식)
 * 저장 폴더/2026-05-03/정상.jpg
 * 저장 폴더/2026-05-03/북한산.mp4      경로 영상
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

        /** 화면에 보여 줄 파일 이름. .gpx는 뺀다. */
        String fileName() {
            return fileName(file);
        }

        static String fileName(Path file) {
            return file.getFileName().toString().replaceFirst("(?i)\\.gpx$", "");
        }
    }

    private static final Comparator<Track> BY_START = Comparator.comparing(
            t -> t.summary() == null ? null : t.summary().start(), Comparator.nullsLast(Comparator.naturalOrder()));

    static final List<String> VIDEOS = List.of("mp4", "mov", "m4v", "avi", "wmv", "mkv", "webm");
    static final String FORM = ".form";
    private static final String DIARY_FILE = "diary.txt";
    private static final String DIARY_FORM = "diary" + FORM;
    private static final String PLACES_FILE = "places.txt";
    /** 지운 일지를 옮겨 두는 폴더. */
    static final String TRASH = "삭제한 일지";
    /** 가져온 GPX와 섞이지 않도록 확장자를 다르게 쓴다. */
    static final String ROUTE_FILE = "places.route";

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
        if (!notes(date).isEmpty()) return null; // 여러 일지 가운데 어느 것이 이 경로의 것인지 알 수 없다.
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

    static boolean isNote(Path file) {
        return file.getFileName().toString().matches("note-\\d+");
    }

    /** GPX 없이 쓴 일지 가운데 하루 일기 다음의 것들. 글과 입력칸 파일의 앞부분 이름이며 그 자체는 파일이 아니다. */
    public List<Path> notes(LocalDate date) throws IOException {
        return files(dir(date), f -> f.getFileName().toString().matches("note-\\d+\\.(txt|form)")).stream()
                .map(f -> f.resolveSibling(f.getFileName().toString().replaceFirst("\\..*", ""))).distinct()
                .sorted(Comparator.comparingInt(DiaryStore::noteNumber)).toList();
    }

    private static int noteNumber(Path note) {
        return Integer.parseInt(note.getFileName().toString().substring(5));
    }

    List<Track> noteTracks(LocalDate date) throws IOException {
        List<Track> result = new ArrayList<>();
        for (Path note : notes(date)) result.add(new Track(note, null, readText(date, note), readForm(date, note)));
        return result;
    }

    /** 그날의 모든 일지. 하루 일기는 file이 null이다. */
    List<Track> journals(LocalDate date) throws IOException {
        return withDiary(date, tracks(date));
    }

    /** 그날의 모든 일지. 입력칸이 enough를 채운 일지는 GPX를 읽지 않아 summary가 null일 수 있다. */
    List<Track> journals(LocalDate date, Predicate<DiaryForm> enough) throws IOException {
        List<Track> result = new ArrayList<>();
        for (Path file : gpxFiles(dir(date))) {
            DiaryForm form = readForm(date, file);
            result.add(new Track(file, enough.test(form) ? cache.get(file) : summary(file), readText(date, file), form));
        }
        return withDiary(date, result);
    }

    /** 그날 모든 일지의 입력칸. 모든 날짜를 빨리 훑을 수 있게 폴더를 한 번만 읽는다. */
    List<DiaryForm> forms(LocalDate date) throws IOException {
        List<Path> all = files(dir(date), f -> true);
        List<DiaryForm> forms = new ArrayList<>();
        for (Path file : all) {
            String name = file.getFileName().toString();
            if (!name.endsWith(FORM)) continue;
            // GPX를 잃은 입력칸은 일지로 보이지 않으므로 뺀다.
            Path owner = file.resolveSibling(name.substring(0, name.length() - FORM.length()));
            if (name.equals(DIARY_FORM) || isNote(owner) || all.contains(owner)) forms.add(DiaryForm.read(read(file)));
        }
        return forms;
    }

    private List<Track> withDiary(LocalDate date, List<Track> tracks) throws IOException {
        List<Track> result = new ArrayList<>(tracks);
        Track diary = new Track(null, null, readText(date), readForm(date, null));
        if (!diary.text().isBlank() || !diary.form().isEmpty()) result.add(diary);
        result.addAll(noteTracks(date));
        return result;
    }

    /** GPX 없는 일지를 더한다. 있던 일지는 건드리지 않는다.
     *  @return 더한 일지. 하루 일기로 넣었으면 null */
    Path addJournal(LocalDate date, String text, DiaryForm form) throws IOException {
        settleOwner(date);
        Path note = null;
        if (!readText(date).isBlank() || !readForm(date, null).isEmpty()) {
            List<Path> notes = notes(date);
            int number = notes.isEmpty() ? 2 : noteNumber(notes.get(notes.size() - 1)) + 1;
            note = dir(date).resolve("note-" + number);
        }
        writeText(date, note, text);
        writeForm(date, note, form);
        return note;
    }

    /** GPX 없는 일지의 글과 입력칸을 지운다. journal이 null이면 하루 일기. */
    void removeJournal(LocalDate date, Path journal) throws IOException {
        Files.deleteIfExists(journal == null ? dir(date).resolve(DIARY_FILE) : ownText(journal));
        Files.deleteIfExists(journal == null ? dir(date).resolve(DIARY_FORM) : ownForm(journal));
        deleteIfEmpty(dir(date));
    }

    /** 일지 하나를 지운다. 글과 입력칸, GPX, 찍어 둔 위치를 저장 폴더의 {@value #TRASH}로 옮긴다. 사진과 영상은 그날의 다른 일지도 쓰므로 남긴다.
     *  @param journal GPX나 note. 하루 일기면 null
     *  @return 옮겨 둔 폴더. 지울 것이 없으면 null */
    Path trashJournal(LocalDate date, Path journal) throws IOException {
        Path dir = dir(date), owner = diaryOwner(date);
        List<Path> files = new ArrayList<>();
        if (journal != null) files.addAll(List.of(journal, ownText(journal), ownForm(journal)));
        if (journal == null && owner == null) files.addAll(List.of(dir.resolve(PLACES_FILE), dir.resolve(ROUTE_FILE)));
        if (journal == null ? owner == null : journal.equals(owner)) files.addAll(List.of(dir.resolve(DIARY_FILE), dir.resolve(DIARY_FORM)));
        files.removeIf(f -> !Files.exists(f));
        if (files.isEmpty()) return null;

        Path trash = root.resolve(TRASH).resolve(date.toString());
        for (int i = 2; Files.exists(trash); i++) trash = trash.resolveSibling(date + " (" + i + ")");
        Files.createDirectories(trash);
        List<Path> moved = new ArrayList<>();
        try {
            for (Path file : files) {
                Files.move(file, trash.resolve(file.getFileName()));
                moved.add(file);
            }
        } catch (IOException e) { // 일부만 지워지지 않게 되돌린다.
            for (Path file : moved) Files.move(trash.resolve(file.getFileName()), file);
            deleteIfEmpty(trash);
            throw e;
        }
        if (journal != null) cache.remove(journal);
        // 따로 있던 하루 일기가, 남은 경로의 일지로 바뀌지 않게 한다.
        Path adopted = journal == null || journal.equals(owner) || owner != null ? null : diaryOwner(date);
        if (adopted != null) Files.createFile(ownText(adopted));
        deleteIfEmpty(dir);
        return trash;
    }

    /** 기록이 있는 날짜를 이른 순서로 늘어놓는다. */
    List<LocalDate> dates() throws IOException {
        return files(root, Files::isDirectory).stream().map(d -> d.getFileName().toString())
                .filter(name -> name.matches("\\d{4}-(0\\d|1[0-2])-([0-2]\\d|3[01])")).map(LocalDate::parse).toList();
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
        if (isNote(track) && text.isBlank()) {
            Files.deleteIfExists(ownText(track));
            deleteIfEmpty(dir(date));
            return;
        }
        // 비운 일지도 빈 파일로 남겨, 하루 일기가 이 경로의 일지로 잘못 이어지지 않게 한다.
        write(ownText(track), text);
    }

    /** 저장 도중 문제가 생겨도 기존 일기가 남도록 임시 파일에 쓴 뒤 바꾼다. */
    static void write(Path file, String text) throws IOException {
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
            result.add(new Track(file, summary(file), readText(date, file), readForm(date, file)));
        }
        result.sort(BY_START);
        return result;
    }

    /** GPX를 분석한 결과. 파일 하나가 손상돼도 나머지는 보여 줄 수 있게, 읽지 못하면 null을 준다. */
    private TrackSummary summary(Path file) {
        TrackSummary summary = cache.get(file);
        if (summary == null) {
            try {
                summary = GpxAnalyzer.analyze(file);
                cache.put(file, summary);
            } catch (IOException e) {
                return null;
            }
        }
        return summary;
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

    /** GPX를 그날 먼저 쓴 일지와 잇지 않고 빈 일지로 더한다. 같은 내용이 이미 있으면 null. */
    Path addSeparateTrack(LocalDate date, Path source, TrackSummary summary) throws IOException {
        Path file = addTrack(date, source, summary);
        if (file != null) write(ownText(file), ""); // 일지 파일이 없으면 하루 일기가 이 경로의 일지가 된다.
        return file;
    }

    /** 그날 쓴 일지 가운데 GPX가 없는 것. 하루 일기는 file이 null이다. */
    List<Track> looseJournals(LocalDate date) throws IOException {
        return journals(date).stream().filter(j -> j.file() == null || isNote(j.file())).toList();
    }

    /** 따로 있던 GPX를 같은 날의 다른 일지에 넣는다. GPX의 일지는 text와 form으로 바뀌고, 넣은 일지는 따로 남지 않는다.
     *  @param journal GPX가 없는 일지. 하루 일기면 null */
    void joinTrack(LocalDate date, Path track, Path journal, String text, DiaryForm form) throws IOException {
        writeText(date, track, text);
        writeForm(date, track, form);
        if (journal == null) writeRoute(date, null); // 실제 기록이 생겼으므로 계산한 경로는 쓰지 않는다.
        removeJournal(date, journal);
    }

    /** 있던 일지에 GPX를 넣거나, GPX 일지를 다른 날짜로 옮긴다. 옮긴 날짜에 있던 일지는 건드리지 않는다.
     *  @param journal 원래 일지. 하루 일기면 null
     *  @param source  넣을 GPX. journal이 GPX면 그 파일
     *  @return 보관한 파일. 같은 GPX가 그 날짜에 이미 있으면 null이고 아무것도 바꾸지 않는다. */
    Path attachTrack(LocalDate from, Path journal, LocalDate to, Path source, TrackSummary summary) throws IOException {
        settleOwner(from);
        String text = readText(from, journal);
        DiaryForm form = readForm(from, journal);
        Path file = addTrack(to, source, summary);
        if (file == null) return null;
        // settleOwner를 거치면 옮긴 날짜의 하루 일기가 이 경로의 일지로 바뀌므로 곧바로 쓴다.
        write(ownText(file), text);
        if (!form.isEmpty()) write(ownForm(file), form.write());
        if (journal == null) {
            List<TrackPath.Place> places = places(from);
            writeRoute(from, null); // 실제 기록이 생겼으므로 계산한 경로는 쓰지 않는다.
            if (!from.equals(to) && !places.isEmpty() && places(to).isEmpty()) {
                writePlaces(to, places);
                writePlaces(from, List.of());
            }
        }
        Files.deleteIfExists(journal == null ? dir(from).resolve(DIARY_FILE) : ownText(journal));
        Files.deleteIfExists(journal == null ? dir(from).resolve(DIARY_FORM) : ownForm(journal));
        if (journal != null && !isNote(journal)) {
            Files.deleteIfExists(journal);
            cache.remove(journal);
        }
        deleteIfEmpty(dir(from));
        return file;
    }

    public List<Path> photos(LocalDate date) throws IOException {
        return files(dir(date), Photos::isReadable);
    }

    /** 사진 사본을 해당 날짜에 보관한다. 같은 사진이 이미 있으면 false. */
    public boolean addPhoto(LocalDate date, Path source) throws IOException {
        return addPhoto(date, source, false);
    }

    /** @param korean 해외에서 시계를 한국 시각으로 둔 카메라의 사진인지 */
    synchronized boolean addPhoto(LocalDate date, Path source, boolean korean) throws IOException {
        Photos.load(source, 16); // 읽을 수 없는 파일은 보관하지 않는다.
        String name = source.getFileName().toString();
        int dot = name.lastIndexOf('.');
        Path kept = keep(dir(date), source, photos(date), name.substring(0, dot), name.substring(dot));
        if (kept != null && korean) {
            try {
                KoreanClock.add(kept);
            } catch (IOException e) {
                Files.deleteIfExists(kept); // 시각을 잘못 아는 사진을 남기지 않는다.
                deleteIfEmpty(kept.getParent());
                throw e;
            }
        }
        return kept != null;
    }

    public void removePhoto(Path file) throws IOException {
        Files.deleteIfExists(file);
        KoreanClock.remove(file);
        Photos.forget(file);
        deleteIfEmpty(file.getParent());
    }

    public List<Path> videos(LocalDate date) throws IOException {
        return files(dir(date), DiaryStore::isVideo);
    }

    static boolean isVideo(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return VIDEOS.contains(name.substring(name.lastIndexOf('.') + 1));
    }

    /** 다른 곳에서 만든 영상의 사본을 보관한다. 같은 영상이 이미 있으면 false. */
    boolean addVideo(LocalDate date, Path source) throws IOException {
        String name = source.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return keep(dir(date), source, videos(date), name.substring(0, dot), name.substring(dot)) != null;
    }

    /** 새 영상을 저장할, 겹치지 않는 파일 이름. */
    Path newVideo(LocalDate date, String title) {
        String base = title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").strip();
        base = base.substring(0, Math.min(60, base.length())).replaceAll("[. ]+$", "");
        if (base.isEmpty()) base = "경로 영상";
        Path file = dir(date).resolve(base + ".mp4");
        for (int i = 2; Files.exists(file); i++) file = dir(date).resolve(base + " (" + i + ").mp4");
        return file;
    }

    void removeVideo(Path file) throws IOException {
        Files.deleteIfExists(file);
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
            if (Files.exists(diaryForm)) text = read(form).replace("\\n", "\n") + text;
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
