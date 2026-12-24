package com.example.trackingdiary;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.mapsforge.core.model.Tag;
import org.mapsforge.map.rendertheme.rule.RenderThemeHandler;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * Mapsforge 렌더 테마(XML)에서 고르고 맞추는 데 필요한 내용만 읽은 것.
 *
 * @param styles       고를 수 있는 스타일의 id와 이름. 없으면 빈 목록
 * @param defaultStyle 처음 쓸 스타일 id. 없으면 null
 * @param drawn        선이나 면으로 그리는 태그. 키마다 값의 집합이고, 모든 값이면 "*"
 */
record ThemeFile(Path file, Map<String, String> styles, String defaultStyle,
                 Map<String, Set<String>> drawn) {
    private record Rule(List<String> keys, List<String> values, int minZoom, int maxZoom, String category) {}

    /** 테마의 스타일 또는 스타일에 딸린 항목. */
    private record Layer(Set<String> categories, List<String> overlays, boolean enabled) {}

    /** 산행 경로를 볼 때 흔히 쓰는 배율. 이 배율에서 그리지 않는 규칙은 세지 않는다. */
    private static final int ZOOM = 15;
    private static final int SEARCH_DEPTH = 3;
    private static final int MAX_VISITS = 20_000;
    private static final long MAX_BYTES = 10_000_000;

    static ThemeFile read(Path file) throws IOException {
        Map<String, String> styles = new LinkedHashMap<>();
        Map<String, Set<String>> drawn = new HashMap<>();
        Deque<Rule> rules = new ArrayDeque<>();
        Map<String, Layer> layers = new HashMap<>();
        Layer layer = null;
        Set<String> enabled = null;
        String defaultStyle = null, language = null, style = null;
        boolean rootSeen = false;
        try (InputStream in = Files.newInputStream(file)) {
            // 문법이 조금 틀린 테마도 쓰이므로 Mapsforge와 같은 너그러운 파서로 읽는다.
            XmlPullParser xml = RenderThemeHandler.getXmlPullParserFactory().newPullParser();
            xml.setInput(in, null);
            for (int event = xml.next(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
                if (event == XmlPullParser.END_TAG && xml.getName().equals("rule")) rules.pop();
                if (event == XmlPullParser.END_TAG && xml.getName().equals("stylemenu")) {
                    enabled = enabled(layers, defaultStyle);
                }
                if (event != XmlPullParser.START_TAG) continue;
                String tag = xml.getName();
                if (!rootSeen && !tag.equals("rendertheme")) throw new IOException("Mapsforge 테마 파일이 아닙니다.");
                rootSeen = true;
                switch (tag) {
                    case "stylemenu" -> {
                        defaultStyle = xml.getAttributeValue(null, "defaultvalue");
                        language = xml.getAttributeValue(null, "defaultlang");
                    }
                    case "layer" -> {
                        // visible인 것만 고르는 스타일이고, 나머지는 스타일에 딸린 부품이다.
                        style = "true".equals(xml.getAttributeValue(null, "visible")) ? xml.getAttributeValue(null, "id") : null;
                        if (style != null) styles.put(style, style);
                        layer = new Layer(new HashSet<>(), new ArrayList<>(),
                                "true".equals(xml.getAttributeValue(null, "enabled")));
                        Layer parent = layers.get(xml.getAttributeValue(null, "parent"));
                        if (parent != null) {
                            layer.categories.addAll(parent.categories);
                            layer.overlays.addAll(parent.overlays);
                        }
                        layers.put(xml.getAttributeValue(null, "id"), layer);
                    }
                    case "cat" -> {
                        if (layer != null) layer.categories.add(xml.getAttributeValue(null, "id"));
                    }
                    case "overlay" -> {
                        if (layer != null) layer.overlays.add(xml.getAttributeValue(null, "id"));
                    }
                    case "name" -> {
                        String lang = xml.getAttributeValue(null, "lang"), name = xml.getAttributeValue(null, "value");
                        if (style == null || name == null) break;
                        boolean unnamed = styles.get(style).equals(style);
                        if ("ko".equals(lang) || unnamed && lang != null && lang.equals(language)) styles.put(style, name);
                    }
                    case "rule" -> rules.push(new Rule(split(xml.getAttributeValue(null, "k")),
                            split(xml.getAttributeValue(null, "v")), number(xml.getAttributeValue(null, "zoom-min"), 0),
                            number(xml.getAttributeValue(null, "zoom-max"), 127),
                            xml.getAttributeValue(null, "cat")));
                    case "line", "area" -> addDrawn(drawn, rules, xml.getAttributeValue(null, "cat"), enabled);
                    default -> { }
                }
            }
        } catch (XmlPullParserException | RuntimeException e) {
            throw new IOException("테마 파일을 읽지 못했습니다.", e);
        }
        return new ThemeFile(file, styles, styles.containsKey(defaultStyle) ? defaultStyle : null, drawn);
    }

    private static List<String> split(String list) {
        return list == null ? List.of("*") : List.of(list.split("\\|"));
    }

    private static int number(String s, int otherwise) {
        try {
            return s == null ? otherwise : Integer.parseInt(s.strip());
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    /**
     * 규칙을 모두 만족해야 그려진다. 다른 태그도 함께 있어야 하는 규칙은 흔한 길에는 쓰이지 않으므로,
     * 태그 하나만으로 그려지는 것만 센다.
     */
    private static void addDrawn(Map<String, Set<String>> drawn, Deque<Rule> rules, String category, Set<String> enabled) {
        if (!isEnabled(category, enabled)) return;
        Set<String> keys = null;
        List<String> values = List.of();
        for (Rule rule : rules) { // 안쪽부터
            if (ZOOM < rule.minZoom || ZOOM > rule.maxZoom || !isEnabled(rule.category, enabled)) return;
            // "~"는 그 태그가 없을 때라는 뜻이라 조건이 되지 않는다.
            if (rule.keys.contains("*") || rule.values.contains("~")) continue;
            if (keys == null) {
                keys = new HashSet<>(rule.keys);
                values = rule.values;
            } else {
                keys.retainAll(rule.keys);
                if (values.contains("*")) values = rule.values;
            }
        }
        if (keys == null) return;
        for (String key : keys) drawn.computeIfAbsent(key, k -> new HashSet<>()).addAll(values);
    }

    private static boolean isEnabled(String category, Set<String> enabled) {
        return category == null || enabled == null || enabled.contains(category);
    }

    /** 스타일이 켜는 항목. 스타일이 없는 테마면 null(모두 켬). */
    private static Set<String> enabled(Map<String, Layer> layers, String style) {
        Layer layer = style == null ? null : layers.get(style);
        if (layer == null) return null;
        Set<String> result = new HashSet<>(layer.categories);
        for (String id : layer.overlays) {
            Layer overlay = layers.get(id);
            if (overlay != null && overlay.enabled) result.addAll(overlay.categories);
        }
        return result;
    }

    String name() {
        return file.getFileName().toString().replaceFirst("(?i)\\.xml$", "");
    }

    /**
     * 이 테마가 지도의 길과 지형을 얼마나 그릴 줄 아는지(0~1).
     *
     * @param tags 지도 파일 머리말에 적힌 선과 면의 태그. 많이 나오는 순서로 적혀 있어 앞일수록 크게 친다.
     */
    double matches(List<Tag> tags) {
        double matched = 0, all = 0;
        for (int i = 0; i < tags.size(); i++) {
            Tag tag = tags.get(i);
            double weight = (tag.key.equals("highway") ? 3.0 : 1.0) / (i + 10); // 길이 안 보이면 산행 지도로 쓸 수 없다.
            all += weight;
            Set<String> values = drawn.get(tag.key);
            if (values != null && (values.contains("*") || values.contains(tag.value))) matched += weight;
        }
        return all == 0 ? 0 : matched / all;
    }

    /** 지도에 가장 잘 맞는 테마. 똑같이 맞으면 나중에 고친 것. 하나도 맞지 않으면 null. */
    static ThemeFile best(List<ThemeFile> themes, List<Tag> tags) {
        ThemeFile best = null;
        double record = 0;
        for (ThemeFile theme : themes) {
            double score = theme.matches(tags);
            if (score > record || best != null && score == record && theme.modified() > best.modified()) {
                best = theme;
                record = score;
            }
        }
        return best;
    }

    private long modified() {
        return file.toFile().lastModified();
    }

    /** 지도와 같은 폴더와 그 아래에 있는 테마를 모두 찾는다. */
    static List<ThemeFile> near(Path map) {
        List<ThemeFile> found = new ArrayList<>();
        int[] visits = {0};
        try {
            Files.walkFileTree(map.toAbsolutePath().getParent(), EnumSet.noneOf(java.nio.file.FileVisitOption.class),
                    SEARCH_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (++visits[0] > MAX_VISITS) return FileVisitResult.TERMINATE;
                    if (attributes.isRegularFile() && attributes.size() < MAX_BYTES
                            && file.toString().toLowerCase().endsWith(".xml")) {
                        try {
                            found.add(read(file));
                        } catch (IOException e) {
                            // 테마가 아닌 XML이다.
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    return FileVisitResult.CONTINUE; // 읽을 권한이 없는 폴더는 건너뛴다.
                }
            });
        } catch (IOException e) {
            // 찾은 데까지만 쓴다.
        }
        return found;
    }
}
