package com.example.trackingdiary;

import com.example.trackingdiary.DiaryForm.Field;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

/**
 * 일지 하나를 블로그에 올릴 제목, 본문, 그림으로 바꾼다.
 *
 * @param images  folder에 만들어 둔 그림의 수
 * @param skipped 읽지 못해 뺀 사진의 이름
 */
record BlogPost(String title, String body, Path folder, int images, List<String> skipped) {
    private static final int PHOTO_SIZE = 1920;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy년 M월 d일 EEEE", Locale.KOREAN);

    /** @param route 일지의 경로. 없으면 null */
    static BlogPost make(LocalDate date, DiaryForm form, String text, TrackSummary route, List<Path> photos, Path folder)
            throws IOException {
        Files.createDirectories(folder);
        try (Stream<Path> old = Files.list(folder)) { // 앞서 만든 그림만 지운다.
            for (Path file : old.filter(f -> f.getFileName().toString().matches("\\d{3}( 경로)?\\.(jpg|png)")).toList()) {
                Files.delete(file);
            }
        }
        int images = 0;
        if (route != null) {
            ImageIO.write(picture(route), "png", folder.resolve("000 경로.png").toFile());
            images++;
        }
        List<String> skipped = new ArrayList<>();
        int number = 0;
        for (Path photo : photos) {
            try {
                // 다시 그려 저장하므로 원본에 든 촬영 위치와 기기 정보는 들어가지 않는다.
                BufferedImage image = Photos.load(photo, PHOTO_SIZE);
                ImageIO.write(image, "jpg", folder.resolve(String.format(Locale.ROOT, "%03d.jpg", ++number)).toFile());
                images++;
            } catch (IOException e) {
                skipped.add(photo.getFileName().toString());
            }
        }
        return new BlogPost(title(date, form, text), body(date, form, text), folder, images, skipped);
    }

    static String title(LocalDate date, DiaryForm form, String text) {
        String name = new DayRecord(text, List.of(), List.of(), List.of(), null, form).headline();
        return name.isEmpty() || name.startsWith("▶") ? DATE.format(date) : name;
    }

    /** 산행기 양식이 있으면 글 그대로, 없으면 입력칸에 적은 내용을 앞에 붙인다. 체중과 심박수는 넣지 않는다. */
    static String body(LocalDate date, DiaryForm form, String text) {
        String clean = text.replaceAll("[\u200B\uFEFF]", "").strip();
        if (DiaryWriter.hasForm(clean)) return clean;
        List<String> lines = new ArrayList<>(List.of("▶ 날 짜 : " + DATE.format(date)));
        if (!form.get(Field.PLACE).isEmpty()) lines.add("▶ 장 소 : " + form.get(Field.PLACE));
        if (!form.get(Field.WEATHER).isEmpty()) lines.add("▶ 날 씨 : " + form.get(Field.WEATHER));
        LocalTime start = form.time(Field.START), end = form.time(Field.END);
        if (start != null && end != null) {
            lines.add("▶ 시 간 : " + DiaryForm.format(Field.START, start) + "~" + DiaryForm.format(Field.START, end)
                    + "(" + DiaryWriter.duration(DiaryWriter.elapsed(start, end)) + ")");
        }
        if (!form.get(Field.DISTANCE).isEmpty()) lines.add("▶ 거 리 : " + form.get(Field.DISTANCE) + " km");
        if (!form.get(Field.SHOES).isEmpty()) lines.add("▶ 신 발 : " + form.get(Field.SHOES));
        return String.join("\n", lines) + (clean.isEmpty() ? "" : "\n\n" + clean);
    }

    /** 배경 지도 없이 경로 모양과 거리만 그린 그림. */
    private static BufferedImage picture(TrackSummary route) {
        BufferedImage image = new BufferedImage(1200, 800, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        Theme.smooth(g);
        g.setColor(Theme.BACKGROUND);
        g.fillRect(0, 0, 1200, 800);
        Theme.paintRoutes(g, List.of(route), new Rectangle(70, 60, 1060, 610), 6, true);
        String text = DiaryWriter.distance(route.distanceM());
        if (!route.elapsed().isZero()) text += "  ·  " + DiaryWriter.duration(route.elapsed());
        if (route.maxEle() != null) text += "  ·  최고 고도 " + Math.round(route.maxEle()) + "m  ·  상승 " + Math.round(route.ascentM()) + "m";
        g.setFont(Theme.font(Font.BOLD, 30));
        g.setColor(Theme.TEXT);
        g.drawString(text, (1200 - g.getFontMetrics().stringWidth(text)) / 2, 750);
        g.dispose();
        return image;
    }
}
