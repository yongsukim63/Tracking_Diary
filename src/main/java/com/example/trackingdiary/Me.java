package com.example.trackingdiary;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/** 내 닉네임과 프로필 사진. 저장 폴더의 profile.txt와 profile.png에 둔다.
 *  @param avatar 정사각형 사진. 없으면 null */
record Me(String name, BufferedImage avatar) {
    private static final int SIZE = 256;

    static Me load(Path root) {
        String name = "";
        BufferedImage avatar = null;
        try {
            Path text = root.resolve("profile.txt"), image = root.resolve("profile.png");
            if (Files.exists(text)) name = Files.readString(text).strip();
            if (Files.exists(image)) avatar = ImageIO.read(image.toFile());
        } catch (IOException e) {
            // 읽지 못하면 기본 그림과 빈 이름을 쓴다.
        }
        return new Me(name, avatar);
    }

    void save(Path root) throws IOException {
        DiaryStore.write(root.resolve("profile.txt"), name.replaceAll("\\s+", " ").strip());
        Path image = root.resolve("profile.png");
        if (avatar == null) Files.deleteIfExists(image);
        else ImageIO.write(avatar, "png", image.toFile());
    }

    /** 사진 가운데를 정사각형으로 자른다. */
    static BufferedImage crop(Path photo) throws IOException {
        BufferedImage square = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = square.createGraphics();
        Theme.smooth(g);
        PhotoStrip.paintCover(g, Photos.load(photo, 1024), new Rectangle(0, 0, SIZE, SIZE));
        g.dispose();
        return square;
    }
}
