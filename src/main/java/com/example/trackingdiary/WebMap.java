package com.example.trackingdiary;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.Writer;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 네이버 지도와 카카오맵. 두 지도는 발급받은 키와 웹용 공식 SDK로만 쓸 수 있어,
 * 이 PC에서만 접속되는 페이지를 만들고 브라우저로 연다.
 */
final class WebMap {
    enum Provider {
        NAVER("네이버 지도"), KAKAO("카카오맵");

        final String label;

        Provider(String label) {
            this.label = label;
        }

        String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** 키를 발급받을 때 이 포트가 들어간 주소를 등록하므로 바꾸면 안 된다. */
    static final int PORT = 8765;
    static final String ORIGIN = "http://localhost:" + PORT;

    private final Path keyFile;
    private final Map<Provider, String> keys = new EnumMap<>(Provider.class);
    private final Map<String, byte[]> pages = new ConcurrentHashMap<>();
    private HttpServer server;

    WebMap(Path keyFile) {
        this.keyFile = keyFile;
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(keyFile)) {
            p.load(in);
        } catch (IOException | IllegalArgumentException e) {
            // 아직 키를 저장한 적이 없다.
        }
        for (Provider provider : Provider.values()) keys.put(provider, p.getProperty(provider.id(), ""));
    }

    String key(Provider provider) {
        return keys.get(provider);
    }

    static boolean isValidKey(String key) {
        return key.matches("[A-Za-z0-9_-]+");
    }

    void saveKeys(Map<Provider, String> next) throws IOException {
        keys.putAll(next);
        Properties p = new Properties();
        keys.forEach((provider, key) -> p.setProperty(provider.id(), key));
        Files.createDirectories(keyFile.getParent());
        try (Writer out = Files.newBufferedWriter(keyFile)) {
            p.store(out, null);
        }
    }

    /** 궤적을 그린 페이지를 준비하고 그 주소를 돌려준다. */
    URI prepare(Provider provider, String title, List<TrackPath> tracks) throws IOException {
        pages.put("/" + provider.id(), page(provider, key(provider), title, tracks).getBytes(StandardCharsets.UTF_8));
        start();
        return URI.create(ORIGIN + "/" + provider.id());
    }

    private synchronized void start() throws IOException {
        if (server != null) return;
        try {
            // 다른 PC에서는 접속할 수 없게 루프백 주소에만 연다.
            HttpServer created = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 0);
            created.createContext("/", this::handle);
            created.start();
            server = created;
        } catch (BindException e) {
            throw new IOException(PORT + "번 포트를 다른 프로그램이 쓰고 있습니다. 이 앱이 두 개 떠 있지 않은지 확인해 주세요.", e);
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            // 다른 이름으로 이 서버를 가리켜 기록을 읽어 가는 웹사이트(DNS rebinding)를 막는다.
            boolean local = ("localhost:" + PORT).equals(exchange.getRequestHeaders().getFirst("Host"));
            byte[] page = pages.get(exchange.getRequestURI().getPath());
            if (!local || page == null || !exchange.getRequestMethod().equals("GET")) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.sendResponseHeaders(200, page.length);
            exchange.getResponseBody().write(page);
        }
    }

    static String page(Provider provider, String key, String title, List<TrackPath> tracks) throws IOException {
        if (!isValidKey(key)) throw new IOException(provider.label + " 키를 먼저 입력해 주세요.");
        String template;
        try (InputStream in = WebMap.class.getResourceAsStream("/webmap.html")) {
            if (in == null) throw new IOException("webmap.html이 없습니다.");
            template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String safeTitle = title.replace("&", "&amp;").replace("<", "&lt;");
        // 제목이나 지점 이름에 자리표시자가 들어 있어도 다시 바뀌지 않도록 사용자 글은 마지막에 넣는다.
        String[] head = template.replace("__PROVIDER__", provider.id()).replace("__KEY__", key).split("__TITLE__|__TRACKS__");
        return head[0] + safeTitle + head[1] + json(tracks) + head[2];
    }

    private static String json(List<TrackPath> tracks) {
        StringBuilder s = new StringBuilder("[");
        for (TrackPath track : tracks) {
            if (s.length() > 1) s.append(',');
            s.append("{\"segments\":[");
            for (int i = 0; i < track.segments().size(); i++) {
                s.append(i == 0 ? "[" : ",[");
                String comma = "";
                for (double[] p : track.segments().get(i)) {
                    s.append(comma).append('[').append(p[0]).append(',').append(p[1]).append(']');
                    comma = ",";
                }
                s.append(']');
            }
            s.append("],\"waypoints\":[");
            String comma = "";
            for (TrackPath.Place w : track.waypoints()) {
                s.append(comma).append('[').append(quote(w.name())).append(',')
                        .append(w.lat()).append(',').append(w.lon()).append(']');
                comma = ",";
            }
            s.append("]}");
        }
        return s.append(']').toString();
    }

    /** 스크립트 안에 넣어도 안전한 문자열. {@code </script>}로 빠져나갈 수 없게 {@code <}도 바꾼다. */
    private static String quote(String text) {
        StringBuilder s = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            if (c < 0x20 || c == '"' || c == '\\' || c == '<' || c == 0x2028 || c == 0x2029) {
                s.append(String.format("\\u%04x", (int) c));
            } else {
                s.append(c);
            }
        }
        return s.append('"').toString();
    }
}
