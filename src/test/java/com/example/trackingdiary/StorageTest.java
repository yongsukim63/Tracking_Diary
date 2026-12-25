package com.example.trackingdiary;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StorageTest {
    @TempDir
    Path temp;

    private Path diary(String name) throws IOException {
        Path root = temp.resolve(name);
        new DiaryStore(root).writeText(LocalDate.of(2026, 5, 3), null, "북한산");
        Files.write(root.resolve("2026-05-03/정상.jpg"), new byte[]{1, 2, 3});
        Files.createDirectories(root.resolve("map-cache/a"));
        Files.write(root.resolve("map-cache/a/1.png"), new byte[50]);
        return root;
    }

    @Test
    void copiesEverythingButMapsAndKeepsTheOriginal() throws IOException {
        Path from = diary("old"), to = temp.resolve("drive/TrackingDiary");
        Storage.copy(from, to);
        assertEquals("북한산", new DiaryStore(to).readText(LocalDate.of(2026, 5, 3)));
        assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(to.resolve("2026-05-03/정상.jpg")));
        assertFalse(Files.exists(to.resolve("map-cache")));
        assertEquals("북한산", new DiaryStore(from).readText(LocalDate.of(2026, 5, 3)));
        try (Stream<Path> files = Files.list(temp.resolve("drive"))) {
            assertEquals(List.of(to), files.toList()); // 임시 폴더가 남지 않는다.
        }
    }

    @Test
    void refusesNestedAndUsedFolders() throws IOException {
        Path from = diary("old");
        assertThrows(IOException.class, () -> Storage.copy(from, from.resolve("in")));
        assertThrows(IOException.class, () -> Storage.copy(from, temp));
        Path used = Files.createDirectories(temp.resolve("used"));
        Files.writeString(used.resolve("a.txt"), "남의 파일");
        assertThrows(IOException.class, () -> Storage.copy(from, used));
        assertEquals("남의 파일", Files.readString(used.resolve("a.txt")));
    }

    @Test
    void picksASeparateFolderUnlessItIsEmptyOrADiary() throws IOException {
        Path photos = Files.createDirectories(temp.resolve("사진"));
        Files.createDirectories(photos.resolve("2024-05-01")); // 날짜 이름의 사진 폴더는 일지가 아니다.
        assertEquals(photos.resolve("TrackingDiary"), Storage.target(photos));
        assertEquals(temp.getRoot().resolve("TrackingDiary"), Storage.target(temp.getRoot()));
        Path empty = Files.createDirectories(temp.resolve("빈 폴더"));
        assertEquals(empty, Storage.target(empty));
        Path diary = diary("old");
        assertEquals(diary, Storage.target(diary));
    }

    @Test
    void remembersTheFolderAndNoticesWhenItIsGone() throws IOException {
        Storage storage = new Storage(temp);
        assertEquals(temp.resolve("TrackingDiary"), storage.root());
        assertTrue(storage.isAvailable(storage.root()));
        Path drive = Files.createDirectories(temp.resolve("외장 드라이브"));
        storage.use(drive);
        assertEquals(drive, new Storage(temp).root());
        assertTrue(storage.isAvailable(storage.root()));
        Files.delete(drive);
        assertFalse(storage.isAvailable(storage.root()));
    }
}
