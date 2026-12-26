package com.example.trackingdiary;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** 지도 타일을 내려받아 디스크와 메모리에 보관한다. */
final class TileSource {
    private static final Pattern TEMPLATE = Pattern.compile("\"tiles\"\\s*:\\s*\\[\\s*\"(https://[^\"]+)\"");
    /** OpenStreetMap 서버는 앱을 알아볼 수 있는 이름을 요구한다. */
    static final String USER_AGENT = "GpxDiary/1.0 (desktop GPX viewer)";
    /** 서버 부담을 줄이기 위해 이 기간에는 다시 받지 않는다(OpenStreetMap 정책상 최소 7일). */
    private static final Duration FRESH = Duration.ofDays(7);
    private static final Duration KEEP = Duration.ofDays(60);
    private static final int CACHE_SIZE = 160;

    private record Key(MapSource source, TileKey tile) {}

    private final Path folder;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    /** 값은 {@link VectorTile}이거나, 그림을 주는 지도면 BufferedImage(없는 타일은 null). */
    private final Map<Key, CompletableFuture<Object>> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, CompletableFuture<Object>> eldest) {
            return size() > CACHE_SIZE;
        }
    };
    private final Map<MapSource, String> templates = new EnumMap<>(MapSource.class);

    TileSource(Path folder) {
        this.folder = folder;
        Thread cleaner = new Thread(this::deleteOldFiles, "map-cache-cleaner");
        cleaner.setDaemon(true);
        cleaner.start();
    }

    /** 이미 받아 둔 벡터 타일. 없으면 null. */
    VectorTile loaded(MapSource source, TileKey tile) {
        synchronized (cache) {
            CompletableFuture<Object> future = cache.get(new Key(source, tile));
            return future == null || future.isCompletedExceptionally() ? null : (VectorTile) future.getNow(null);
        }
    }

    VectorTile load(MapSource source, TileKey tile) throws IOException, InterruptedException {
        return (VectorTile) loadAny(source, tile);
    }

    /** 다 그려진 타일. 서버에 없는 타일이면 null. */
    BufferedImage loadImage(MapSource source, TileKey tile) throws IOException, InterruptedException {
        return (BufferedImage) loadAny(source, tile);
    }

    private Object decode(MapSource source, byte[] body) throws IOException {
        if (source.raster()) {
            if (body.length == 0) return null;
            BufferedImage image = ImageIO.read(new MemoryCacheImageInputStream(new ByteArrayInputStream(body)));
            if (image == null) throw new IOException("지도 그림을 읽지 못했습니다.");
            return image;
        }
        VectorTile parsed = VectorTile.parse(unzip(body));
        return source.shortbread ? Shortbread.toOpenMapTiles(parsed) : parsed;
    }

    /** 타일을 가져온다. 다른 스레드가 받는 중이면 그 결과를 기다린다. */
    private Object loadAny(MapSource source, TileKey tile) throws IOException, InterruptedException {
        Key key = new Key(source, tile);
        CompletableFuture<Object> future;
        boolean mine = false;
        synchronized (cache) {
            future = cache.get(key);
            if (future == null) {
                future = new CompletableFuture<>();
                cache.put(key, future);
                mine = true;
            }
        }
        if (mine) {
            try {
                future.complete(decode(source, bytes(source, tile)));
            } catch (Throwable e) {
                synchronized (cache) {
                    cache.remove(key, future); // 다음에 다시 시도한다.
                }
                future.completeExceptionally(e);
            }
        }
        try {
            return future.get();
        } catch (ExecutionException e) {
            throw new IOException(e.getCause());
        }
    }

    private String url(MapSource source, TileKey tile) throws IOException, InterruptedException {
        return template(source).replace("{z}", "" + tile.z()).replace("{x}", "" + tile.x()).replace("{y}", "" + tile.y());
    }

    private byte[] bytes(MapSource source, TileKey tile) throws IOException, InterruptedException {
        if (!source.storable()) return download(url(source, tile));
        Path file = folder.resolve(source.name()).resolve(tile.z() + "-" + tile.x() + "-" + tile.y() + ".tile");
        boolean stored = Files.exists(file);
        if (stored && Files.getLastModifiedTime(file).toInstant().isAfter(Instant.now().minus(FRESH))) {
            return Files.readAllBytes(file);
        }
        byte[] body;
        try {
            body = download(url(source, tile));
        } catch (IOException e) {
            if (stored) return Files.readAllBytes(file); // 연결이 안 되면 오래된 지도라도 보여 준다.
            throw e;
        }
        try {
            Files.createDirectories(file.getParent());
            Path temp = Files.createTempFile(file.getParent(), "download", ".tmp");
            Files.write(temp, body);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // 보관하지 못해도 지도는 볼 수 있다.
        }
        return body;
    }

    private static byte[] unzip(byte[] body) throws IOException {
        if (body.length < 2 || body[0] != 0x1f || body[1] != (byte) 0x8b) return body;
        return new GZIPInputStream(new ByteArrayInputStream(body)).readAllBytes();
    }

    /** OpenFreeMap처럼 타일 주소가 데이터 날짜마다 바뀌는 곳은 목록에서 읽는다. */
    private synchronized String template(MapSource source) throws IOException, InterruptedException {
        if (!source.indexed) return source.url;
        String template = templates.get(source);
        if (template == null) {
            Matcher m = TEMPLATE.matcher(new String(unzip(download(source.url)), StandardCharsets.UTF_8));
            if (!m.find()) throw new IOException("지도 주소를 찾지 못했습니다.");
            template = m.group(1);
            templates.put(source, template);
        }
        return template;
    }

    private byte[] download(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20)).header("User-Agent", USER_AGENT).build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        // 바다처럼 그릴 것이 없는 곳은 타일이 없다.
        if (response.statusCode() == 204 || response.statusCode() == 404) return new byte[0];
        if (response.statusCode() != 200) throw new IOException("지도 서버 응답 " + response.statusCode());
        return response.body();
    }

    private void deleteOldFiles() {
        Instant limit = Instant.now().minus(KEEP);
        for (MapSource source : MapSource.values()) {
            Path dir = folder.resolve(source.name());
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> files = Files.list(dir)) {
                for (Path file : files.toList()) {
                    if (Files.getLastModifiedTime(file).toInstant().isBefore(limit)) Files.deleteIfExists(file);
                }
            } catch (IOException e) {
                // 다음 실행 때 다시 정리한다.
            }
        }
    }
}
