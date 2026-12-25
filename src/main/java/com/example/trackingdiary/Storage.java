package com.example.trackingdiary;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** 일지와 사진, 영상, 설정을 모두 두는 저장 폴더의 위치. 사용자가 다른 드라이브로 옮길 수 있다. */
final class Storage {
    static final String NAME = "TrackingDiary";
    /** 다시 받을 수 있는 지도 조각은 옮기지 않는다. */
    private static final String MAP_CACHE = "map-cache";
    private static final List<String> MARKERS =
            List.of("shoes.txt", "profile.txt", "map.properties", "folders.properties");

    private final Path standard;
    private final Path pointer;

    /** 정한 위치는 저장 폴더가 아니라 사용자 홈에 적는다. */
    Storage(Path userHome) {
        standard = userHome.resolve(NAME);
        pointer = userHome.resolve(".trackingdiary-folder");
    }

    /** 정해 둔 저장 폴더. 정한 적이 없으면 기본 폴더이고, 적어 둔 위치를 읽지 못하면 null. */
    Path root() {
        try {
            return Path.of(Files.readString(pointer).strip());
        } catch (NoSuchFileException e) {
            return standard;
        } catch (IOException | InvalidPathException e) {
            return null;
        }
    }

    /** 지금 쓸 수 있는지. 기본 폴더는 처음 실행할 때 없어도 된다. */
    boolean isAvailable(Path root) {
        return root != null && (Files.isDirectory(root) || !Files.exists(pointer) && root.equals(standard));
    }

    void use(Path root) throws IOException {
        Path temp = pointer.resolveSibling(pointer.getFileName() + ".tmp");
        Files.writeString(temp, root.toAbsolutePath().normalize().toString());
        Files.move(temp, pointer, StandardCopyOption.REPLACE_EXISTING);
    }

    /** 고른 폴더에서 실제로 쓸 폴더. 다른 파일과 섞이지 않게 필요하면 그 안에 새 폴더를 둔다. */
    static Path target(Path chosen) throws IOException {
        Path folder = chosen.toAbsolutePath().normalize();
        if (folder.getFileName() == null) return folder.resolve(NAME); // 드라이브 맨 위
        boolean own = folder.getFileName().toString().equalsIgnoreCase(NAME) || isEmpty(folder) || hasDiary(folder);
        return own ? folder : folder.resolve(NAME);
    }

    static boolean isEmpty(Path folder) throws IOException {
        if (!Files.exists(folder)) return true;
        try (Stream<Path> files = Files.list(folder)) {
            return files.findAny().isEmpty();
        }
    }

    /** 이 앱이 쓰던 저장 폴더인지. */
    static boolean hasDiary(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return false;
        if (MARKERS.stream().anyMatch(name -> Files.isRegularFile(folder.resolve(name)))) return true;
        try (DirectoryStream<Path> days = Files.newDirectoryStream(folder,
                p -> p.getFileName().toString().matches("\\d{4}-\\d{2}-\\d{2}") && Files.isDirectory(p))) {
            for (Path day : days) {
                if (Files.exists(day.resolve("diary.txt")) || Files.exists(day.resolve("diary.form"))) return true;
                try (Stream<Path> files = Files.list(day)) {
                    if (files.anyMatch(f -> f.getFileName().toString().endsWith(DiaryStore.FORM))) return true;
                }
            }
        }
        return false;
    }

    /** 옮길 파일의 전체 크기(바이트). */
    static long size(Path root) throws IOException {
        long[] total = {0};
        if (Files.isDirectory(root)) walk(root, (file, size) -> total[0] += size);
        return total[0];
    }

    /** 폴더가 들어갈 드라이브의 남은 공간(바이트). */
    static long free(Path folder) throws IOException {
        Path existing = folder;
        while (existing != null && !Files.exists(existing)) existing = existing.getParent();
        if (existing == null) throw new IOException("드라이브를 찾을 수 없습니다: " + folder);
        return Files.getFileStore(existing).getUsableSpace();
    }

    /** 모두 복사해 원본과 비교한다. 도중에 실패하면 to에는 아무것도 남기지 않으며, 원본은 건드리지 않는다. */
    static void copy(Path from, Path to) throws IOException {
        Path source = from.toAbsolutePath().normalize(), target = to.toAbsolutePath().normalize();
        if (target.startsWith(source) || source.startsWith(target)) {
            throw new IOException("지금 저장 폴더의 안이나 바깥 폴더로는 옮길 수 없습니다.");
        }
        if (!isEmpty(target)) throw new IOException("비어 있지 않은 폴더입니다: " + target);
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempDirectory(target.getParent(), NAME + "-copy-");
        try {
            if (Files.isDirectory(source)) {
                walk(source, (file, size) -> {
                    Path copy = temp.resolve(source.relativize(file));
                    try {
                        Files.createDirectories(copy.getParent());
                        Files.copy(file, copy, StandardCopyOption.COPY_ATTRIBUTES);
                    } catch (IOException e) {
                        throw new IOException("복사하지 못한 파일: " + file, e);
                    }
                    if (Files.mismatch(file, copy) != -1) throw new IOException("복사한 내용이 원본과 다릅니다: " + file);
                });
            }
            Files.deleteIfExists(target); // 비어 있는 폴더만 지워진다.
            Files.move(temp, target);
        } catch (IOException | RuntimeException e) {
            discard(temp);
            throw e;
        }
    }

    private interface Visit {
        void file(Path file, long size) throws IOException;
    }

    private static void walk(Path root, Visit visit) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                return dir.equals(root.resolve(MAP_CACHE)) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                visit.file(file, attributes.size());
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** 복사하다 만 임시 폴더를 지운다. */
    private static void discard(Path temp) {
        try (Stream<Path> files = Files.walk(temp)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
        } catch (IOException e) {
            // 남아도 일지에는 영향이 없다.
        }
    }
}
