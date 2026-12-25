package com.example.trackingdiary;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 일지와 사진, 영상, 설정을 모두 두는 저장 폴더의 위치. 사용자가 다른 드라이브로 옮길 수 있다.
 * 여러 사람이 쓸 수 있게 TrackingDiary 아래에 닉네임으로 폴더를 나눈다. 닉네임이 없으면 TrackingDiary를 그대로 쓴다.
 */
final class Storage {
    static final String NAME = "TrackingDiary";
    /** 다시 받을 수 있는 지도 조각은 옮기지 않는다. */
    private static final String MAP_CACHE = "map-cache";
    private static final String DAY = "\\d{4}-\\d{2}-\\d{2}";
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

    /** 사람마다의 폴더가 모인 TrackingDiary 폴더. 그런 폴더에 있지 않으면 null. */
    static Path base(Path root) {
        Path folder = root.toAbsolutePath().normalize();
        if (isBase(folder.getParent())) return folder.getParent();
        return isBase(folder) ? folder : null;
    }

    private static boolean isBase(Path folder) {
        return folder != null && folder.getFileName() != null && folder.getFileName().toString().equalsIgnoreCase(NAME);
    }

    /** 닉네임을 폴더 이름으로 쓸 수 있게 고친다. 닉네임이 없으면 빈 글. */
    static String folderName(String nickname) {
        String name = nickname.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("\\s+", " ").strip();
        if (name.codePointCount(0, name.length()) > 50) name = name.substring(0, name.offsetByCodePoints(0, 50));
        name = name.replaceAll("[. ]+$", "");
        if (name.isEmpty()) return nickname.isBlank() ? "" : "_";
        boolean reserved = name.matches("(?i)(con|prn|aux|nul|com\\d|lpt\\d)(\\..*)?") || name.matches(DAY)
                || name.equalsIgnoreCase(MAP_CACHE) || name.equalsIgnoreCase("blog");
        return reserved ? "_" + name : name;
    }

    /** TrackingDiary 아래에 있는 사람마다의 폴더. */
    static List<Path> people(Path base) throws IOException {
        if (!Files.isDirectory(base)) return List.of();
        List<Path> people = new ArrayList<>();
        try (DirectoryStream<Path> folders = Files.newDirectoryStream(base,
                p -> !p.getFileName().toString().matches(DAY) && Files.isDirectory(p))) {
            for (Path folder : folders) if (hasDiary(folder)) people.add(folder);
        }
        people.sort(Comparator.comparing(p -> p.getFileName().toString()));
        return people;
    }

    /**
     * 저장 폴더의 이름을 닉네임에 맞춘다. 같은 드라이브 안에서 이름만 바꾸므로 파일은 복사하지 않는다.
     *
     * @return 앞으로 쓸 저장 폴더. 바꿀 것이 없으면 root
     */
    Path arrange(Path root, String nickname) throws IOException {
        Path folder = root.toAbsolutePath().normalize(), base = base(folder);
        String name = folderName(nickname);
        if (base == null || name.isEmpty() || !Files.isDirectory(folder)) return root;
        Path target = base.resolve(name);
        if (target.equals(folder)) return root;
        boolean whole = folder.equals(base);
        if (whole && !people(base).isEmpty()) {
            throw new IOException("다른 사람의 폴더와 섞여 있어 나눌 수 없습니다: " + base);
        }
        if (!isEmpty(target)) throw new IOException("같은 이름의 폴더가 이미 있습니다: " + target);
        // 도중에 꺼져도 빈 일지로 시작하지 않도록 위치를 먼저 적는다.
        boolean chosen = Files.exists(pointer);
        use(target);
        Path moving = base.resolveSibling(NAME + "-moving-" + System.currentTimeMillis());
        boolean aside = false;
        try {
            if (whole) {
                rename(folder, moving);
                aside = true;
                Files.createDirectory(base);
                rename(moving, target);
            } else {
                Files.deleteIfExists(target);
                rename(folder, target);
            }
            return target;
        } catch (IOException e) {
            if (aside) {
                Files.deleteIfExists(base);
                rename(moving, folder);
            }
            if (chosen) use(folder);
            else Files.deleteIfExists(pointer);
            throw new IOException("폴더 이름을 바꾸지 못했습니다. 탐색기나 다른 프로그램에서 이 폴더를 열어 두었다면 닫아 주세요.\n" + folder, e);
        }
    }

    /** 백신이나 색인 프로그램이 폴더를 잠깐 붙잡고 있을 수 있어 막히면 조금 기다렸다 다시 해 본다. */
    private static void rename(Path from, Path to) throws IOException {
        for (int left = 20; ; left--) {
            try {
                Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (FileSystemException e) {
                if (left == 0) throw e;
                try {
                    Thread.sleep(150);
                } catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** 고른 폴더에서 실제로 쓸 폴더. 일지가 있는 폴더는 그대로 쓰고, 아니면 그 안의 TrackingDiary/닉네임으로 한다. */
    static Path target(Path chosen, String nickname) throws IOException {
        Path folder = chosen.toAbsolutePath().normalize();
        if (hasDiary(folder)) return folder;
        Path base = base(folder) == null ? folder.resolve(NAME) : base(folder);
        if (hasDiary(base)) return base;
        String name = folderName(nickname);
        if (name.isEmpty() && !people(base).isEmpty()) {
            throw new IOException("다른 사람의 일지가 있는 폴더입니다. TrackingDiary 안에서 쓸 사람의 폴더를 골라 주세요.");
        }
        return name.isEmpty() ? base : base.resolve(name);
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
                p -> p.getFileName().toString().matches(DAY) && Files.isDirectory(p))) {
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
            rename(temp, target);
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
