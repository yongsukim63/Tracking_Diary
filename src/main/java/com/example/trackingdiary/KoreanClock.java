package com.example.trackingdiary;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.TreeSet;

/**
 * 해외에서 시계를 한국 시각으로 둔 카메라로 찍은 사진의 목록.
 * 시차를 적지 않는 카메라가 많아, 사진을 올릴 때 고른 것을 기억해 두고 지도와 영상에서 사진의 자리를 찾을 때 쓴다.
 */
final class KoreanClock {
    static final ZoneOffset OFFSET = ZoneOffset.ofHours(9);

    private static Path list;
    private static Set<String> photos = Set.of();

    private KoreanClock() {}

    /** 목록을 적어 둘 파일. 사진은 이 파일이 있는 폴더 아래의 경로로 적으므로 저장 폴더를 옮겨도 된다. */
    static synchronized void remember(Path file) throws IOException {
        list = null; // 읽지 못한 목록을 덮어쓰지 않는다.
        photos = Set.of();
        Set<String> read = Files.exists(file) ? new TreeSet<>(Files.readAllLines(file)) : new TreeSet<>();
        photos = read;
        list = file;
    }

    static synchronized boolean has(Path photo) {
        return !photos.isEmpty() && photos.contains(key(photo));
    }

    static synchronized void add(Path photo) throws IOException {
        if (list == null) throw new IOException("한국 시각 사진 목록(photo-korean-time.txt)을 읽지 못해 적을 수 없습니다.");
        Set<String> next = new TreeSet<>(photos);
        if (next.add(key(photo))) save(next);
    }

    /** 지운 사진과 이름이 같은 사진을 나중에 올려도 잘못 적용되지 않게 뺀다. */
    static synchronized void remove(Path photo) throws IOException {
        if (!has(photo)) return;
        Set<String> next = new TreeSet<>(photos);
        next.remove(key(photo));
        save(next);
    }

    private static void save(Set<String> next) throws IOException {
        Files.write(list, next);
        photos = next;
    }

    private static String key(Path photo) {
        Path root = list.toAbsolutePath().normalize().getParent(), file = photo.toAbsolutePath().normalize();
        return (file.startsWith(root) ? root.relativize(file) : file).toString().replace('\\', '/');
    }
}
