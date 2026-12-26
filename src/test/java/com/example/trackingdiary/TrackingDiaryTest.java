package com.example.trackingdiary;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TrackingDiaryTest {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @TempDir Path temp;

    private Path gpx(String body) throws IOException {
        return Files.writeString(temp.resolve("sample.gpx"),
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?><gpx xmlns=\"http://www.topografix.com/GPX/1/1\">" + body + "</gpx>");
    }

    private static String pt(double lat, String ele, String time) {
        return "<trkpt lat=\"" + lat + "\" lon=\"127\"><ele>" + ele + "</ele><time>" + time
                + "</time><extensions><x><time>bad</time><ele>9999</ele></x></extensions></trkpt>";
    }

    @Test
    void analyzesDistanceTimeAndElevation() throws IOException {
        TrackSummary t = GpxAnalyzer.analyze(gpx("<metadata><name>meta</name></metadata><trk><name>뒷산</name><trkseg>"
                + pt(37.00, "100", "2026-05-02T23:00:00Z")
                + pt(37.01, "102", "2026-05-02T23:20:00Z")   // 5m 미만 변화는 무시
                + pt(37.01, "102", "2026-05-02T23:50:00Z")   // 30분 휴식
                + pt(37.02, "300", "2026-05-03T00:10:00Z")
                + "</trkseg></trk>"));
        assertEquals("뒷산", t.name());
        assertEquals(2224, t.distanceM(), 2);
        assertEquals(Duration.ofMinutes(70), t.elapsed());
        assertEquals(Duration.ofMinutes(40), t.moving());
        assertEquals(200, t.ascentM(), 0.01);
        assertEquals(0, t.descentM(), 0.01);
        assertEquals(300, t.maxEle());
        assertEquals(Activity.HIKING, t.activity());
        // UTC로는 5월 2일이지만 한국 시각으로는 5월 3일이다.
        assertEquals(LocalDate.of(2026, 5, 3), t.start().atZone(SEOUL).toLocalDate());
    }

    @Test
    void doesNotCountGapBetweenSegments() throws IOException {
        TrackSummary t = GpxAnalyzer.analyze(gpx("<trk><trkseg>" + pt(37, "1", "") + pt(37.01, "1", "")
                + "</trkseg><trkseg>" + pt(38, "1", "") + pt(38.01, "1", "") + "</trkseg></trk>"));
        assertEquals(2224, t.distanceM(), 2);
        assertFalse(t.hasTime());
        assertEquals("sample", t.name());
    }

    @Test
    void readsRouteWithoutTimeOrElevation() throws IOException {
        TrackSummary t = GpxAnalyzer.analyze(gpx("<rte><name>계획</name><rtept lat=\"37\" lon=\"127\"/><rtept lat=\"37.01\" lon=\"127\"/></rte>"));
        assertEquals("""
                ▶ 산 행 일 : 2026.11.20.(금)
                ▶ 산행시간 :\s
                ▶ 산 행 자(존칭생략) :\s
                ▶ 산 행 지 : 계획
                ▶ 거 리 : 약 1.1 km (GPS 오차포함)
                ▶ 신 발 :\s
                ▶ 발 자 취 :\s
                ▶ 후 기
                """, DiaryWriter.draft(t, LocalDate.of(2026, 11, 20), SEOUL));
    }

    private static String wpt(double lat, String name, String time) {
        return "<wpt lat=\"" + lat + "\" lon=\"127\"><time>" + time + "</time><name>" + name + "</name></wpt>";
    }

    @Test
    void writesHikingLogWithWaypointsInPassingOrder() throws IOException {
        // 종점 -> 고개 -> 종점 왕복. 웨이포인트는 뒤섞여 있고, 먼 곳은 빠져야 한다.
        TrackSummary t = GpxAnalyzer.analyze(gpx(wpt(37.0, "주차장(29번도로)", "2026-11-20T06:25:10Z")
                + wpt(37.05, "공덕고개", "") + wpt(37.0, "광성3리종점", "2026-11-20T00:37:50Z") + wpt(38, "먼 곳", "")
                + "<trk><name>봉수지맥1구간</name><trkseg>"
                + pt(37.00, "100", "2026-11-20T00:37:50Z")
                + pt(37.05, "370", "2026-11-20T03:00:00Z")
                + pt(37.00, "100", "2026-11-20T06:25:10Z") + "</trkseg></trk>"));
        String draft = DiaryWriter.draft(t, LocalDate.of(2026, 11, 20), SEOUL);
        assertEquals("""
                ▶ 산 행 일 : 2026.11.20.(금)
                ▶ 산행시간 : 09:37~15:25(5시간 48분)
                ▶ 산 행 자(존칭생략) :\s
                ▶ 산 행 지 : 봉수지맥1구간(광성3리종점~주차장)
                ▶ 거 리 : 약 11.1 km (GPS 오차포함)
                ▶ 최고고도 : 370m
                ▶ 최소고도 : 100m
                ▶ 오르내림 : +270m -270m
                ▶ 신 발 :\s
                ▶ 발 자 취 : 광성3리종점 ~ 공덕고개 ~ 주차장(29번도로)
                ▶ 후 기
                """, draft);
        assertEquals("봉수지맥1구간(광성3리종점~주차장)", new DayRecord(draft, List.of(), List.of()).headline());
    }

    @Test
    void rejectsInvalidFiles() throws IOException {
        assertThrows(IOException.class, () -> GpxAnalyzer.analyze(gpx("")));
        assertThrows(IOException.class, () -> GpxAnalyzer.analyze(Files.writeString(temp.resolve("a.gpx"), "hello")));
        assertThrows(IOException.class, () -> GpxAnalyzer.analyze(Files.writeString(temp.resolve("b.gpx"), "<html/>")));
    }

    @Test
    void storesTextAndTracksByDate() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2026, 5, 3);
        store.writeText(day, "일기");
        assertEquals("일기", store.readText(day));

        Path file = gpx("<trk><trkseg>" + pt(37, "1", "") + "</trkseg></trk>");
        TrackSummary t = GpxAnalyzer.analyze(file);
        assertNotNull(store.addTrack(day, file, t));
        assertNull(store.addTrack(day, file, t), "같은 파일은 한 번만");
        gpx("<trk><trkseg>" + pt(38, "1", "") + "</trkseg></trk>");
        assertNotNull(store.addTrack(day, file, t), "이름이 같아도 내용이 다르면 보관");
        assertEquals(2, store.tracks(day).size());

        for (DiaryStore.Track track : store.tracks(day)) store.removeTrack(track.file());
        assertEquals("일기", store.readText(day));
        store.writeText(day, " ");
        assertFalse(Files.exists(store.root().resolve("2026-05-03")));
    }

    @Test
    void keepsSeparateDiaryForEachTrack() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2026, 5, 3);
        Path file = gpx("<trk><name>오후</name><trkseg>" + pt(37, "1", "2026-05-03T05:00:00Z") + "</trkseg></trk>");
        store.writeText(day, "먼저 쓴 글");
        Path afternoon = store.addTrack(day, file, GpxAnalyzer.analyze(file));
        assertEquals("먼저 쓴 글", store.readText(day, afternoon), "경로가 하나면 있던 글이 그 일지가 된다");
        assertEquals("", store.readText(day));

        file = gpx("<trk><name>오전</name><trkseg>" + pt(38, "1", "2026-05-03T00:00:00Z") + "</trkseg></trk>");
        Path morning = store.addTrack(day, file, GpxAnalyzer.analyze(file));
        assertEquals("먼저 쓴 글", store.readText(day, afternoon));
        assertEquals("", store.readText(day, morning));
        store.writeText(day, morning, "오전 글");
        assertEquals(List.of("오전 글", "먼저 쓴 글"), store.tracks(day).stream().map(DiaryStore.Track::text).toList(),
                "출발한 순서");
        assertEquals(DiaryStore.Track.fileName(morning) + " 외 1개", new DayRecord("", store.tracks(day), List.of()).headline(), "GPX가 있으면 파일 이름");

        store.writeText(day, afternoon, "");
        store.removeTrack(morning);
        assertEquals("오전 글", store.readText(day), "경로를 지워도 글은 남는다");
        assertEquals("", store.readText(day, afternoon), "지운 경로의 글이 다른 일지로 가지 않는다");
    }

    @Test
    void storesPlacesForDiaryWithoutTrack() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2026, 5, 3);
        List<TrackPath.Place> places = List.of(new TrackPath.Place("백운대", 37.658611, 126.977778),
                new TrackPath.Place("우이동 입구", -12.5, -70.25));
        store.writePlaces(day, places);
        assertEquals(places, store.places(day));
        assertEquals("백운대", new DayRecord("", List.of(), List.of(), places, null).headline());
        assertTrue(DiaryWriter.template(day, places, null).contains("▶ 산 행 지 : 백운대\n"));
        assertTrue(DiaryWriter.template(day, places, null).contains("▶ 발 자 취 : 백운대 ~ 우이동 입구\n"));

        store.writeText(day, "GPX 없는 글");
        Path file = gpx("<trk><trkseg>" + pt(37, "1", "") + "</trkseg></trk>");
        Path track = store.addTrack(day, file, GpxAnalyzer.analyze(file));
        assertEquals("GPX 없는 글", store.readText(day), "위치를 찍은 일기는 나중에 넣은 GPX와 섞이지 않는다");
        assertEquals("", store.readText(day, track));

        store.removeTrack(track);
        store.writeText(day, "");
        store.writePlaces(day, List.of());
        assertFalse(Files.exists(store.root().resolve("2026-05-03")));
    }

    @Test
    void derivesClubAndNoticeLikeSpreadsheet() {
        String[][] rows = {{"청계산 일출산행", "개인", "비공지", "비공지"},
                {"행산 공지 해외 킬리만자로 마차메루트 1일차", "행산", "공지", "해외원정"},
                {"(행산) 공지 해외 킬리만자로 마차메루트 2일차", "(행산)", "공지", "해외원정"},
                {"천지 야등 관악산", "천지", "비공지", "야등"}};
        for (String[] row : rows) {
            DiaryForm form = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, row[0]);
            assertEquals(List.of(row[1], row[2], row[3]), List.of(form.shown(DiaryForm.Field.CLUB),
                    form.shown(DiaryForm.Field.NOTICE), form.shown(DiaryForm.Field.NOTICE_KIND)), row[0]);
            assertEquals(form, form.with(DiaryForm.Field.CLUB, row[1]).withoutDerived());
        }
        DiaryForm edited = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "행산 공지 도구야").with(DiaryForm.Field.NOTICE_KIND, "야등");
        assertEquals("야등", edited.withoutDerived().shown(DiaryForm.Field.NOTICE_KIND), "직접 고친 값은 남는다");
    }

    @Test
    void movesFormValuesIntoDiaryText() {
        DiaryForm form = DiaryForm.EMPTY.with(DiaryForm.Field.START, "0536").with(DiaryForm.Field.END, "10:27:30")
                .with(DiaryForm.Field.DISTANCE, "8.89").with(DiaryForm.Field.SHOES, "잠발란 $1")
                .with(DiaryForm.Field.WEIGHT, "70kg");
        assertTrue(form.invalid(DiaryForm.Field.WEIGHT));
        assertEquals(form, DiaryForm.read(form.write()));
        String text = DiaryWriter.syncAll(DiaryWriter.template(LocalDate.of(2024, 1, 1), List.of(), null), form);
        assertTrue(text.contains("▶ 산행시간 : 05:36~10:27(4시간 51분)\n"));
        assertTrue(text.contains("▶ 거 리 : 약 8.89 km\n"));
        assertTrue(text.contains("▶ 신 발 : 잠발란 $1\n"));
        assertEquals("양식 없는 글", DiaryWriter.syncAll("양식 없는 글", form));
        DiaryForm night = form.with(DiaryForm.Field.START, "22:00").with(DiaryForm.Field.END, "3:00");
        assertTrue(DiaryWriter.sync(text, night, DiaryForm.Field.END).contains("22:00~03:00(5시간)"));
        assertEquals(text, DiaryWriter.sync(text, form.with(DiaryForm.Field.END, "10:"), DiaryForm.Field.END), "적는 중인 시각");
        assertEquals("8.89", form.fill(DiaryForm.EMPTY.with(DiaryForm.Field.DISTANCE, "9.5")).get(DiaryForm.Field.DISTANCE));
    }

    @Test
    void keepsFormWithItsDiary() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2026, 5, 3);
        DiaryForm first = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "먼저 적음").with(DiaryForm.Field.SHOES, "아쿠")
                .with(DiaryForm.Field.DISTANCE, "8.5");
        store.writeForm(day, null, first);
        assertEquals(8500, new DayRecord("", List.of(), List.of(), List.of(), null, first).distanceM(), 0.01);
        Path file = gpx("<trk><trkseg>" + pt(37, "1", "") + "</trkseg></trk>");
        Path a = store.addTrack(day, file, GpxAnalyzer.analyze(file));
        assertEquals(first, store.readForm(day, a), "글 없이 칸만 적은 일기도 첫 GPX의 일지가 된다");
        assertEquals(DiaryForm.EMPTY, store.readForm(day, null));
        gpx("<trk><trkseg>" + pt(38, "1", "") + "</trkseg></trk>");
        Path b = store.addTrack(day, file, GpxAnalyzer.analyze(file));
        store.writeForm(day, b, first.with(DiaryForm.Field.DISTANCE, "1.5"));
        assertEquals(first, store.readForm(day, a));
        assertEquals("도구야_2026-11-11", DiaryStore.Track.fileName(Path.of("도구야_2026-11-11.GPX")));

        ShoeStore shoes = new ShoeStore(store.root());
        List<ShoeStore.Shoe> list = List.of(new ShoeStore.Shoe("아쿠", "2024-01-01", true, "창갈이"),
                new ShoeStore.Shoe("잠발란", "", false, ""));
        shoes.save(list);
        assertEquals(list, shoes.load());
        assertEquals(new ShoeStore.Usage(10, 2), shoes.usage().get("아쿠"));

        store.removeTrack(b);
        store.removeTrack(a);
        assertEquals("1.5", store.readForm(day, null).get(DiaryForm.Field.DISTANCE));
        assertTrue(store.readText(day).contains("거리(km): 8.5"), "칸이 겹치면 글로 남긴다");
    }

    @Test
    void putsTrackIntoJournalAndMovesItToTheTrackDate() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate wrong = LocalDate.of(2024, 5, 1), right = LocalDate.of(2024, 5, 3);
        DiaryForm mine = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "북한산");
        DiaryForm other = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "원래 있던 일지");
        store.addJournal(wrong, "내 글", mine);
        store.addJournal(right, "남의 글", other);
        store.writePlaces(wrong, List.of(new TrackPath.Place("하루재", 37.66, 127)));
        Path gpx = gpx("<trk><trkseg>" + pt(37, "1", "") + "</trkseg></trk>");

        Path file = store.attachTrack(wrong, null, right, gpx, GpxAnalyzer.analyze(gpx));
        assertEquals("내 글", store.readText(right, file));
        assertEquals(mine, store.readForm(right, file));
        assertEquals("남의 글", store.readText(right), "옮긴 날짜에 있던 일지는 그대로다");
        assertEquals(other, store.readForm(right, null));
        assertEquals("하루재", store.places(right).get(0).name());
        assertEquals(List.of(right), store.dates(), "비운 날짜는 남지 않는다");

        assertNull(store.attachTrack(right, null, right, gpx, GpxAnalyzer.analyze(gpx)), "이미 있는 GPX는 넣지 않는다");
        assertEquals("남의 글", store.readText(right));

        Path moved = store.attachTrack(right, file, wrong, file, GpxAnalyzer.analyze(file));
        assertEquals("내 글", store.readText(wrong, moved));
        assertEquals(List.of(), store.trackFiles(right));
        store.addJournal(wrong, "둘째", other);
        store.addJournal(wrong, "셋째", mine);
        Path note = store.notes(wrong).get(0);
        gpx("<trk><trkseg>" + pt(38, "1", "") + "</trkseg></trk>");
        Path second = store.attachTrack(wrong, note, wrong, gpx, GpxAnalyzer.analyze(gpx));
        assertEquals("셋째", store.readText(wrong, second));
        assertEquals("둘째", store.readText(wrong));
        assertEquals("내 글", store.readText(wrong, moved));
        assertEquals(List.of(), store.notes(wrong));
        assertEquals("▶ 산 행 일 : 2024.05.03.(금)\n끝", DiaryWriter.withDate("▶ 산 행 일 : 2024.5.1.\n끝", right));
    }

    @Test
    void savesNicknameAndAvatar() throws IOException {
        assertEquals(new Me("", null), Me.load(temp));
        Path photo = temp.resolve("face.png");
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(400, 300, 1), "png", photo.toFile());
        new Me(" 산  사람 ", Me.crop(photo)).save(temp);
        Me me = Me.load(temp);
        assertEquals("산 사람", me.name());
        assertEquals(256, me.avatar().getWidth());
        new Me("산 사람", null).save(temp);
        assertNull(Me.load(temp).avatar());
    }

    @Test
    void encodesVideoColors() {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(16, 16, 1);
        for (int[] c : new int[][] {{0xFFFFFF, 235, 128, 128}, {0, 16, 128, 128}, {0xFF0000, 63, 102, 240}}) {
            for (int i = 0; i < 256; i++) image.setRGB(i % 16, i / 16, c[0]);
            var picture = VideoFile.convert(image);
            for (int plane = 0; plane < 3; plane++) assertEquals(c[plane + 1], picture.getPlaneData(plane)[0] + 128, 1);
        }
    }

    @Test
    void preparesBlogPost() throws IOException {
        LocalDate day = LocalDate.of(2024, 5, 1);
        DiaryForm form = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "북한산 종주").with(DiaryForm.Field.DISTANCE, "8.5")
                .with(DiaryForm.Field.START, "07:00").with(DiaryForm.Field.END, "09:30:20").with(DiaryForm.Field.WEIGHT, "70")
                .with(DiaryForm.Field.HEART, "120");
        Path folder = temp.resolve("blog"), photo = temp.resolve("a.png"), broken = temp.resolve("b.jpg");
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("009.jpg"), "앞서 만든 그림");
        Files.writeString(folder.resolve("메모.txt"), "내 파일");
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(40, 20, 1), "png", photo.toFile());
        Files.writeString(broken, "사진 아님");
        Path track = gpx("<trk><trkseg>" + pt(37, "1", "") + pt(37.01, "2", "") + "</trkseg></trk>");

        BlogPost post = BlogPost.make(day, form, "좋았다.", GpxAnalyzer.analyze(track), List.of(photo, broken), folder);
        assertEquals("북한산 종주", post.title());
        assertEquals("▶ 날 짜 : 2024년 5월 1일 수요일\n▶ 시 간 : 07:00~09:30(2시간 30분)\n▶ 거 리 : 8.5 km\n\n좋았다.", post.body());
        assertEquals(2, post.images());
        assertEquals(List.of("b.jpg"), post.skipped());
        assertTrue(Files.exists(folder.resolve("000 경로.png")) && Files.exists(folder.resolve("001.jpg")));
        assertTrue(Files.notExists(folder.resolve("009.jpg")) && Files.exists(folder.resolve("메모.txt")));
        assertEquals("▶ 산 행 일 : 2024.5.1.\n끝", BlogPost.body(day, form, "▶ 산 행 일 : 2024.5.1.\n끝\n"), "산행기는 그대로 옮긴다");
        assertEquals("2024년 5월 1일 수요일", BlogPost.title(day, DiaryForm.EMPTY, ""));
    }

    @Test
    void undoesImport() throws IOException {
        DiaryStore from = new DiaryStore(temp.resolve("from")), store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2024, 5, 1);
        DiaryForm a = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "가").with(DiaryForm.Field.SHOES, "K2");
        DiaryForm b = a.with(DiaryForm.Field.NAME, "나").with(DiaryForm.Field.SHOES, "로바");
        DiaryForm c = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "다");
        from.addJournal(day, "긴 글".repeat(10_000), a);
        from.addJournal(day, "", b);
        from.addJournal(day.plusDays(1), "새 글", c);
        from.addJournal(day.plusDays(2), "고칠 글", c);
        Path excel = temp.resolve("in.xlsx");
        ExcelDiary.write(from, d -> true, excel);
        store.addJournal(day.plusDays(1), "내 글", c);
        store.addJournal(day.plusDays(3), "내가 쓴 일지", c);

        ExcelDiary.apply(store, ExcelDiary.plan(store, excel), true);
        assertEquals("새 글", store.readText(day.plusDays(1)));
        ShoeStore shoes = new ShoeStore(store.root());
        assertEquals(2, shoes.load().size());
        shoes.merge(List.of("K2", "로바"), "K2");
        store.writeText(day.plusDays(2), "고친 글");
        Path file = ImportLog.latest(store.root());
        ImportLog log = ImportLog.load(file);
        ImportLog.Undo undo = log.check(store);
        assertEquals(2, undo.removed());
        assertEquals(3, undo.entries().size());
        assertEquals(1, undo.kept());
        log.undo(store, undo);
        assertEquals(List.of(day.plusDays(1), day.plusDays(2), day.plusDays(3)), store.dates());
        assertEquals("내 글", store.readText(day.plusDays(1)), "바꾼 일지는 되돌린다");
        assertEquals("고친 글", store.readText(day.plusDays(2)), "고친 일지는 남긴다");
        assertEquals(List.of(), shoes.load(), "가져오며 넣은 신발도 뺀다");

        // 기록이 없으면 엑셀과 똑같은 일지만 찾는다.
        ExcelDiary.apply(store, ExcelDiary.plan(store, excel), false);
        store.writeForm(day, store.notes(day).get(0), b.with(DiaryForm.Field.SHOES, "K2").with(DiaryForm.Field.HEART, "120"));
        assertEquals(1, ExcelDiary.plan(store, excel).copies().size());
    }

    @Test
    void mergesShoes() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        ShoeStore shoes = new ShoeStore(store.root());
        LocalDate day = LocalDate.of(2024, 5, 1);
        DiaryForm form = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "북한산").with(DiaryForm.Field.DISTANCE, "5");
        store.addJournal(day, "▶ 신 발 : 레져타임 RT2\n▶ 후 기", form.with(DiaryForm.Field.SHOES, "레져타임 RT2"));
        store.addJournal(day, "▶ 신 발 : 레져타임 RT2 (새 끈)", form.with(DiaryForm.Field.NAME, "관악산").with(DiaryForm.Field.SHOES, "레져타임 RT2"));
        store.addJournal(day.plusDays(1), "", form.with(DiaryForm.Field.SHOES, "레저타임 RT2"));
        store.addJournal(day.plusDays(2), "", form.with(DiaryForm.Field.SHOES, "K2"));
        Path old = temp.resolve("old.xlsx");
        ExcelDiary.write(store, d -> true, old);
        ShoeStore.Shoe k2 = new ShoeStore.Shoe("K2", "", true, "");
        shoes.save(List.of(new ShoeStore.Shoe("레져타임 RT2", "2024-01-01", true, "밑창"), k2,
                new ShoeStore.Shoe("레저타임 RT2", "", false, "")));

        assertEquals(2, shoes.merge(List.of("레져타임 RT2", "레저타임 RT2"), "레저타임 RT2"));
        assertEquals(new ShoeStore.Usage(15, 3), shoes.usage().get("레저타임 RT2"));
        assertEquals(Set.of("레저타임 RT2", "K2"), shoes.usage().keySet());
        assertEquals(List.of(k2, new ShoeStore.Shoe("레저타임 RT2", "2024-01-01", true, "밑창")), shoes.load());
        assertEquals("▶ 신 발 : 레저타임 RT2\n▶ 후 기", store.readText(day));
        assertEquals("▶ 신 발 : 레져타임 RT2 (새 끈)", store.noteTracks(day).get(0).text(), "덧붙인 말이 있는 줄은 그대로 둔다");

        assertEquals("▶ 신 발 : \u200B나 \n끝", ShoeStore.rename("▶ 신 발 : \u200B가 \n끝", "가", "나"));
        ExcelDiary.Plan again = ExcelDiary.plan(store, old);
        assertEquals(4, again.same(), "예전 이름이 적힌 엑셀을 다시 가져와도 나뉘지 않는다");
        shoes.merge(List.of("레저타임 RT2", "K2"), "K2");
        assertEquals(Map.of("레져타임 RT2", "K2", "레저타임 RT2", "K2"), shoes.merged());
        shoes.forgetMerged("레져타임 RT2");
        assertEquals(Map.of("레저타임 RT2", "K2"), shoes.merged());
    }

    @Test
    void readsFormSavedWithOldLabel() {
        assertEquals("북한산", DiaryForm.read("훈련명: 북한산\n").get(DiaryForm.Field.NAME));
        assertTrue(DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "북한산").write().startsWith("운동명: "));
        assertEquals("야등", DiaryForm.read("공지내용: 야등\n").get(DiaryForm.Field.NOTICE_KIND));
    }

    @Test
    void readsTerrainHeights() {
        assertEquals(836.5, Terrain.height((32768 + 836) / 256 << 16 | (32768 + 836) % 256 << 8 | 128), 0.001);
        assertEquals(0, Terrain.height(0), "바다 밑은 0으로 본다");
        float[] land = new float[49];
        java.util.Arrays.fill(land, 100);
        land[24] = 900;
        land[16] = 250;
        Terrain.flatten(land, 7);
        assertEquals(100, land[24], "바늘처럼 솟은 오류는 낮춘다");
        assertEquals(250, land[16], "봉우리는 그대로 둔다");
    }

    @Test
    void placesCameraOverTarget() {
        Terrain.Camera camera = new Terrain.Camera(100, 200, 50, Math.PI / 2, 1000, 400, 900, 400); // 동쪽을 본다.
        double depth = camera.depth(100, 200);
        assertEquals(1000, depth, 1e-6);
        assertEquals(400, camera.row(50, depth), 1e-6);
        assertEquals(0, camera.column(100, 200, depth), 1e-6);
        assertTrue(camera.column(100, 300, depth) > 0, "남쪽은 오른쪽에 온다");
        assertTrue(camera.row(150, depth) < 400, "높은 곳은 위에 온다");
    }

    @Test
    void addsVideosFromElsewhere() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2024, 5, 1);
        Path clip = Files.writeString(temp.resolve("구글어스.MOV"), "영상");
        assertTrue(store.addVideo(day, clip));
        assertFalse(store.addVideo(day, clip), "같은 영상은 한 번만 넣는다");
        assertEquals(List.of("구글어스.MOV"), store.videos(day).stream().map(f -> f.getFileName().toString()).toList());
        assertFalse(DiaryStore.isVideo(Path.of("메모.txt")));
    }

    @Test
    void remembersFolders() throws Exception {
        Path root = temp.resolve("store"), photos = Files.createDirectories(temp.resolve("내 사진")), excel = Files.createDirectories(temp.resolve("엑셀"));
        javax.swing.SwingUtilities.invokeAndWait(() -> { // 파일 창은 화면 스레드에서만 만들 수 있다.
            java.io.File home = new FolderChooser(root, "photo").getCurrentDirectory();
            for (Path folder : List.of(photos, excel)) {
                FolderChooser chooser = new FolderChooser(root, folder == photos ? "photo" : "excel");
                chooser.setSelectedFile(folder.resolve("a.jpg").toFile());
                chooser.approveSelection();
            }
            assertEquals(photos.toFile(), new FolderChooser(root, "photo").getCurrentDirectory());
            assertEquals(excel.toFile(), new FolderChooser(root, "excel").getCurrentDirectory());
            assertTrue(photos.toFile().delete());
            assertEquals(home, new FolderChooser(root, "photo").getCurrentDirectory(), "없어진 폴더는 쓰지 않는다");
        });
    }

    @Test
    void keepsRemarkLines() {
        String remark = "무릎 통증\n\nC:\\new 폴더\n공지종류: 야등";
        DiaryForm form = DiaryForm.EMPTY.with(DiaryForm.Field.REMARK, " " + remark.replace("\n", "\r\n") + "\n ");
        assertEquals(remark, form.get(DiaryForm.Field.REMARK));
        assertEquals(1, form.write().lines().count());
        assertEquals(form, DiaryForm.read(form.write()));
    }

    @Test
    void keepsVideosWithDay() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2024, 5, 1);
        store.addJournal(day, "글", DiaryForm.EMPTY);
        Path first = store.newVideo(day, "북한산: 백운대?.");
        assertEquals("북한산 백운대.mp4", first.getFileName().toString());
        Files.writeString(first, "영상");
        assertEquals("북한산 백운대 (2).mp4", store.newVideo(day, "북한산 백운대").getFileName().toString());
        assertEquals("경로 영상.mp4", store.newVideo(day, " / ").getFileName().toString());
        store.writeText(day, "");
        assertEquals(List.of(first), store.videos(day), "글을 비워도 영상은 남는다");
        store.removeVideo(first);
        assertFalse(Files.exists(first.getParent()));
    }

    private static void hike(DiaryStore store, String date, String name, String type, String km, String feature) throws IOException {
        store.addJournal(LocalDate.parse(date), "", DiaryForm.EMPTY.with(DiaryForm.Field.NAME, name).with(DiaryForm.Field.TYPE, type)
                .with(DiaryForm.Field.DISTANCE, km).with(DiaryForm.Field.START, "23:00").with(DiaryForm.Field.END, "01:00:30")
                .with(DiaryForm.Field.ASCENT, type.equals("등산") ? "512" : "").with(DiaryForm.Field.DESCENT, type.equals("등산") ? "498" : "")
                .with(DiaryForm.Field.HIGHEST, type.equals("등산") ? "700" : "").with(DiaryForm.Field.LOWEST, type.equals("등산") ? "-3" : "")
                .with(DiaryForm.Field.FEATURE, feature));
    }

    private static List<String> cells(ExcelFile.Sheet sheet, int row, int from, int to) {
        return java.util.stream.IntStream.range(from, to)
                .mapToObj(c -> sheet.rows().get(row).get(c)).map(c -> c == null ? "" : c.value().replaceAll("\\.0$", "")).toList();
    }

    @Test
    void exportsLogWorkbook() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        hike(store, "2023-12-30", "행산 공지 근교 청계산", "등산", "10", "정기산행");
        hike(store, "2024-01-05", "행산 공지 야등 도구야", "등산", "8", "일반");
        hike(store, "2024-01-06", "출근", "자전거", "20", "일반");
        hike(store, "2024-02-01", "(행산) 공지 해외 후지산", "등산", "6", "일반");
        hike(store, "2024-02-02", "행산 야등 북한산", "등산", "4", "교육산행");
        store.addJournal(LocalDate.of(2024, 2, 3), "운동을 쉰 날", DiaryForm.EMPTY);
        Path file = temp.resolve("log.xlsx");
        assertEquals(4, ExcelLog.since(store, 2024, file).count());
        List<ExcelFile.Sheet> sheets = ExcelFile.read(file).sheets();
        assertEquals(List.of("전체운동일지", "행산산행일지", "행산공지산행"), sheets.stream().map(ExcelFile.Sheet::name).toList());
        ExcelFile.Sheet all = sheets.get(0), club = sheets.get(1), notice = sheets.get(2);
        assertEquals(List.of("전체누적", "", "5", "48"), cells(all, 0, 18, 22));
        assertEquals(List.of("~2023년", "", "1", "10"), cells(all, 1, 18, 22));
        assertEquals(List.of("2024년~", "", "4", "38"), cells(all, 2, 18, 22));
        assertEquals(List.of("2", "45296", "1", "2", "행산", "야등", "행산 공지 야등 도구야", "등산", "8", "120", "2", "0", "4",
                "8", "8", "8", "8", "8", "18", "일반", ""), cells(all, 4, 0, 21));
        assertEquals(List.of("20", "0", "0", "0", "0", "38", "일반", "2", "28", "1", "8", "1", "8", "8", "1", "8", "1", "1", "0", "0"),
                cells(all, 5, 13, 33), "달의 마지막 줄에 그달의 합계를 적는다");
        assertEquals(List.of("상승고도(m)", "하강고도(m)", "최고고도(m)", "최저고도(m)"), cells(all, 3, 41, 45));
        assertEquals(List.of("512", "498", "700", "-3"), cells(all, 4, 41, 45));
        assertEquals(List.of("", "", "", ""), cells(all, 5, 41, 45));
        assertEquals(List.of("특징", "상승고도(m)", "하강고도(m)", "최고고도(m)", "최저고도(m)"), cells(club, 1, 15, 20));
        assertEquals(List.of("512", "498", "700", "-3"), cells(club, 2, 16, 20));
        assertEquals(List.of("512", "498", "700", "-3"), cells(notice, 2, 15, 19));
        assertEquals(8, all.rows().size(), "운동을 적지 않은 하루 일기는 넣지 않는다");

        assertEquals(6, club.rows().size(), "행산 시트에는 그 전의 산행도 넣는다");
        assertEquals(List.of("1", "2", "45290"), cells(club, 2, 0, 3));
        assertEquals(List.of("3", "3", "45323", "0", "2", "(행산)", "해외원정"), cells(club, 4, 0, 7));
        assertEquals("28", club.rows().get(0).get(14).value().replace(".0", ""));
        assertEquals(5, notice.rows().size(), "공지가 아니면 공지종류가 있어도 넣지 않는다");
        assertEquals(List.of("14", "1", "1"), cells(all, 2, 28, 31), "행산공지 거리, 회수, 야등도 공지만 센다. 회수에는 (행산)을 넣지 않는다");
        assertEquals(List.of("3", "45323", "0", "2", "(행산)", "해외원정"), cells(notice, 4, 0, 6));

        assertEquals(2, ExcelLog.month(store, java.time.YearMonth.of(2024, 2), file).count());
        sheets = ExcelFile.read(file).sheets();
        assertEquals(List.of("~2024년 1월", "", "3"), cells(sheets.get(0), 1, 18, 21));
        assertEquals(List.of("4", "45323"), cells(sheets.get(0), 4, 0, 2), "연번은 처음부터 이어 센다");
        assertEquals(List.of("3", "3", "45323"), cells(sheets.get(1), 2, 0, 3));
        assertEquals(0, ExcelLog.month(store, java.time.YearMonth.of(2020, 1), file).count());
        ExcelFile.read(file);
    }

    @Test
    void sumsMonthlyCategories() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        hike(store, "2024-01-05", "행산 공지 야등 도구야", "등산", "8", "일반");
        hike(store, "2024-01-06", "출근", "자전거", "20", "일반");
        hike(store, "2024-01-07", "(행산) 공지 원정 설악산", "등산", "16", "일반");
        hike(store, "2024-02-01", "행산 야등 북한산", "등산", "4", "일반");
        hike(store, "2024-02-02", "아침", "달리기", "5", "일반");
        List<Stats.Entry> entries = Stats.read(store);
        List<String> sums = java.util.Arrays.stream(Stats.Category.values()).map(c -> c.label + Stats.group(c.of(entries),
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 29), Stats.Unit.MONTH).stream().map(m -> (int) m.km()).toList()).toList();
        assertEquals(List.of("전체운동[44, 9]", "전체맨발[24, 9]", "전체산행[24, 4]", "행산전체[24, 4]", "행산공지[24, 0]"), sums);
        List<Stats.Entry> january = Stats.read(store, d -> d.getMonthValue() == 1);
        assertEquals(44, Stats.sum(january).km());
        assertEquals(3, Stats.sum(january).count());
        java.util.Map<Integer, List<Stats.Entry>> years = new java.util.concurrent.ConcurrentHashMap<>();
        MainFrame.MonthMap map = MainFrame.MonthMap.read(store, java.time.YearMonth.of(2024, 3), years);
        assertEquals(List.of(), map.paths(), "궤적이 없어도 그해의 합계는 읽는다");
        assertEquals(entries, map.year());
        assertEquals(java.util.Set.of(2024), years.keySet());
        SumTable table = new SumTable(java.time.YearMonth.of(2024, 1), entries);
        assertEquals("전체맨발 24.0 km 4시간 33.0 km 8시간", java.util.Arrays.stream(table.getComponents())
                .map(c -> ((javax.swing.JLabel) c).getText()).skip(11).limit(5).collect(java.util.stream.Collectors.joining(" ")));
    }

    @Test
    void leavesMotorizedTripsOutOfTotals() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        hike(store, "2024-01-05", "행산 도구야", "등산", "8", "일반");
        hike(store, "2024-01-06", "한강", "전기자전거", "30", "일반");
        hike(store, "2024-01-07", "행산 울릉도 가는 길", "배", "160", "일반");
        hike(store, "2024-01-08", "속초 가는 길", "차량", "200", "일반");
        hike(store, "2024-01-09", "출근", "자전거", "20", "일반");
        assertTrue(DiaryForm.TYPES.containsAll(List.of("전기자전거", "배", "차량")));
        assertTrue(DiaryForm.uncounted(Activity.VEHICLE.label));
        assertEquals(List.of("등산", "자전거"), Stats.read(store).stream().map(Stats.Entry::type).toList());
        Path file = temp.resolve("log.xlsx");
        assertEquals(5, ExcelLog.since(store, 2024, file).count(), "줄은 그대로 남는다");
        List<ExcelFile.Sheet> sheets = ExcelFile.read(file).sheets();
        assertEquals(List.of("2024년~", "", "2", "28"), cells(sheets.get(0), 2, 18, 22));
        assertEquals(List.of("한강", "전기자전거", "30"), cells(sheets.get(0), 5, 6, 9));
        assertEquals(List.of("0", "0", "0", "0", "0", "8"), cells(sheets.get(0), 5, 13, 19));
        assertEquals("8", sheets.get(1).rows().get(0).get(14).value().replace(".0", ""));
    }

    @Test
    void findsJournals() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        hike(store, "2024-01-05", "행산 공지 야등 도구야", "등산", "8", "일반");
        hike(store, "2024-02-02", "행산 북한산", "등산", "4", "일반");
        store.addJournal(LocalDate.of(2024, 2, 2), "비가 와서 Trail을\n일찍 마쳤다", DiaryForm.EMPTY.with(DiaryForm.Field.SHOES, "호카"));
        store.writeText(LocalDate.of(2024, 3, 1), "북한산 이야기");
        List<JournalSearch.Entry> all = JournalSearch.load(store);
        for (String[] row : new String[][] {{"북한산", "2024-03-01 2024-02-02"}, {"행산 도구야", "2024-01-05"}, {"도구야 북한산", ""},
                {"공지", "2024-01-05"}, {"trail", "2024-02-02"}, {"호카", "2024-02-02"}, {"2024-02 행산", "2024-02-02"}, {"  ", ""}}) {
            assertEquals(row[1], String.join(" ", JournalSearch.find(all, row[0]).stream().map(e -> e.date().toString()).toList()), row[0]);
        }
        JournalSearch.Entry found = JournalSearch.find(all, "일찍").get(0);
        assertEquals("비가 와서 Trail을 일찍 마쳤다", found.excerpt("일찍"));
        assertEquals("신발: 호카", found.excerpt("호카"));
        assertEquals("", JournalSearch.find(all, "도구야").get(0).excerpt("도구야"), "운동명에 보이는 것은 되풀이하지 않는다");
    }

    @Test
    void listsFormsOfEveryJournal() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2026, 5, 3);
        for (String name : List.of("가", "나", "다")) store.addJournal(day, "", DiaryForm.EMPTY.with(DiaryForm.Field.NAME, name));
        Path dir = store.root().resolve(day.toString());
        Files.writeString(dir.resolve("a.gpx"), "x");
        Files.writeString(dir.resolve("a.gpx.form"), "운동명: 라\n");
        Files.writeString(dir.resolve("lost.gpx.form"), "운동명: 마\n");
        assertEquals(java.util.Set.of("가", "나", "다", "라"), store.forms(day).stream().map(f -> f.get(DiaryForm.Field.NAME))
                .collect(java.util.stream.Collectors.toSet()), "GPX 없는 입력칸은 세지 않는다");
        assertEquals(store.journals(day, f -> true).size(), store.forms(day).size());
    }

    @Test
    void continuesScoresFromBase() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        hike(store, "2023-12-30", "행산 공지 근교 청계산", "등산", "10", "일반");
        hike(store, "2024-01-02", "청계산", "등산", "8", "일반");
        hike(store, "2024-01-05", "행산 공지 야등 도구야", "등산", "8", "정기산행");
        assertEquals(ScoreBase.NONE, ScoreBase.load(store.root()));
        Path file = store.root().resolve(ScoreBase.FILE), log = temp.resolve("log.xlsx");
        Files.writeString(file, "until=2023-12-31\nnotice=487\nhike=818\n");
        ExcelLog.since(store, 2024, log);
        List<ExcelFile.Sheet> sheets = ExcelFile.read(log).sheets();
        assertEquals(List.of("487", "488"), List.of(cells(sheets.get(0), 4, 3, 4).get(0), cells(sheets.get(0), 5, 3, 4).get(0)));
        assertEquals("1", cells(sheets.get(1), 2, 1, 2).get(0), "그 전 날짜는 식으로 센다");
        assertEquals(List.of("820", "45296", "1", "488"), cells(sheets.get(1), 3, 1, 5));
        Files.writeString(file, "until=2023\n");
        assertThrows(IOException.class, () -> ScoreBase.load(store.root()));
    }

    @Test
    void putsNoticeKindInName() {
        for (String[] row : new String[][] {
                {"행산 공지 도구야", "야등", "행산 공지 야등 도구야"}, {"행산 공지 야등 도구야", "근교", "행산 공지 근교 도구야"},
                {"행산 공지 야등 도구야", "야등", "행산 공지 야등 도구야"}, {"행산 공지 야등 도구야", "비공지", "행산 공지 도구야"},
                {"행산 공지 해외 후지산", "해외원정", "행산 공지 해외원정 후지산"}, {"천지 공지 우면산 야등", "야등", "천지 공지 야등 우면산"},
                {"행산 공지", "원정", "행산 공지 원정"}, {"행산 도구야", "야등", "행산 야등 도구야"},
                {"(행산) 근교 관악산", "원정", "(행산) 원정 관악산"}, {"행산 야등 도구야", "비공지", "행산 도구야"}, {"행산 관악산 야등", "야등", "행산 야등 관악산"},
                {"천지 우면산", "야등", "천지 야등 우면산"}, {"우면산", "야등", "야등 우면산"}, {"야등 우면산", "비공지", "우면산"}, {"팔공지맥1구간", "원정", "원정 팔공지맥1구간"},
                {"행산 공지 도구야", "야", "행산 공지 도구야"}, {"", "야등", "야등"}, {"", "비공지", ""}}) {
            assertEquals(row[2], DiaryForm.nameWithKind(row[0], row[1]), row[0] + " + " + row[1]);
        }
    }

    @Test
    void putsClubAndNoticeInName() {
        DiaryForm.Field club = DiaryForm.Field.CLUB, notice = DiaryForm.Field.NOTICE;
        for (Object[] row : new Object[][] {
                {"도구야", club, "행산", "행산 도구야"}, {"행산 공지 야등 도구야", club, "(행산)", "(행산) 공지 야등 도구야"},
                {"행산 공지 야등 도구야", club, "개인", "공지 야등 도구야"}, {"행산 도구야", club, "행", "행산 도구야"},
                {"행산 도구야", notice, "공지", "행산 공지 도구야"}, {"행산 야등 도구야", notice, "공지", "행산 공지 야등 도구야"},
                {"우면산", notice, "공지", "공지 우면산"}, {"행산 공지 야등 도구야", notice, "비공지", "행산 야등 도구야"},
                {"팔공지맥", notice, "비공지", "팔공지맥"}, {"", club, "행산", "행산"}, {"", notice, "비공지", ""}}) {
            DiaryForm form = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, (String) row[0]).with((DiaryForm.Field) row[1], (String) row[2]);
            assertEquals(row[3], form.nameWith((DiaryForm.Field) row[1]), row[0] + " + " + row[2]);
        }
        assertEquals("행산 공지 근교 관악산", DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "행산 관악산").with(DiaryForm.Field.NOTICE_KIND, "근교")
                .with(notice, "공지").nameWith(notice), "골라 둔 공지종류도 함께 넣는다");
    }

    @Test
    void scoresHangsanJournals() {
        for (Object[] row : new Object[][] {
                {"행산 공지 야등 도구야", "일반", 1, 1}, {"행산 도구야", "일반", 0, 1}, {"행산 공지 해외원정 후지산", "일반", 2, 2},
                {"행산 공지 근교 청계산", "정기산행", 1, 2}, {"행산 초급종주교육", "교육산행", 1, 1},
                {"행산 공지 근교 우면산", "교육산행", 2, 1}, {"행산 공지 해외원정 후지산", "교육산행", 2, 2}, {"(행산) 공지 근교 우면산", "교육산행", 0, 0},
                {"(행산) 공지 근교 관악산", "일반", 0, 0}, {"(행산) 관악산", "교육산행", 0, 0}, {"(행산) 공지 원정 설악산", "정기산행", 0, 0},
                {"(행산) 공지 해외원정 후지산", "해외원정", 0, 0}, {"천지 공지 야등 우면산", "정기산행", 0, 0}, {"", "일반", 0, 0}}) {
            DiaryForm form = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, (String) row[0]).with(DiaryForm.Field.FEATURE, (String) row[1]);
            assertEquals(row[2], form.noticeScore(), "공지점수 " + row[0]);
            assertEquals(row[3], form.hikeScore(LocalDate.of(2024, 1, 1)), "산행점수 " + row[0]);
        }
        DiaryForm abroad = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "행산 해외원정 미국 JMT");
        assertEquals(1, abroad.hikeScore(LocalDate.of(2023, 12, 31)), "2024년 전의 해외원정은 1점");
        assertEquals(2, abroad.with(DiaryForm.Field.FEATURE, "정기산행").hikeScore(LocalDate.of(2023, 12, 31)));
    }

    @Test
    void readsNoticeFromAnywhereInName() {
        for (String[] row : new String[][] {
                {"행산 공지 야등 도구야", "공지", "야등"}, {"행산 야등 공지 도구야", "공지", "야등"},
                {"천지 공지 우면야등", "공지", "야등"}, {"행산 공지 도구야", "공지", "비공지"},
                {"행산 공지 해외원정 후지산", "공지", "해외원정"}, {"천지 수서야등", "비공지", "야등"},
                {"팔공지맥1구간", "비공지", "비공지"}, {"행산 비공지 근교", "비공지", "근교"}}) {
            DiaryForm form = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, row[0]);
            assertEquals(List.of(row[1], row[2]),
                    List.of(form.shown(DiaryForm.Field.NOTICE), form.shown(DiaryForm.Field.NOTICE_KIND)), row[0]);
        }
    }

    @Test
    void fillsDefaultsOnlyInNewJournals() throws IOException {
        DiaryForm fresh = DiaryForm.EMPTY.orDefaults("");
        assertEquals("맑음", fresh.get(DiaryForm.Field.WEATHER));
        assertEquals("0", fresh.get(DiaryForm.Field.HEART));
        assertEquals("일반", fresh.get(DiaryForm.Field.FEATURE));
        assertEquals(DiaryForm.EMPTY, DiaryForm.EMPTY.orDefaults("예전 일기"), "이미 쓴 일지는 채우지 않는다");
        DiaryForm old = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "북한산");
        assertEquals(old, old.orDefaults(""));

        assertEquals(DiaryForm.EMPTY, fresh.withoutDefaults(" "), "기본값뿐이면 일지로 남기지 않는다");
        assertEquals(fresh, fresh.withoutDefaults("새 일기"));
        DiaryForm rainy = fresh.with(DiaryForm.Field.WEATHER, "비");
        assertEquals(rainy, rainy.withoutDefaults(""));

        DiaryStore store = new DiaryStore(temp.resolve("store"));
        store.addJournal(LocalDate.of(2026, 5, 3), "새 일기", fresh.with(DiaryForm.Field.NAME, "북한산"));
        Path file = temp.resolve("일지.xlsx");
        ExcelDiary.write(store, d -> true, file);
        assertEquals(1, ExcelDiary.plan(store, file).same(), "심박수 0은 엑셀에서 빈칸으로 읽어도 같은 일지다");
    }

    @Test
    void fillsClimbFromGpx() throws IOException {
        Path gpx = gpx("<trk><name>뒷산</name><trkseg>" + pt(37.00, "100", "2026-05-02T23:00:00Z") + pt(37.01, "1300", "2026-05-02T23:40:00Z")
                + pt(37.02, "1050", "2026-05-03T00:10:00Z") + "</trkseg></trk>");
        TrackSummary t = GpxAnalyzer.analyze(gpx);
        DiaryForm form = DiaryWriter.form(t, SEOUL);
        assertEquals(List.of("1200", "250"), List.of(form.get(DiaryForm.Field.ASCENT), form.get(DiaryForm.Field.DESCENT)));
        assertEquals(form, DiaryForm.read(form.write()));
        String draft = DiaryWriter.draft(t, LocalDate.of(2026, 5, 3), SEOUL);
        assertEquals(draft, DiaryWriter.sync(draft, form, DiaryForm.Field.ASCENT));
        assertTrue(DiaryWriter.sync(draft, form.with(DiaryForm.Field.DESCENT, "300"), DiaryForm.Field.DESCENT).contains("▶ 오르내림 : +1,200m -300m\n"));
        assertEquals(DiaryForm.EMPTY, DiaryWriter.climb(GpxAnalyzer.analyze(
                gpx("<rte><rtept lat=\"37\" lon=\"127\"/><rtept lat=\"37.01\" lon=\"127\"/></rte>"))), "고도가 없으면 비워 둔다");

        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2026, 5, 3);
        Path track = store.addTrack(day, gpx("<trk><name>뒷산</name><trkseg>" + pt(37.00, "100", "2026-05-02T23:00:00Z")
                + pt(37.01, "1300", "2026-05-02T23:40:00Z") + "</trkseg></trk>"), t);
        store.writeForm(day, track, form.with(DiaryForm.Field.ASCENT, "").with(DiaryForm.Field.DESCENT, ""));
        Path file = temp.resolve("일지.xlsx");
        ExcelDiary.write(store, d -> true, file);
        assertEquals("1200", ExcelFile.read(file).sheets().get(0).rows().get(1).get(17).value().replace(".0", ""));
        assertEquals(1, ExcelDiary.plan(store, file).same(), "GPX로 채워 내보낸 고도는 바뀐 것이 아니다");
    }

    @Test
    void exportsAndImportsExcel() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2024, 1, 4);
        DiaryForm first = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "(행산) 공지 해외 2일차").with(DiaryForm.Field.START, "07:18")
                .with(DiaryForm.Field.END, "13:04:30").with(DiaryForm.Field.DISTANCE, "4.6").with(DiaryForm.Field.WEIGHT, "약 70")
                .with(DiaryForm.Field.NOTICE_KIND, "야등").with(DiaryForm.Field.HEART, "132")
                .with(DiaryForm.Field.REMARK, "무릎 통증\n물 2L");
        DiaryForm second = first.with(DiaryForm.Field.NAME, "2일차 - 2").with(DiaryForm.Field.START, "14:12");
        String text = "▶ 신 발 : 잠발란 <A&B>\n\n_x000D_ \"인용\"";
        store.addJournal(day, text, first);
        store.addJournal(day, "", second);
        assertEquals(2, store.journals(day).size());
        Path file = temp.resolve("일지.xlsx");
        assertEquals(new ExcelDiary.Exported(2, 0), ExcelDiary.write(store, d -> true, file));
        assertEquals(0, ExcelDiary.write(store, d -> d.getYear() == 2025, temp.resolve("b.xlsx")).count());

        ExcelDiary.Plan again = ExcelDiary.plan(store, file);
        assertEquals(List.of(0, 1, 1), List.of(again.added().size(), again.changed().size(), again.same()),
                "글에만 있던 신발이 칸에 채워지는 줄만 다르다");
        DiaryStore other = new DiaryStore(temp.resolve("other"));
        ExcelDiary.Plan plan = ExcelDiary.plan(other, file);
        assertEquals(day, ExcelDiary.apply(other, plan, false));
        assertEquals(text, other.readText(day));
        assertEquals(first.with(DiaryForm.Field.SHOES, "잠발란 <A&B>"), other.readForm(day, null));
        assertEquals(second, other.readForm(day, other.notes(day).get(0)));
        assertEquals(2, ExcelDiary.plan(other, file).same(), "다시 가져와도 겹치지 않는다");

        other.writeForm(day, null, first.with(DiaryForm.Field.DISTANCE, "5").with(DiaryForm.Field.WEATHER, "맑음"));
        ExcelDiary.Plan changed = ExcelDiary.plan(other, file);
        assertEquals(1, changed.changed().size());
        ExcelDiary.apply(other, changed, false);
        assertEquals("5", other.readForm(day, null).get(DiaryForm.Field.DISTANCE), "묻지 않고 바꾸지 않는다");
        ExcelDiary.apply(other, changed, true);
        assertEquals("4.6", other.readForm(day, null).get(DiaryForm.Field.DISTANCE));
        assertEquals("맑음", other.readForm(day, null).get(DiaryForm.Field.WEATHER), "엑셀의 빈칸은 지우지 않는다");

        other.writeForm(day, other.notes(day).get(0), DiaryForm.EMPTY);
        assertEquals(List.of(), other.notes(day), "비운 일지는 사라진다");
        assertThrows(IOException.class, () -> ExcelDiary.plan(other, Files.writeString(temp.resolve("c.xlsx"), "hello")));
        assertThrows(IOException.class, () -> {
            ExcelFile.write(temp.resolve("d.xlsx"), "표", new int[] {9}, List.of(List.of(ExcelFile.Cell.text("이름"))));
            ExcelDiary.plan(other, temp.resolve("d.xlsx"));
        });
    }

    @Test
    void keepsSeveralDiariesApartFromLaterTrack() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2026, 5, 3);
        store.addJournal(day, "하나", DiaryForm.EMPTY);
        store.addJournal(day, "둘", DiaryForm.EMPTY);
        Path file = gpx("<trk><trkseg>" + pt(37, "1", "") + "</trkseg></trk>");
        Path track = store.addTrack(day, file, GpxAnalyzer.analyze(file));
        assertEquals("", store.readText(day, track));
        assertEquals("하나", store.readText(day));

        LocalDate next = day.plusDays(1);
        store.writeText(next, "먼저 쓴 글");
        track = store.addTrack(next, file, GpxAnalyzer.analyze(file));
        store.addJournal(next, "엑셀 글", DiaryForm.EMPTY);
        assertEquals("먼저 쓴 글", store.readText(next, track), "경로가 이어받은 글을 덮어쓰지 않는다");
        assertEquals("엑셀 글", store.readText(next));
    }

    @Test
    void groupsStatisticsByDayWeekAndMonth() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        DiaryForm form = DiaryForm.EMPTY.with(DiaryForm.Field.TYPE, "등산").with(DiaryForm.Field.DISTANCE, "10")
                .with(DiaryForm.Field.START, "22:00").with(DiaryForm.Field.END, "01:30");
        LocalDate saturday = LocalDate.of(2026, 1, 31), sunday = LocalDate.of(2026, 2, 1);
        store.addJournal(saturday, "", form);
        store.addJournal(saturday, "", form.with(DiaryForm.Field.DISTANCE, "2.5"));
        store.addJournal(sunday, "", form);
        store.addJournal(sunday, "운동하지 않은 날의 글", DiaryForm.EMPTY);
        Path file = gpx("<trk><trkseg>" + pt(37, "1", "2026-02-02T01:00:00Z") + pt(37.01, "1", "2026-02-02T01:30:00Z") + "</trkseg></trk>");
        store.addTrack(sunday.plusDays(1), file, GpxAnalyzer.analyze(file));
        List<Stats.Entry> entries = Stats.read(store);
        assertEquals(4, entries.size());

        List<Stats.Bucket> days = Stats.group(entries, saturday.minusDays(1), sunday.plusDays(1), Stats.Unit.DAY);
        assertEquals(List.of(0, 2, 1, 1), days.stream().map(Stats.Bucket::count).toList(), "쉬는 날도 0으로 들어간다");
        assertEquals(12.5, days.get(1).km(), 1e-9);
        assertEquals(Duration.ofHours(7), days.get(1).time(), "자정을 넘긴 시간");
        assertEquals(1.11, days.get(3).km(), 0.01);
        assertEquals(Duration.ofMinutes(30), days.get(3).time());

        List<Stats.Bucket> weeks = Stats.group(entries, LocalDate.of(2026, 1, 28), sunday, Stats.Unit.WEEK);
        assertEquals(List.of(2, 1), weeks.stream().map(Stats.Bucket::count).toList(), "일요일에 새 주가 시작된다");
        assertEquals(LocalDate.of(2026, 1, 28), weeks.get(0).from());
        List<Stats.Bucket> months = Stats.group(entries, LocalDate.of(2025, 12, 15), LocalDate.of(2026, 2, 28), Stats.Unit.MONTH);
        assertEquals(List.of(0, 2, 2), months.stream().map(Stats.Bucket::count).toList());

        assertEquals(entries.size(), Stats.group(entries, LocalDate.of(2025, 1, 1), LocalDate.of(2026, 12, 31), Stats.Unit.CLUB)
                .stream().mapToInt(Stats.Bucket::count).sum(), "소속으로 나눠도 빠지는 일지가 없다");

        List<Stats.Entry> rising = new ArrayList<>();
        // 1월 12km부터 달마다 2km씩 늘고, 5월은 아직 끝나지 않아 값이 작다.
        for (int m = 1; m <= 5; m++) rising.add(new Stats.Entry(LocalDate.of(2025, m, 5), "", "", false, m == 5 ? 1 : 10 + 2 * m, Duration.ZERO));
        LocalDate today = LocalDate.of(2025, 5, 10);
        assertArrayEquals(new double[] {Double.NaN, Double.NaN, 14, 16, Double.NaN},
                Stats.movingAverage(rising, LocalDate.of(2025, 1, 1), today, Stats.Unit.MONTH, today, Stats.Bucket::km), 1e-9);
        assertArrayEquals(new double[] {14, 16}, Stats.movingAverage(rising, LocalDate.of(2025, 3, 20), LocalDate.of(2025, 4, 10),
                Stats.Unit.MONTH, today, Stats.Bucket::km), 1e-9, "기간 앞의 기록과 잘린 달의 나머지도 쓴다");
        assertNull(Stats.movingAverage(rising, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 3, 31), Stats.Unit.MONTH, today, Stats.Bucket::km));
        assertNull(Stats.movingAverage(List.of(), today, today, Stats.Unit.DAY, today, Stats.Bucket::km));
        assertEquals(20, Stats.step(87, false));
        assertEquals(1, Stats.step(2, true));
        assertEquals(0.5, Stats.step(2.2, false));
    }

    @Test
    void joinsPlacesIntoRoute() throws IOException {
        List<TrackPath.Place> places = List.of(new TrackPath.Place("A&B", 37, 127), new TrackPath.Place("정상", 37.01, 127));
        assertEquals("https://brouter.de/brouter?lonlats=127.000000%2C37.000000%7C127.000000%2C37.010000"
                + "&profile=hiking-mountain&alternativeidx=0&format=gpx", Router.address(places, Router.Way.HIKING).toString());
        String body = "<gpx><trk><name>brouter_0</name><trkseg><trkpt lon=\"127.0\" lat=\"37.0\"><ele>1</ele></trkpt>"
                + "<trkpt lon=\"127.0\" lat=\"37.01\"><ele>90</ele></trkpt></trkseg></trk></gpx>";
        LocalDate day = LocalDate.of(2026, 5, 3);
        String gpx = Router.withDate(Router.finish(200, body, places, Router.Way.HIKING), day, SEOUL);
        assertTrue(gpx.contains("<metadata><time>2026-05-03T03:00:00Z</time></metadata>"), "일지 날짜가 들어간다");

        DiaryStore store = new DiaryStore(temp.resolve("store"));
        store.writePlaces(day, places);
        assertNull(store.route(day));
        store.writeRoute(day, gpx);
        TrackSummary route = store.route(day).summary();
        assertEquals("A&B ~ 정상", route.name());
        assertFalse(route.hasTime(), "지나간 시각은 지어내지 않는다");
        assertEquals(Activity.HIKING, route.activity());
        assertEquals(1112, route.distanceM(), 1);
        assertEquals(List.of(), store.tracks(day), "가져온 GPX와 섞이지 않는다");
        assertTrue(DiaryWriter.template(day, places, route).contains("▶ 거 리 : 약 1.1 km (지도 경로 기준)"));

        String written = "▶ 산 행 일 : 2026.05.03.(일)\n▶ 산행시간 : 09:00~15:30\n▶ 거 리 : 약 12.3 km\n▶ 신 발 : ";
        store.writeText(day, written);
        store.writeRoute(day, gpx);
        assertEquals(written, store.readText(day), "경로를 만들어도 적은 글은 그대로다");
        assertEquals(12300, new DayRecord(written, List.of(), List.of(), places, store.route(day)).distanceM(), 0.01);
        assertEquals(1112, new DayRecord("▶ 거 리 : \n▶ 신 발 : 3 km", List.of(), List.of(), places, store.route(day))
                .distanceM(), 1, "거리를 적지 않았으면 계산한 거리");
        assertTrue(DiaryWriter.hasForm(written));
        assertFalse(DiaryWriter.hasForm("그냥 쓴 글"));

        store.writePlaces(day, List.of(new TrackPath.Place("새 이름", 37, 127), places.get(1)));
        assertNotNull(store.route(day), "이름만 바꾸면 경로는 남는다");
        store.writePlaces(day, List.of(places.get(1), places.get(0)));
        assertNull(store.route(day), "순서가 바뀌면 경로를 지운다");

        assertThrows(IOException.class, () -> Router.finish(400, "to-position not mapped", places, Router.Way.HIKING));
        IOException far = assertThrows(IOException.class, () -> Router.finish(200, body,
                List.of(places.get(0), new TrackPath.Place("바다", 36, 130)), Router.Way.HIKING));
        assertTrue(far.getMessage().contains("바다"));
    }

    @Test
    void keepsPlacesOutOfDiaryOwnedByTrack() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2026, 5, 3);
        store.writeText(day, "산행 글");
        Path file = gpx("<trk><trkseg>" + pt(37, "1", "") + "</trkseg></trk>");
        Path track = store.addTrack(day, file, GpxAnalyzer.analyze(file));
        store.writePlaces(day, List.of(new TrackPath.Place("다른 곳", 37, 127)));
        assertEquals("산행 글", store.readText(day, track));
        assertEquals("", store.readText(day));
    }

    @Test
    void keepsOldSharedDiaryWhenDayHasSeveralTracks() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2026, 5, 3);
        Path dir = Files.createDirectories(store.root().resolve(day.toString()));
        for (String name : List.of("a.gpx", "b.gpx")) {
            Files.copy(gpx("<trk><trkseg>" + pt(37, "1", "") + "</trkseg></trk>"), dir.resolve(name));
        }
        Files.writeString(dir.resolve("diary.txt"), "예전 글");
        assertEquals("예전 글", store.readText(day));
        assertEquals(List.of("", ""), store.tracks(day).stream().map(DiaryStore.Track::text).toList());
    }

    private Path photo(String name, int w, int h, int orientation) throws IOException {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w / 2; x++) image.setRGB(x, y, 0xFF0000); // 왼쪽 절반이 빨강
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", jpeg);
        byte[] exif = {(byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8,
                0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0, 0, 0, 0, 0};
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg.toByteArray(), 0, 2);
        out.write(exif);
        out.write(jpeg.toByteArray(), 2, jpeg.size() - 2);
        return Files.write(temp.resolve(name), out.toByteArray());
    }

    private static boolean red(BufferedImage image, double x, double y) {
        return (image.getRGB((int) (x * image.getWidth()), (int) (y * image.getHeight())) >> 16 & 255) > 128;
    }

    @Test
    void turnsPhotosUpright() throws IOException {
        // 방향 값마다 원본의 왼쪽(빨강)이 가야 할 곳: 위, 아래, 왼쪽, 오른쪽
        double[][] expected = {{.1, .5}, {.9, .5}, {.9, .5}, {.1, .5}, {.5, .1}, {.5, .1}, {.5, .9}, {.5, .9}};
        for (int o = 1; o <= 8; o++) {
            BufferedImage image = Photos.load(photo("o" + o + ".jpg", 800, 400, o), 200);
            assertEquals(o < 5 ? 200 : 100, image.getWidth(), "방향 " + o);
            assertEquals(o < 5 ? 100 : 200, image.getHeight(), "방향 " + o);
            double x = expected[o - 1][0], y = expected[o - 1][1];
            assertTrue(red(image, x, y), "방향 " + o);
            assertFalse(red(image, 1 - x, 1 - y), "방향 " + o);
        }
    }

    /** 촬영 시각과 GPS가 적힌 JPEG. gps가 null이면 GPS 없이 만든다. */
    static Path taggedPhoto(Path file, BufferedImage image, String taken, String offset, double[] gps) throws IOException {
        ByteBuffer t = ByteBuffer.allocate(400).order(ByteOrder.LITTLE_ENDIAN);
        t.put(new byte[] {'I', 'I', 42, 0}).putInt(8);
        t.putShort((short) (gps == null ? 1 : 2)); // 기본 목록: 8
        t.putShort((short) 0x8769).putShort((short) 4).putInt(1).putInt(50);
        if (gps != null) t.putShort((short) 0x8825).putShort((short) 4).putInt(1).putInt(120);
        t.position(50); // 촬영 정보
        t.putShort((short) (offset == null ? 1 : 2));
        t.putShort((short) 0x9003).putShort((short) 2).putInt(20).putInt(80);
        if (offset != null) t.putShort((short) 0x9011).putShort((short) 2).putInt(7).putInt(102);
        t.position(80);
        t.put(taken.getBytes()).position(102);
        if (offset != null) t.put(offset.getBytes());
        if (gps != null) {
            t.position(120);
            t.putShort((short) 4);
            for (int i = 0; i < 2; i++) {
                String side = i == 0 ? gps[0] < 0 ? "S" : "N" : gps[1] < 0 ? "W" : "E";
                t.putShort((short) (1 + i * 2)).putShort((short) 2).putInt(2).put((byte) side.charAt(0)).put(new byte[3]);
                t.putShort((short) (2 + i * 2)).putShort((short) 5).putInt(3).putInt(200 + i * 24);
            }
            t.position(200);
            for (double v : gps) {
                double d = Math.abs(v);
                t.putInt((int) d).putInt(1).putInt((int) (d * 60 % 60)).putInt(1);
                t.putInt((int) Math.round(d * 3600 % 60 * 1000)).putInt(1000);
            }
        }
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", jpeg);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg.toByteArray(), 0, 2);
        out.write(new byte[] {(byte) 0xFF, (byte) 0xE1, (byte) (408 >> 8), (byte) 408, 'E', 'x', 'i', 'f', 0, 0});
        out.write(t.array());
        out.write(jpeg.toByteArray(), 2, jpeg.size() - 2);
        return Files.write(file, out.toByteArray());
    }

    @Test
    void placesPhotosByGpsOrTime() throws IOException {
        BufferedImage image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        Path gps = taggedPhoto(temp.resolve("gps.jpg"), image, "2026:05:03 08:40:00", null, new double[] {-37.51234, -127.25});
        Path local = taggedPhoto(temp.resolve("local.jpg"), image, "2026:05:03 08:16:00", null, null);
        Path utc = taggedPhoto(temp.resolve("utc.jpg"), image, "2026:05:02 23:29:00", "+00:00", null);
        Path early = taggedPhoto(temp.resolve("early.jpg"), image, "2026:05:03 07:55:00", null, null);
        Path other = taggedPhoto(temp.resolve("other.jpg"), image, "2026:05:03 12:00:00", null, null);
        Path zero = taggedPhoto(temp.resolve("zero.jpg"), image, "2026:05:04 12:00:00", null, new double[] {0, 0});
        Path none = photo("none.jpg", 8, 8, 1);

        Photos.Info info = Photos.info(gps);
        assertEquals(-37.51234, info.lat(), 1e-6);
        assertEquals(-127.25, info.lon(), 1e-6);
        assertFalse(Photos.info(zero).hasPlace());
        assertEquals(Photos.Info.NONE, Photos.info(none));

        TrackPath track = GpxAnalyzer.readPath(gpx("<trk><trkseg>" + pt(37.00, "1", "2026-05-02T23:00:00Z")
                + pt(37.01, "1", "2026-05-02T23:15:00Z") + pt(37.02, "1", "2026-05-02T23:30:00Z") + "</trkseg></trk>"));
        List<PhotoPin> pins = PhotoPin.place(List.of(gps, local, utc, early, other, zero, none), List.of(track));
        assertEquals(List.of(early, local, utc, gps), pins.stream().map(PhotoPin::file).toList());
        assertEquals(List.of(37.0, 37.01, 37.02), pins.stream().limit(3).map(PhotoPin::lat).toList());
        assertEquals(List.of(true, true, true, false), pins.stream().map(PhotoPin::byTime).toList());
        assertEquals(1, PhotoPin.place(List.of(gps, local), List.of()).size());
    }

    @Test
    void keepsOnlyPhotosOfTheDay() throws IOException {
        BufferedImage image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        LocalDate day = LocalDate.of(2026, 5, 3);
        File same = taggedPhoto(temp.resolve("same.jpg"), image, "2026:05:03 09:00:00", null, null).toFile();
        File before = taggedPhoto(temp.resolve("before.jpg"), image, "2026:05:02 23:00:00", null, null).toFile();
        File night = taggedPhoto(temp.resolve("night.jpg"), image, "2026:05:04 01:50:00", null, null).toFile();
        File later = taggedPhoto(temp.resolve("later.jpg"), image, "2026:05:04 09:00:00", null, null).toFile();
        File none = photo("none.jpg", 8, 8, 1).toFile();
        File heic = temp.resolve("a.heic").toFile();
        List<File> all = List.of(same, before, night, later, none, heic);

        PhotoDay plain = PhotoDay.check(all, day, List.of()).local();
        assertEquals(List.of(same, heic), plain.same(), "읽을 수 없는 형식은 보관할 때 까닭을 알린다");
        assertEquals(List.of(before, night, later), plain.other().stream().map(PhotoDay.Other::file).toList());
        assertEquals(LocalDate.of(2026, 5, 2), plain.other().get(0).taken());
        assertEquals(List.of(none), plain.unknown());

        // 5월 3일 22시부터 이튿날 1시까지 걸은 야간 산행
        TrackSummary hike = GpxAnalyzer.analyze(gpx("<trk><trkseg>" + pt(37, "1", "2026-05-03T13:00:00Z")
                + pt(37.01, "1", "2026-05-03T16:00:00Z") + "</trkseg></trk>"));
        assertEquals(List.of(same, night, heic), PhotoDay.check(all, day, List.of(hike)).local().same());

        // 네팔의 5월 3일 22시는 한국 시각으로 두었던 휴대폰에는 4일 1시 15분이다.
        File phone = taggedPhoto(temp.resolve("phone.jpg"), image, "2026:05:04 01:15:00", "+09:00", null).toFile();
        TrackSummary nepal = GpxAnalyzer.analyze(gpx("<trk><trkseg><trkpt lat=\"27.98\" lon=\"86.83\"><time>2026-05-03T03:15:00Z</time></trkpt>"
                + "<trkpt lat=\"27.99\" lon=\"86.83\"><time>2026-05-03T05:15:00Z</time></trkpt></trkseg></trk>"));
        assertEquals(List.of(phone), PhotoDay.check(List.of(phone), day, List.of(nepal)).local().same());
        assertTrue(PhotoDay.check(List.of(phone), day, List.of()).local().same().isEmpty());
    }

    @Test
    void asksClockOfCamerasAbroad() throws IOException {
        BufferedImage image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        LocalDate day = LocalDate.of(2026, 5, 3);
        // 네팔 5월 3일 18:00~22:00. 한국은 21:15부터 이튿날 1:15까지다.
        String gpx = "<trk><trkseg><trkpt lat=\"27.98\" lon=\"86.83\"><time>2026-05-03T12:15:00Z</time></trkpt>"
                + "<trkpt lat=\"28.08\" lon=\"86.83\"><time>2026-05-03T16:15:00Z</time></trkpt></trkseg></trk>";
        TrackSummary nepal = GpxAnalyzer.analyze(gpx(gpx));
        File camera = taggedPhoto(temp.resolve("camera.jpg"), image, "2026:05:04 01:00:00", null, null).toFile();
        File phone = taggedPhoto(temp.resolve("phone.jpg"), image, "2026:05:03 19:00:00", "+05:45", null).toFile();
        File old = taggedPhoto(temp.resolve("old.jpg"), image, "2026:05:03 19:00:00", null, new double[] {27.99, 86.83}).toFile();
        List<File> all = List.of(camera, phone, old);

        PhotoDay.Check check = PhotoDay.check(all, day, List.of(nepal));
        assertEquals(java.util.Set.of(camera), check.cameras(), "시차나 위치가 적힌 휴대폰 사진은 묻지 않는다");
        assertTrue(check.guess());
        assertEquals(LocalDateTime.of(2026, 5, 3, 21, 45), check.moved());
        assertEquals(all, check.korean().same());
        File local = taggedPhoto(temp.resolve("local.jpg"), image, "2026:05:03 18:30:00", null, null).toFile();
        assertFalse(PhotoDay.check(List.of(local), day, List.of(nepal)).guess());

        TrackSummary korea = GpxAnalyzer.analyze(gpx("<trk><trkseg>" + pt(37, "1", "2026-05-03T01:00:00Z")
                + pt(37.01, "1", "2026-05-03T02:00:00Z") + "</trkseg></trk>"));
        assertTrue(PhotoDay.check(all, day, List.of(korea)).cameras().isEmpty(), "국내 산행에서는 묻지 않는다");

        // 고른 시각은 다시 켠 뒤에도 경로 위의 자리를 찾는 데 쓰고, 사진을 지우면 잊는다.
        Path root = temp.resolve("clock"), list = root.resolve("photo-korean-time.txt");
        DiaryStore store = new DiaryStore(root);
        Files.createDirectories(root);
        KoreanClock.remember(list);
        assertTrue(store.addPhoto(day, camera.toPath(), true));
        KoreanClock.remember(list);
        Path kept = store.photos(day).get(0);
        TrackPath track = GpxAnalyzer.readPath(gpx(gpx));
        assertEquals(28.08, PhotoPin.place(List.of(kept), List.of(track)).get(0).lat(), 0.01);
        store.removePhoto(kept);
        assertEquals("", Files.readString(list));
        assertTrue(store.addPhoto(day, camera.toPath()));
        assertNull(Photos.info(store.photos(day).get(0)).offset());
    }

    @Test
    void storesPhotosByDate() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2026, 5, 3);
        Path file = photo("정상.JPG", 40, 20, 1);
        assertTrue(store.addPhoto(day, file));
        assertFalse(store.addPhoto(day, file), "같은 사진은 한 번만");
        photo("정상.JPG", 60, 20, 1);
        assertTrue(store.addPhoto(day, file), "이름이 같아도 내용이 다르면 보관");
        assertEquals(2, store.photos(day).size());
        assertEquals(List.of(), store.tracks(day));
        assertEquals(List.of(), store.photos(day.plusDays(1)));
        assertThrows(IOException.class, () -> store.addPhoto(day, Files.writeString(temp.resolve("a.jpg"), "hello")));
        assertThrows(IOException.class, () -> store.addPhoto(day, Files.writeString(temp.resolve("a.heic"), "hello")));

        store.writeText(day, "일기");
        for (Path photo : store.photos(day)) store.removePhoto(photo);
        assertEquals("일기", store.readText(day));
        assertTrue(Files.exists(file), "원본은 남는다");
    }

    @Test
    void readsFullPathForMap() throws IOException {
        TrackPath path = GpxAnalyzer.readPath(gpx(wpt(37.0, "고개", "") + "<trk><trkseg>" + pt(37, "1", "") + pt(37.01, "1", "")
                + "</trkseg><trkseg/><trkseg>" + pt(38, "1", "") + "</trkseg></trk>"));
        assertEquals(2, path.segments().size());
        assertArrayEquals(new double[] {37.01, 127}, path.segments().get(0).get(1));
        assertEquals(new TrackPath.Place("고개", 37, 127), path.waypoints().get(0));
    }

    @Test
    void readsElevationAndSpeedAlongPath() throws IOException {
        Profile profile = GpxAnalyzer.readPath(gpx(wpt(37.02, "고개", "") + wpt(38, "먼 곳", "") + "<trk><trkseg>"
                + pt(37.00, "100", "2026-05-02T23:00:00Z")
                + pt(37.01, "150", "2026-05-02T23:15:00Z")
                + pt(37.02, "300", "2026-05-02T23:30:00Z")
                + pt(37.02, "300", "2026-05-02T23:20:00Z")   // 거꾸로 간 시각
                + "</trkseg><trkseg>" + pt(37.03, "x", "") + pt(37.04, "1", "") + "</trkseg></trk>")).profile();
        List<Profile.Sample> s = profile.samples();
        assertEquals(6, s.size());
        assertEquals(150, s.get(1).ele());
        for (int i = 0; i < 3; i++) assertEquals(4.45, s.get(i).kmh(), 0.01);
        assertTrue(Double.isNaN(s.get(3).kmh()));
        assertTrue(s.get(4).segmentStart());
        assertTrue(Double.isNaN(s.get(4).ele()));
        assertEquals(s.get(3).meters(), s.get(4).meters(), "끊긴 구간은 거리에 넣지 않는다");
        assertEquals(List.of(new Profile.Mark("고개", s.get(2))), profile.marks());
        assertEquals(List.of("1km", "2km", "3km"), profile.kilometers().stream().map(Profile.Mark::name).toList());
    }

    @Test
    void summarizesClimbAboveGraph() throws IOException {
        Path file = gpx("<trk><trkseg>" + pt(37.00, "100", "") + pt(37.01, "103", "") + pt(37.02, "1300", "") + pt(37.03, "900.4", "")
                + "</trkseg><trkseg>" + pt(37.10, "95", "") + pt(37.11, "x", "") + pt(37.12, "145", "") + "</trkseg></trk>");
        ProfilePanel panel = new ProfilePanel(s -> {}, g -> {});
        panel.setTracks(List.of(GpxAnalyzer.readPath(file)));
        assertEquals("상승 1,250 m    하강 400 m    최대 1,300 m    최소 95 m", panel.summary());
        TrackSummary t = GpxAnalyzer.analyze(file);
        assertEquals(1250, t.ascentM(), 0.01, "일지의 상승고도와 같다");
        assertEquals(399.6, t.descentM(), 0.01);
        panel.setTracks(List.of(GpxAnalyzer.readPath(gpx("<trk><trkseg>" + pt(37, "x", "") + pt(37.01, "x", "") + "</trkseg></trk>"))));
        assertEquals("", panel.summary(), "고도 정보가 없으면 적지 않는다");
    }

    @Test
    void namesPlacesOnGraph() throws IOException {
        // 37.00에서 37.04까지 갔다가 되돌아온다.
        StringBuilder points = new StringBuilder();
        for (int i = 0; i <= 8; i++) points.append(pt(37 + (i <= 4 ? i : 8 - i) * 0.01, "100", ""));
        TrackPath track = GpxAnalyzer.readPath(gpx("<trk><trkseg>" + points + "</trkseg></trk>"));
        ProfilePanel panel = new ProfilePanel(s -> {}, g -> {});
        panel.setTracks(List.of(track));
        assertEquals(List.of(), panel.marks());
        List<TrackPath.Place> places = List.of(new TrackPath.Place("들머리", 37, 127), new TrackPath.Place("고개", 37.0201, 127),
                new TrackPath.Place("정상", 37.04, 127), new TrackPath.Place("날머리", 37, 127), new TrackPath.Place("먼 곳", 38, 127));
        panel.setPlaces(places, 0);
        assertEquals(List.of("들머리 0.0", "고개 2.2", "정상 4.4", "날머리 8.9"), panel.marks(), "찍은 차례대로 지나간 곳에 적는다");
        panel.setPlaces(places.subList(1, 3), -1);
        assertEquals(2, panel.marks().size(), "기록한 경로에도 가까운 위치의 이름을 적는다");
        panel.setTracks(List.of());
        assertEquals(List.of(), panel.marks());
    }

    @Test
    void fillsHighestAndLowest() throws IOException {
        DiaryForm.Field high = DiaryForm.Field.HIGHEST, low = DiaryForm.Field.LOWEST;
        Path file = gpx("<trk><trkseg>" + pt(37.00, "-3.4", "") + pt(37.01, "1250.6", "") + "</trkseg></trk>");
        TrackSummary t = GpxAnalyzer.analyze(file);
        DiaryForm form = DiaryWriter.climb(t);
        assertEquals(List.of("1251", "-3"), List.of(form.get(high), form.get(low)));
        assertFalse(form.invalid(low), "바닷가의 고도는 0보다 낮을 수 있다");
        assertTrue(form.with(high, "높음").invalid(high));

        String draft = DiaryWriter.draft(t, LocalDate.of(2026, 5, 9), SEOUL);
        assertEquals(draft, DiaryWriter.syncAll(draft, form));
        assertTrue(DiaryWriter.sync(draft, form.with(high, "1260"), high).contains("▶ 최고고도 : 1,260m\n"));
        assertTrue(DiaryWriter.sync(draft, form.with(low, "10"), low).contains("▶ 최소고도 : 10m\n"));
        assertEquals(draft, DiaryWriter.sync(draft, form.with(low, ""), low));

        DiaryStore store = new DiaryStore(temp.resolve("high")), other = new DiaryStore(temp.resolve("high2"));
        store.addJournal(LocalDate.of(2026, 5, 9), "글", form.with(DiaryForm.Field.NAME, "바닷가"));
        Path excel = temp.resolve("high.xlsx");
        ExcelDiary.write(store, d -> true, excel);
        assertEquals(1, ExcelDiary.plan(store, excel).same());
        ExcelDiary.apply(other, ExcelDiary.plan(other, excel), false);
        assertEquals("-3", other.journals(LocalDate.of(2026, 5, 9)).get(0).form().get(low));
    }

    @Test
    void addsLandmarksPassedByRoute() throws IOException {
        TileKey key = new TileKey(14, (int) (TileKey.worldX(127) * 16384), (int) (TileKey.worldY(37.65) * 16384));
        java.util.function.BiFunction<String, java.util.Map<String, Object>, VectorTile.Feature> at = (name, tags) -> {
            java.awt.geom.Path2D path = new java.awt.geom.Path2D.Double();
            path.moveTo(0.5, 0.5);
            java.util.Map<String, Object> all = new java.util.HashMap<>(tags);
            all.put("name", name);
            return new VectorTile.Feature(VectorTile.POINT, all, path);
        };
        List<TrackPath.Place> named = Landmarks.named(VectorTile.of(java.util.Map.of(
                "mountain_peak", List.of(at.apply("매봉", java.util.Map.of("class", "peak")), at.apply("하루재", java.util.Map.of("class", "saddle"))),
                "poi", List.of(at.apply("철탑삼거리", java.util.Map.of("class", "information", "subclass", "guidepost")),
                        at.apply("정상 1.2km", java.util.Map.of("class", "information", "subclass", "guidepost")),
                        at.apply("수유사거리", java.util.Map.of("class", "bus", "subclass", "bus_stop")),
                        at.apply("대성문", java.util.Map.of("class", "castle", "subclass", "castle")),
                        at.apply("서울대정문", java.util.Map.of("class", "attraction", "subclass", "attraction"))))), key);
        assertEquals(List.of("매봉", "하루재", "철탑삼거리", "대성문"), named.stream().map(TrackPath.Place::name).toList());
        assertEquals(key.x() + 0.5, TileKey.worldX(named.get(0).lon()) * 16384, 1e-6);
        assertEquals(key.y() + 0.5, TileKey.worldY(named.get(0).lat()) * 16384, 1e-6);

        assertEquals(List.of("사당역 2", "관음사 2", "입구 정류장 4"), Landmarks.spots(VectorTile.of(java.util.Map.of("poi", List.of(
                at.apply("사당", java.util.Map.of("class", "railway", "subclass", "subway")),
                at.apply("관음사", java.util.Map.of("class", "place_of_worship", "subclass", "buddhist")),
                at.apply("입구 정류장", java.util.Map.of("class", "bus", "subclass", "bus_stop")),
                at.apply("ST 11 / 사당역갈림길 500m", java.util.Map.of("class", "information", "subclass", "guidepost")),
                at.apply("정상 1.2km", java.util.Map.of("class", "information", "subclass", "guidepost")),
                at.apply("김밥집", java.util.Map.of("class", "restaurant", "subclass", "restaurant"))))), key)
                .stream().map(s -> s.place().name() + " " + s.weight()).toList());

        String gpx = "<gpx><trk><trkseg><trkpt lon=\"127.0\" lat=\"37.0\"/><trkpt lon=\"127.0\" lat=\"37.05\"/><trkpt lon=\"127.0\" lat=\"37.0\"/></trkseg></trk></gpx>";
        List<TrackPath.Place> found = List.of(new TrackPath.Place("뒤 봉", 37.03, 127.0003), new TrackPath.Place("앞 고개", 37.01, 127),
                new TrackPath.Place("앞 고개", 37.0101, 127), new TrackPath.Place("먼 봉", 37.02, 127.002), new TrackPath.Place("A&B봉", 37.04, 127),
                new TrackPath.Place("출발 봉", 37.0001, 127));
        List<TrackPath.Place> passed = Landmarks.passed(found, Landmarks.line(gpx), List.of(new TrackPath.Place("들머리", 37, 127)));
        assertEquals(List.of("앞 고개", "뒤 봉", "A&B봉"), passed.stream().map(TrackPath.Place::name).toList(), "지나는 차례로, 찍은 위치와 겹치지 않게");
        TrackPath path = GpxAnalyzer.readPath(Files.writeString(temp.resolve("route.gpx"), Landmarks.withPoints(gpx, passed)));
        assertEquals(List.of("앞 고개", "뒤 봉", "A&B봉"), path.waypoints().stream().map(TrackPath.Place::name).toList());
        assertEquals(gpx, Landmarks.withPoints(gpx, List.of()));
    }

    @Test
    void remembersGraphShape() throws IOException {
        Path file = temp.resolve("home/map-graph.properties");
        assertEquals(GraphSettings.DEFAULT, GraphSettings.load(file));
        GraphSettings chosen = GraphSettings.DEFAULT.withSpeed(false).withScale(2);
        chosen.save(file);
        assertEquals(chosen, GraphSettings.load(file));
        Files.writeString(file, "scale=크게");
        assertEquals(GraphSettings.DEFAULT, GraphSettings.load(file));

        ProfilePanel panel = new ProfilePanel(s -> {}, g -> {});
        assertEquals(246, panel.getPreferredSize().height);
        panel.resizeTo(400);
        assertEquals(400, panel.getPreferredSize().height);
        panel.setSettings(panel.settings().withSpeed(false));
        assertTrue(panel.getPreferredSize().height < 300, "속도를 끄면 그만큼 낮아진다");
        panel.resizeTo(10);
        assertEquals(GraphSettings.MIN, panel.settings().scale(), "너무 낮추면 멈춘다");
        assertFalse(GraphSettings.DEFAULT.withSpeed(false).withElevation(false).visible());
    }

    @Test
    void usesLocalTimeOfTrack() throws IOException {
        assertEquals(SEOUL, TimeZones.find(36.73, 129.33));
        assertEquals(ZoneId.of("Asia/Kathmandu"), TimeZones.at(27.98, 86.83));
        assertEquals(ZoneId.of("Africa/Dar_es_Salaam"), TimeZones.at(-3.07, 37.35));
        // 네팔은 UTC+5:45라 한국으로는 이튿날 새벽인 기록도 그곳에서는 전날 저녁이다.
        Path file = gpx("<trk><trkseg><trkpt lat=\"27.98\" lon=\"86.83\"><time>2026-05-02T16:00:00Z</time></trkpt></trkseg></trk>");
        TrackSummary t = GpxAnalyzer.analyze(file);
        assertEquals(LocalDate.of(2026, 5, 2), t.start().atZone(t.zone()).toLocalDate());
        assertEquals(java.time.LocalTime.of(21, 45), GpxAnalyzer.readPath(file).profile().samples().get(0).time().toLocalTime());
        // 여름의 알프스는 서머타임(UTC+2)
        assertEquals(java.time.ZoneOffset.ofHours(2),
                TimeZones.at(45.98, 7.66).getRules().getOffset(java.time.Instant.parse("2026-07-01T00:00:00Z")));
    }

    @Test
    void remembersTimeZones() throws IOException {
        Path file = temp.resolve("time-zones.txt");
        try {
            TimeZones.remember(file);
            assertEquals(ZoneId.of("Asia/Kathmandu"), TimeZones.at(27.981, 86.831));
            assertEquals("27.981\t86.831\tAsia/Kathmandu\n", Files.readString(file));
            // 적어 둔 시간대를 자료에서 다시 찾지 않고 그대로 쓴다. 알아볼 수 없는 줄은 건너뛴다.
            Files.writeString(file, "x\n1.0\t2.0\tNo/Where\n37.5\t127.0\tAsia/Tokyo\n");
            TimeZones.remember(file);
            assertEquals(ZoneId.of("Asia/Tokyo"), TimeZones.at(37.5, 127));
            assertThrows(IOException.class, () -> TimeZones.at(95, 0), "찾지 못하면 PC의 시간대로 짐작하지 않는다");
        } finally {
            TimeZones.remember(temp.resolve("none.txt")); // 다른 시험에 영향을 주지 않는다.
        }
    }

    @Test
    void matchesPhotosFromPhoneLeftOnKoreanTime() throws IOException {
        // 네팔(+05:45)에서 한국 시각으로 둔 휴대폰. 같은 길을 되돌아오며 11:00에 찍은 사진이다.
        BufferedImage image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        Path file = taggedPhoto(temp.resolve("nepal.jpg"), image, "2026:05:03 14:15:00", "+09:00", new double[] {27.98, 86.83});
        Path unplaced = taggedPhoto(temp.resolve("nepal2.jpg"), image, "2026:05:03 14:15:00", "+09:00", null);
        TrackPath track = GpxAnalyzer.readPath(gpx("<trk><trkseg>"
                + "<trkpt lat=\"27.98\" lon=\"86.83\"><time>2026-05-03T03:15:00Z</time></trkpt>"
                + "<trkpt lat=\"27.99\" lon=\"86.83\"><time>2026-05-03T04:15:00Z</time></trkpt>"
                + "<trkpt lat=\"27.98\" lon=\"86.83\"><time>2026-05-03T05:15:00Z</time></trkpt></trkseg></trk>"));
        for (PhotoPin pin : PhotoPin.place(List.of(file, unplaced), List.of(track))) {
            assertEquals(java.time.LocalDateTime.of(2026, 5, 3, 11, 0), pin.taken());
            assertEquals(27.98, pin.lat(), 1e-6);
        }
    }

    @Test
    void choosesReadableAxisSteps() {
        assertEquals(1, ProfilePanel.niceStep(1), 1e-9);
        assertEquals(50, ProfilePanel.niceStep(21), 1e-9);
        assertEquals(0.1, ProfilePanel.niceStep(0.06), 1e-9);
    }

    @Test
    void convertsCoordinatesToTiles() {
        assertEquals(13959, (int) (TileKey.worldX(126.72) * (1 << 14)));
        assertEquals(6398, (int) (TileKey.worldY(36.62) * (1 << 14)));
        assertEquals(new TileKey(14, 5, 6), new TileKey(16, 23, 24).data(MapSource.OPENFREEMAP));
    }

    @Test
    void parsesVectorTile() throws IOException {
        // 레이어 "a"(extent 100): 태그 ele=-5(sint)인 선 (10,20)->(30,20)
        byte[] feature = {0x12, 2, 0, 0, 0x18, 2, 0x22, 6, 9, 20, 40, 10, 40, 0};
        byte[] layer = {0x0a, 1, 'a', 0x12, (byte) feature.length};
        byte[] rest = {0x1a, 3, 'e', 'l', 'e', 0x22, 2, 0x30, 9, 0x28, 100};
        int size = layer.length + feature.length + rest.length;
        byte[] tile = java.nio.ByteBuffer.allocate(size + 2).put((byte) 0x1a).put((byte) size)
                .put(layer).put(feature).put(rest).array();
        VectorTile.Feature f = VectorTile.parse(tile).layer("a").get(0);
        assertEquals(VectorTile.LINE, f.type());
        assertEquals(-5, f.number("ele", 0));
        assertEquals(0.1, f.path().getBounds2D().getMinX(), 1e-6);
        assertEquals(0.3, f.path().getBounds2D().getMaxX(), 1e-6);
        assertEquals(0.2, f.path().getBounds2D().getMinY(), 1e-6);
        assertThrows(IOException.class, () -> VectorTile.parse(java.util.Arrays.copyOf(tile, size - 5)));
    }

    @Test
    void convertsShortbreadToOpenMapTiles() {
        var path = new java.awt.geom.Path2D.Float();
        VectorTile tile = Shortbread.toOpenMapTiles(VectorTile.of(java.util.Map.of(
                "streets", List.of(new VectorTile.Feature(VectorTile.LINE, java.util.Map.of("kind", "footway"), path),
                        new VectorTile.Feature(VectorTile.LINE, java.util.Map.of("kind", "taxiway"), path)),
                "place_labels", List.of(new VectorTile.Feature(VectorTile.POINT,
                        java.util.Map.of("kind", "state_capital", "population", 5000L, "name_ko", "홍북읍"), path)))));
        assertEquals(1, tile.layer("transportation").size());
        assertEquals("path", tile.layer("transportation").get(0).text("class"));
        assertEquals("town", tile.layer("place").get(0).text("class"));
        assertEquals("홍북읍", tile.layer("place").get(0).text("name:ko"));
    }

    @Test
    void remembersChosenMap() throws IOException {
        Path file = temp.resolve("home/map.properties");
        assertEquals(MapSettings.DEFAULT, MapSettings.load(file));
        MapSettings chosen = new MapSettings(MapSource.VERSATILES, false, true);
        chosen.save(file);
        assertEquals(chosen, MapSettings.load(file));
        MapSettings topo = new MapSettings(MapSource.OPENTOPOMAP, true, true);
        assertFalse(topo.showsContours() || topo.showsHillshade(), "이미 그려져 있어 겹치지 않는다");
        assertTrue(MapSettings.load(temp.resolve("없음"), MapSettings.PLACES).trails(), "위치를 찍는 지도는 등산로를 강조한다");
        assertFalse(MapSettings.DEFAULT.trails());
        MapSettings standard = new MapSettings(MapSource.OSM_STANDARD, false, false);
        standard.save(file);
        assertEquals(standard, MapSettings.load(file, MapSettings.PLACES));
        assertEquals(MapSettings.DEFAULT, MapSettings.load(file), "위치를 찍는 지도에서만 쓴다");
        MapSettings esri = new MapSettings(MapSource.ESRI, true, true);
        esri.save(file);
        assertEquals(esri, MapSettings.load(file));
        assertTrue(MapSource.ESRI.raster() && !esri.showsContours());
        assertFalse(MapSource.ESRI.storable(), "이용 조건 때문에 보관하거나 영상에 쓰지 않는다");
        Files.writeString(file, "map=CONTOURS");
        assertEquals(MapSettings.DEFAULT, MapSettings.load(file), "겹치는 지도는 바탕이 될 수 없다");
    }

    private ThemeFile theme(String name, String body) throws IOException {
        return ThemeFile.read(Files.writeString(temp.resolve(name), "<rendertheme xmlns=\"http://mapsforge.org/renderTheme\">"
                + "<stylemenu id=\"m\" defaultvalue=\"hike\" defaultlang=\"en\">"
                + "<layer id=\"roads\" enabled=\"true\"><cat id=\"road\"/></layer><layer id=\"extra\"><cat id=\"off\"/></layer>"
                + "<layer id=\"hike\" visible=\"true\"><name lang=\"en\" value=\"Hiking\"/><name lang=\"ko\" value=\"등산\"/>"
                + "<overlay id=\"roads\"/><overlay id=\"extra\"/></layer></stylemenu>" + body + "</rendertheme>"));
    }

    @Test
    void matchesThemeToMapTags() throws IOException {
        String line = "<line stroke=\"#000000\"/></rule>";
        ThemeFile good = theme("good.xml", "<rule e=\"way\" k=\"highway\" v=\"path|track\"cat=\"road\">" + line); // 띄어쓰기가 빠진 테마도 있다
        assertEquals(java.util.Map.of("hike", "등산"), good.styles());
        assertEquals("hike", good.defaultStyle());
        assertEquals(java.util.Set.of("path", "track"), good.drawn().get("highway"));
        // 확대하면 사라지는 길, 다른 태그도 있어야 하는 길, 꺼진 항목의 길은 그리지 않는 것으로 본다.
        ThemeFile bad = theme("bad.xml", "<rule e=\"way\" k=\"highway\" v=\"path\" zoom-max=\"11\">" + line
                + "<rule e=\"way\" k=\"area\" v=\"yes\"><rule e=\"way\" k=\"highway\" v=\"path\">" + line + "</rule>"
                + "<rule e=\"way\" k=\"highway\" v=\"path\" cat=\"off\">" + line
                + "<rule e=\"way\" k=\"building\" v=\"*\">" + line);
        assertNull(bad.drawn().get("highway"));
        var tags = List.of(new org.mapsforge.core.model.Tag("building", "yes"), new org.mapsforge.core.model.Tag("highway", "path"));
        assertSame(good, ThemeFile.best(List.of(bad, good), tags));
        assertNull(ThemeFile.best(List.of(good), List.of(new org.mapsforge.core.model.Tag("natural", "sea"))));
        assertThrows(IOException.class, () -> ThemeFile.read(Files.writeString(temp.resolve("x.xml"), "<project/>")));
        assertEquals(2, ThemeFile.near(temp.resolve("some.map")).size());
    }

    @Test
    void remembersOfflineMap() throws IOException {
        Path file = temp.resolve("map.properties");
        MapSettings chosen = MapSettings.DEFAULT.withOffline(
                new OfflineMap.Choice(Path.of("지도", "한국.osm.map"), Path.of("지도", "숲길.xml"), "봄"));
        chosen.save(file);
        assertEquals(chosen, MapSettings.load(file));
        assertEquals("한국", chosen.label());
        assertFalse(chosen.showsContours());
        Files.writeString(file, "map=MAPSFORGE");
        assertEquals(MapSettings.DEFAULT, MapSettings.load(file));
        assertThrows(IOException.class, () -> OfflineMap.tags(Files.writeString(temp.resolve("bad.map"), "hello")));
    }

    @Test
    void passesEverythingUntilSomethingIsChosen() {
        MultiChoice choice = new MultiChoice("모든 종류", () -> {});
        choice.setItems(List.of("등산", "걷기"));
        assertTrue(choice.passes("등산") && choice.passes(""));
        assertEquals("모든 종류 ▼", choice.getText());
        choice.choose("등산", true);
        choice.choose("걷기", true);
        assertTrue(choice.passes("등산") && choice.passes("걷기"));
        assertFalse(choice.passes("") || choice.passes("조깅"));
        choice.setItems(List.of("등산")); // 없어진 종류는 고른 것에서 빠진다.
        assertEquals("등산 ▼", choice.getText());
        choice.choose("등산", false);
        assertTrue(choice.passes("조깅"));
    }

    @Test
    void countsClubInParenthesesAsTheSame() throws IOException {
        assertEquals("행산", Stats.club(" (행산) "));
        assertEquals("행산(근교)", Stats.club("행산(근교)"));
        assertEquals("()", Stats.club("()"));
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        DiaryForm form = DiaryForm.EMPTY.with(DiaryForm.Field.DISTANCE, "10");
        LocalDate day = LocalDate.of(2026, 5, 3);
        store.addJournal(day, "", form.with(DiaryForm.Field.NAME, "(행산) 공지 해외 1일차"));
        store.addJournal(day, "", form.with(DiaryForm.Field.CLUB, "행산"));
        List<Stats.Bucket> clubs = Stats.group(Stats.read(store), day, day, Stats.Unit.CLUB);
        assertEquals(List.of("행산"), clubs.stream().map(Stats.Bucket::name).toList());
        assertEquals(20, clubs.get(0).km(), 1e-9);
    }

    @Test
    void matchesTracksToJournalsByStartTime() {
        LocalTime six = LocalTime.of(6, 0), nine = LocalTime.of(9, 0), evening = LocalTime.of(19, 0);
        assertArrayEquals(new int[] {1, 0}, JournalMatch.match(List.of(LocalTime.of(9, 10), LocalTime.of(6, 20)), List.of(six, nine)));
        assertArrayEquals(new int[] {-1}, JournalMatch.match(List.of(evening), List.of(six, nine)), "시각이 많이 다르면 새 일지");
        assertArrayEquals(new int[] {0, -1}, JournalMatch.match(List.of(six, LocalTime.of(6, 30)), List.of(six)), "일지 하나에 GPX 하나");
        List<LocalTime> unknown = new ArrayList<>();
        unknown.add(null);
        unknown.add(six);
        assertArrayEquals(new int[] {1}, JournalMatch.match(List.of(six), unknown), "시각이 맞는 일지가 먼저다");
        assertArrayEquals(new int[] {0}, JournalMatch.match(List.of(evening), unknown));
    }

    @Test
    void joinsSeparateTrackIntoWrittenJournal() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2026, 5, 3);
        DiaryForm run = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "아침 달리기"), hike = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "북한산")
                .with(DiaryForm.Field.DISTANCE, "9.9");
        assertNull(store.addJournal(day, "달린 글", run));
        Path note = store.addJournal(day, "산행 글", hike);
        Path source = gpx("<trk><trkseg>" + pt(37, "1", "2026-05-03T00:00:00Z") + pt(37.01, "1", "2026-05-03T01:00:00Z") + "</trkseg></trk>");
        TrackSummary t = GpxAnalyzer.analyze(source);
        Path file = store.addSeparateTrack(day, source, t);
        assertEquals("", store.readText(day, file));
        assertEquals(2, store.looseJournals(day).size());

        DiaryForm gpxForm = DiaryWriter.form(t, t.zone()).with(DiaryForm.Field.SHOES, "아쿠"), form = hike.fill(gpxForm);
        String draft = DiaryWriter.draft(t, day, t.zone());
        store.joinTrack(day, file, note, DiaryWriter.join("산행 글", form, draft, gpxForm, t, day), form);
        assertEquals("달린 글", store.readText(day));
        assertEquals(1, store.looseJournals(day).size());
        assertTrue(store.readText(day, file).startsWith("산행 글\n\n▶ 산 행 일"));
        assertEquals("9.9", store.readForm(day, file).get(DiaryForm.Field.DISTANCE), "적어 둔 값은 바뀌지 않는다");
        assertEquals("아쿠", store.readForm(day, file).get(DiaryForm.Field.SHOES));
        assertEquals(draft, DiaryWriter.join(draft, form, draft, gpxForm, t, day), "고친 적 없는 초안은 겹쳐 붙이지 않는다");
        assertEquals(draft.stripTrailing() + "\n\n직접 쓴 글", DiaryWriter.join(draft, form, "직접 쓴 글", gpxForm, t, day));
    }

    @Test
    void separateTrackLeavesTheDiaryAlone() throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("store"));
        LocalDate day = LocalDate.of(2026, 5, 3);
        store.writeText(day, "먼저 쓴 글");
        Path source = gpx("<trk><trkseg>" + pt(37, "1", "") + "</trkseg></trk>");
        Path file = store.addSeparateTrack(day, source, GpxAnalyzer.analyze(source));
        assertEquals("먼저 쓴 글", store.readText(day));
        assertEquals("", store.readText(day, file));
    }

    @Test
    void opensMapOnlyOnDoubleClick() {
        List<String> calls = new ArrayList<>();
        LocalDate walked = LocalDate.of(2026, 5, 13), empty = LocalDate.of(2026, 5, 14);
        DayRecord record = new DayRecord("", List.of(), List.of(), List.of(new TrackPath.Place("백운대", 37, 127)), null);
        CalendarPanel[] panel = new CalendarPanel[1];
        panel[0] = new CalendarPanel(date -> {
            calls.add(date.toString());
            panel[0].show(date, Map.of(walked, record));
        }, () -> calls.add("지도"), () -> calls.add("쓰기"));
        panel[0].setSize(700, 632); // 2026년 5월은 6주라 칸이 100x100이다.
        panel[0].show(empty, Map.of(walked, record));
        press(panel[0], 350, 282, 1);
        assertEquals(List.of("2026-05-13"), calls, "한 번 클릭하면 그날만 고른다");
        press(panel[0], 350, 282, 2);
        press(panel[0], 450, 282, 1);
        press(panel[0], 450, 282, 2);
        assertEquals(List.of("2026-05-13", "지도", "2026-05-14", "쓰기"), calls);
        calls.clear();
        press(panel[0], 50, 82, 1); // 4월 26일. 달력이 4월로 바뀌어도 두 번째 클릭이 다른 날짜를 고르지 않는다.
        press(panel[0], 50, 82, 2);
        assertEquals(List.of("2026-04-26", "쓰기"), calls);
    }

    private static void press(CalendarPanel panel, int x, int y, int count) {
        var event = new java.awt.event.MouseEvent(panel, java.awt.event.MouseEvent.MOUSE_PRESSED, 0, 0, x, y, count, false);
        for (var listener : panel.getMouseListeners()) listener.mousePressed(event);
    }

    @Test
    void doubleClickOnMonthOpensItsMap() throws Exception {
        int[] opened = {0};
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            MonthButton button = new MonthButton(java.util.List::of, m -> {}, () -> opened[0]++);
            for (int clicks = 1; clicks <= 3; clicks++) {
                button.dispatchEvent(new java.awt.event.MouseEvent(button, java.awt.event.MouseEvent.MOUSE_CLICKED,
                        0, 0, 5, 5, clicks, false, java.awt.event.MouseEvent.BUTTON1));
                assertEquals(clicks == 1 ? 0 : 1, opened[0]);
            }
        });
    }

    @Test
    void yearsReachFromFirstToLastJournal() {
        assertEquals(List.of(2023, 2024, 2025, 2026), MonthButton.years(List.of(LocalDate.of(2025, 1, 1), LocalDate.of(2023, 5, 1)), 2024, 2026));
        assertEquals(List.of(2026, 2027), MonthButton.years(List.of(), 2027, 2026));
    }

    @Test
    void showsOwnAndTotalScores() {
        FormPanel panel = new FormPanel(field -> {}, () -> {});
        LocalDate date = LocalDate.of(2026, 5, 9);
        panel.show(date, DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "행산 공지 해외원정 후지산"), List.of(), true);
        panel.showScores(date, null);
        assertEquals(List.of("2", "2", "", ""), scores(panel), "총점수를 세기 전에도 이번 점수는 나온다");
        panel.showScores(date, new int[] {10, 20});
        assertEquals(List.of("2", "2", "12", "22"), scores(panel));
    }

    private static List<String> scores(FormPanel panel) {
        return java.util.stream.Stream.of("공지점수", "산행점수", "총공지점수", "총산행점수").map(name -> input(panel, name).getText()).toList();
    }

    private static javax.swing.JTextField input(FormPanel panel, String name) {
        return java.util.Arrays.stream(panel.getComponents())
                .filter(c -> c instanceof javax.swing.JTextField && name.equals(c.getAccessibleContext().getAccessibleName()))
                .map(c -> (javax.swing.JTextField) c).findFirst().orElseThrow();
    }

    @Test
    void keepsScoresSetByHand() {
        DiaryForm.Field notice = DiaryForm.Field.NOTICE_SCORE, hike = DiaryForm.Field.HIKE_SCORE;
        LocalDate date = LocalDate.of(2026, 5, 9);
        List<DiaryForm.Field> edits = new ArrayList<>();
        FormPanel panel = new FormPanel(edits::add, () -> {});
        panel.show(date, DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "행산 공지 근교 관악산"), List.of(), true);
        panel.showScores(date, new int[] {10, 20});
        assertEquals("", panel.form().get(notice) + panel.form().get(hike), "계산한 점수는 저장하지 않는다");
        assertEquals(List.of(), edits, "보기만 해서는 고친 것이 아니다");

        input(panel, "공지점수").setText("3");
        assertTrue(edits.contains(notice));
        panel.showScores(date, new int[] {10, 20});
        assertEquals(List.of("3", "1", "13", "21"), scores(panel));
        assertEquals("3", panel.form().get(notice));
        input(panel, "운동명").setText("행산 공지 해외원정 후지산");
        panel.showScores(date, new int[] {10, 20});
        assertEquals(List.of("3", "2", "13", "22"), scores(panel), "고치지 않은 점수만 따라 바뀐다");

        DiaryForm saved = DiaryForm.read(panel.form().write());
        assertEquals(3, saved.noticeScore());
        assertEquals(2, saved.hikeScore(date));
        panel.show(date, DiaryForm.EMPTY, List.of(), true);
        assertEquals("", panel.form().get(notice), "다른 일지로 옮겨 가지 않는다");
        panel.show(date, saved, List.of(), true);
        panel.showScores(date, new int[] {10, 20});
        assertEquals(List.of("3", "2", "13", "22"), scores(panel));

        input(panel, "공지점수").setText("");
        panel.showScores(date, new int[] {10, 20});
        assertEquals(List.of("2", "2", "12", "22"), scores(panel), "지우면 다시 계산한다");
        assertEquals("", panel.form().get(notice));
        input(panel, "산행점수").setText("0");
        assertEquals(0, panel.form().hikeScore(date), "0점으로도 고칠 수 있다");
        input(panel, "산행점수").setText("한점");
        assertTrue(panel.form().invalid(hike));
        assertEquals(2, panel.form().hikeScore(date), "수가 아니면 계산한 점수로 센다");
    }

    @Test
    void carriesScoresSetByHandThroughExcel(@TempDir Path temp) throws IOException {
        DiaryStore store = new DiaryStore(temp.resolve("a")), other = new DiaryStore(temp.resolve("b"));
        LocalDate date = LocalDate.of(2026, 5, 9);
        DiaryForm form = DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "행산 공지 근교 관악산").with(DiaryForm.Field.NOTICE_SCORE, "3").with(DiaryForm.Field.HIKE_SCORE, "0");
        store.addJournal(date, "글", form);
        store.addJournal(date.plusDays(1), "글", DiaryForm.EMPTY.with(DiaryForm.Field.NAME, "행산 공지 근교 청계산"));
        Path file = temp.resolve("a.xlsx");
        ExcelDiary.write(store, d -> true, file);
        assertEquals(2, ExcelDiary.plan(store, file).same());
        ExcelDiary.apply(other, ExcelDiary.plan(other, file), false);
        assertEquals(form, other.journals(date).get(0).form());
        assertEquals("", other.journals(date.plusDays(1)).get(0).form().get(DiaryForm.Field.NOTICE_SCORE));

        ExcelLog.since(store, 2026, file);
        ExcelFile.Sheet club = ExcelFile.read(file).sheets().get(1);
        assertEquals(List.of("3", "3"), cells(club, 2, 3, 5));
        assertEquals(List.of("0"), cells(club, 2, 1, 2));
        assertEquals(List.of("1", "4"), cells(club, 3, 3, 5), "고친 점수에서 이어 쌓인다");
        assertEquals(List.of("1"), cells(club, 3, 1, 2));
    }

    @Test
    void trashesOneJournalAndKeepsTheRest(@TempDir Path root) throws IOException {
        DiaryStore store = new DiaryStore(root);
        LocalDate date = LocalDate.of(2026, 5, 9);
        Path day = Files.createDirectories(root.resolve(date.toString()));
        for (String name : List.of("a.gpx", "b.gpx", "정상.jpg")) Files.writeString(day.resolve(name), name);
        Files.writeString(day.resolve("a.gpx.txt"), "가");
        Files.writeString(day.resolve("diary.txt"), "하루");
        Files.writeString(day.resolve("note-2.txt"), "둘째");

        store.trashJournal(date, day.resolve("note-2"));
        Path trash = store.trashJournal(date, day.resolve("a.gpx"));
        assertEquals("가", Files.readString(trash.resolve("a.gpx.txt")));
        assertTrue(Files.exists(trash.resolve("a.gpx")));
        assertTrue(store.notes(date).isEmpty());
        assertEquals("하루", store.readText(date), "하루 일기는 남은 경로의 일지로 바뀌지 않는다");
        assertEquals("", store.readText(date, day.resolve("b.gpx")));

        store.trashJournal(date, null);
        store.trashJournal(date, day.resolve("b.gpx"));
        assertNull(store.trashJournal(date, null), "지울 것이 없다");
        try (var left = Files.list(day)) {
            assertEquals(List.of("정상.jpg"), left.map(p -> p.getFileName().toString()).toList(), "사진은 남는다");
        }
        assertEquals(List.of(date), store.dates(), "옮겨 둔 일지는 날짜로 세지 않는다");
    }
}
