package com.example.trackingdiary;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/** 사진 파일을 화면 크기에 맞춰 읽는다. 휴대폰 사진의 회전 정보(EXIF)를 반영한다. */
final class Photos {
    private static final int THUMBNAIL = 240;
    private static final int CACHED = 200;
    private static final Set<String> READABLE = Set.of("jpg", "jpeg", "png", "gif", "bmp");
    /** 사진이지만 Java가 읽지 못하는 형식. 안내를 하려고 구분한다. */
    private static final Set<String> UNREADABLE = Set.of("heic", "heif", "webp", "avif", "tif", "tiff", "dng");

    private static final Map<Path, BufferedImage> CACHE = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Path, BufferedImage> eldest) {
            return size() > CACHED;
        }
    };

    private Photos() {}

    private static String extension(Path file) {
        String name = file.getFileName().toString();
        return name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }

    static String[] extensions() {
        return READABLE.stream().sorted().toArray(String[]::new);
    }

    static boolean isReadable(Path file) {
        return READABLE.contains(extension(file));
    }

    static boolean isPhoto(Path file) {
        return isReadable(file) || UNREADABLE.contains(extension(file));
    }

    /** 이미 읽어 둔 작은 그림. 없으면 null. */
    static BufferedImage cached(Path file) {
        synchronized (CACHE) {
            return CACHE.get(file);
        }
    }

    static BufferedImage thumbnail(Path file) throws IOException {
        BufferedImage image = cached(file);
        if (image == null) {
            image = load(file, THUMBNAIL);
            synchronized (CACHE) {
                CACHE.put(file, image);
            }
        }
        return image;
    }

    static void forget(Path file) {
        synchronized (CACHE) {
            CACHE.remove(file);
        }
    }

    /** 긴 변이 max를 넘지 않게 읽는다. 큰 사진도 메모리를 적게 쓰도록 건너뛰며 읽는다. */
    static BufferedImage load(Path file, int max) throws IOException {
        if (!isReadable(file)) throw new IOException("지원하지 않는 사진 형식입니다. JPG나 PNG로 바꿔 주세요.");
        BufferedImage raw;
        try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
            Iterator<ImageReader> readers = in == null ? null : ImageIO.getImageReaders(in);
            if (readers == null || !readers.hasNext()) throw new IOException("사진 파일이 아닙니다.");
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int skip = Math.max(1, Math.max(reader.getWidth(0), reader.getHeight(0)) / (max * 2));
                ImageReadParam param = reader.getDefaultReadParam();
                param.setSourceSubsampling(skip, skip, 0, 0);
                raw = reader.read(0, param);
            } finally {
                reader.dispose();
            }
        } catch (RuntimeException e) {
            throw new IOException("사진을 읽을 수 없습니다.", e); // 손상된 파일은 여러 가지 예외를 던진다.
        }
        return upright(raw, orientation(file), max);
    }

    private static BufferedImage upright(BufferedImage raw, int orientation, int max) {
        int w = raw.getWidth(), h = raw.getHeight();
        double scale = Math.min(1, (double) max / Math.max(w, h));
        boolean swap = orientation >= 5;
        int outW = Math.max(1, (int) Math.round((swap ? h : w) * scale));
        int outH = Math.max(1, (int) Math.round((swap ? w : h) * scale));
        // 원본 좌표를 바로 선 그림의 좌표로 옮기는 변환(EXIF 방향 값 1~8).
        AffineTransform turn = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
            default -> new AffineTransform();
        };
        BufferedImage out = new BufferedImage(outW, outH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(Theme.BACKGROUND); // 투명한 PNG의 바탕
        g.fillRect(0, 0, outW, outH);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.scale((double) outW / (swap ? h : w), (double) outH / (swap ? w : h));
        g.drawImage(raw, turn, null);
        g.dispose();
        return out;
    }

    /**
     * 사진에 적힌 촬영 정보. 모르는 값은 null이다.
     *
     * @param taken  촬영한 곳의 시각
     * @param offset UTC와의 시차. 적지 않는 카메라가 많다.
     */
    record Info(int orientation, LocalDateTime taken, ZoneOffset offset, Double lat, Double lon) {
        static final Info NONE = new Info(1, null, null, null, null);

        Info at(ZoneOffset offset) {
            return new Info(orientation, taken, offset, lat, lon);
        }

        boolean hasPlace() {
            return lat != null && lon != null;
        }
    }

    static int orientation(Path file) {
        return info(file).orientation;
    }

    /** JPEG에 적힌 EXIF 정보를 읽는다. 없거나 읽지 못하면 {@link Info#NONE}. */
    static Info info(Path file) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (in.readUnsignedShort() != 0xFFD8) return Info.NONE;
            while (true) {
                int marker = in.readUnsignedShort();
                if (marker >> 8 != 0xFF || marker == 0xFFDA) return Info.NONE; // 그림 자료가 시작되면 EXIF는 없다.
                int length = in.readUnsignedShort() - 2;
                if (length < 0) return Info.NONE;
                byte[] data = in.readNBytes(length);
                if (data.length < length) return Info.NONE;
                if (marker == 0xFFE1 && length > 14 && data[0] == 'E' && data[1] == 'x' && data[2] == 'i' && data[3] == 'f') {
                    Info info = new Exif(ByteBuffer.wrap(data, 6, length - 6).slice()).info();
                    return info.offset == null && KoreanClock.has(file) ? info.at(KoreanClock.OFFSET) : info;
                }
            }
        } catch (IOException | RuntimeException e) {
            return Info.NONE; // 정보를 몰라도 사진은 보여 준다.
        }
    }

    /** EXIF 안의 항목 목록을 읽는다. 한 항목이 깨져도 나머지는 살린다. */
    private static final class Exif {
        private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss");
        private final ByteBuffer tiff;

        Exif(ByteBuffer tiff) {
            this.tiff = tiff.order(tiff.get(0) == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        }

        Info info() {
            int main = tiff.getInt(4);
            Integer turn = value(() -> (int) tiff.getShort(entry(main, 0x0112) + 8));
            Integer detail = value(() -> tiff.getInt(entry(main, 0x8769) + 8));
            Integer gps = value(() -> tiff.getInt(entry(main, 0x8825) + 8));
            LocalDateTime taken = detail == null ? null
                    : value(() -> LocalDateTime.parse(text(entry(detail, 0x9003)), TIME));
            ZoneOffset offset = detail == null ? null : value(() -> ZoneOffset.of(text(entry(detail, 0x9011))));
            Double lat = gps == null ? null : value(() -> degrees(gps, 1, 'S', 90));
            Double lon = gps == null ? null : value(() -> degrees(gps, 3, 'W', 180));
            // 위성을 잡지 못한 기기는 0, 0을 적기도 한다.
            if (lat == null || lon == null || lat == 0 && lon == 0) lat = lon = null;
            return new Info(turn != null && turn >= 1 && turn <= 8 ? turn : 1, taken, offset, lat, lon);
        }

        private static <T> T value(Supplier<T> read) {
            try {
                return read.get();
            } catch (RuntimeException e) {
                return null;
            }
        }

        private int entry(int directory, int tag) {
            int count = tiff.getShort(directory) & 0xFFFF;
            for (int i = 0; i < count; i++) {
                int entry = directory + 2 + i * 12;
                if ((tiff.getShort(entry) & 0xFFFF) == tag) return entry;
            }
            throw new NoSuchElementException();
        }

        private String text(int entry) {
            int length = tiff.getInt(entry + 4);
            byte[] bytes = new byte[Math.min(length, 64)];
            int at = length <= 4 ? entry + 8 : tiff.getInt(entry + 8);
            for (int i = 0; i < bytes.length; i++) bytes[i] = tiff.get(at + i);
            return new String(bytes, StandardCharsets.US_ASCII).replace("\0", "").strip();
        }

        /** 도, 분, 초로 적힌 좌표. tag에는 방위, 그다음 항목에는 값이 있다. */
        private double degrees(int gps, int tag, char negative, int limit) {
            int at = tiff.getInt(entry(gps, tag + 1) + 8);
            double result = 0;
            for (int i = 0, unit = 1; i < 3; i++, unit *= 60) {
                double top = tiff.getInt(at + i * 8) & 0xFFFFFFFFL, bottom = tiff.getInt(at + i * 8 + 4) & 0xFFFFFFFFL;
                if (bottom == 0 && (i == 0 || top != 0)) throw new ArithmeticException();
                if (bottom != 0) result += top / bottom / unit;
            }
            if (result > limit) throw new ArithmeticException();
            return text(entry(gps, tag)).charAt(0) == negative ? -result : result;
        }
    }
}
