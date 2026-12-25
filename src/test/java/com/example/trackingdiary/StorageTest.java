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
    void picksTheNicknameFolder() throws IOException {
        Path photos = Files.createDirectories(temp.resolve("사진/2024-05-01")).getParent(); // 날짜 이름의 사진 폴더는 일지가 아니다.
        assertEquals(photos.resolve("TrackingDiary/생마"), Storage.target(photos, "생마"));
        assertEquals(photos.resolve("TrackingDiary"), Storage.target(photos, ""));
        assertEquals(temp.getRoot().resolve("TrackingDiary/생마"), Storage.target(temp.getRoot(), "생마"));
        Path other = diary("TrackingDiary/친구");
        assertEquals(other, Storage.target(other, "생마"));
        assertEquals(temp.resolve("TrackingDiary/생마"), Storage.target(temp, "생마"));
        assertEquals(temp.resolve("TrackingDiary/생마"), Storage.target(temp.resolve("TrackingDiary"), "생마"));
        assertThrows(IOException.class, () -> Storage.target(temp, ""));
    }

    @Test
    void makesSafeFolderNames() {
        assertEquals("", Storage.folderName("  "));
        assertEquals("a_b_c", Storage.folderName("a/b\\c."));
        assertEquals("_", Storage.folderName("..."));
        assertEquals("_CON", Storage.folderName("CON"));
        assertEquals("_2026-05-03", Storage.folderName("2026-05-03"));
    }

    @Test
    void movesTheOldFolderIntoTheNicknameAndFollowsChanges() throws IOException {
        Storage storage = new Storage(temp);
        Path old = diary("TrackingDiary");
        assertEquals(old, storage.arrange(old, ""));
        Path mine = storage.arrange(old, "생마");
        assertEquals(temp.resolve("TrackingDiary/생마"), mine);
        assertEquals(mine, storage.root());
        assertEquals("북한산", new DiaryStore(mine).readText(LocalDate.of(2026, 5, 3)));
        assertEquals(mine, storage.arrange(mine, "생마"));
        Path friend = diary("TrackingDiary/친구");
        assertEquals(List.of(mine, friend), Storage.people(old));
        assertThrows(IOException.class, () -> storage.arrange(mine, "친구"));
        assertEquals(mine, storage.root());
        Path renamed = storage.arrange(mine, "산사람");
        assertEquals("북한산", new DiaryStore(renamed).readText(LocalDate.of(2026, 5, 3)));
        assertEquals(List.of(renamed, friend), Storage.people(old));
        try (Stream<Path> files = Files.list(temp)) {
            assertTrue(files.noneMatch(f -> f.getFileName().toString().contains("moving")));
        }
    }

    @Test
    void putsTheOldFolderBackWhenItCannotMove() throws IOException {
        Storage storage = new Storage(temp);
        Path old = diary("TrackingDiary");
        try (java.io.RandomAccessFile open = new java.io.RandomAccessFile(old.resolve("2026-05-03/정상.jpg").toFile(), "r")) {
            // Windows에서는 안의 파일이 열려 있으면 폴더 이름을 바꿀 수 없다.
            if (System.getProperty("os.name").startsWith("Windows")) {
                assertThrows(IOException.class, () -> storage.arrange(old, "생마"));
                assertEquals(old, storage.root());
                assertEquals("북한산", new DiaryStore(old).readText(LocalDate.of(2026, 5, 3)));
            }
        }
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
