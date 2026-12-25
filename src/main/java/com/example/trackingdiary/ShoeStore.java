package com.example.trackingdiary;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 신발 목록. 저장 폴더의 shoes.txt에 한 줄에 한 켤레씩 이름, 구입일, 사용 여부, 메모를 탭으로 나눠 적는다. */
final class ShoeStore {
    /** @param active 지금 신는 신발인지. 아니면 고르는 목록에 나오지 않는다. */
    record Shoe(String name, String bought, boolean active, String memo) {
        Shoe {
            name = clean(name);
            bought = clean(bought);
            memo = clean(memo);
        }

        private static String clean(String text) {
            return text.replaceAll("\\s+", " ").strip();
        }
    }

    /** 일지에 적힌 거리의 합과 신은 횟수. */
    record Usage(double km, int count) {
        static final Usage NONE = new Usage(0, 0);
    }

    private static final String RETIRED = "사용 안 함";

    private final Path root;
    private final Path file;
    /** 합쳐서 없앤 이름과 남긴 이름. 예전 이름이 적힌 엑셀을 가져와도 다시 나뉘지 않게 한다. */
    private final Path mergedFile;

    ShoeStore(Path root) {
        this.root = root;
        file = root.resolve("shoes.txt");
        mergedFile = root.resolve("shoes-merged.txt");
    }

    List<Shoe> load() throws IOException {
        List<Shoe> shoes = new ArrayList<>();
        if (!Files.exists(file)) return shoes;
        for (String line : Files.readAllLines(file)) {
            String[] p = line.split("\t", -1);
            if (p[0].isBlank()) continue;
            shoes.add(new Shoe(p[0], p.length > 1 ? p[1] : "", p.length < 3 || !p[2].equals(RETIRED), p.length > 3 ? p[3] : ""));
        }
        return shoes;
    }

    void save(List<Shoe> shoes) throws IOException {
        Files.createDirectories(root);
        Path temp = file.resolveSibling("shoes.txt.tmp");
        Files.writeString(temp, shoes.stream()
                .map(s -> String.join("\t", s.name, s.bought, s.active ? "사용 중" : RETIRED, s.memo) + "\n")
                .collect(Collectors.joining()));
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    /** 목록에 없는 신발을 더한다.
     *  @return 더한 이름 */
    List<String> addMissing(Collection<String> names) throws IOException {
        List<Shoe> shoes = load();
        int before = shoes.size();
        for (String name : names) {
            if (shoes.stream().noneMatch(s -> s.name.equals(name))) shoes.add(new Shoe(name, "", true, ""));
        }
        if (shoes.size() > before) save(shoes);
        return shoes.subList(before, shoes.size()).stream().map(Shoe::name).toList();
    }

    /** 합친 이름마다 지금 쓰는 이름. */
    Map<String, String> merged() throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        if (!Files.exists(mergedFile)) return result;
        for (String line : Files.readAllLines(mergedFile)) {
            String[] p = line.split("\t", -1);
            if (p.length == 2 && !p[0].isBlank() && !p[1].isBlank()) result.put(p[0], p[1]);
        }
        return result;
    }

    private void saveMerged(Map<String, String> merged) throws IOException {
        DiaryStore.write(mergedFile, merged.entrySet().stream().map(e -> e.getKey() + "\t" + e.getValue() + "\n")
                .collect(Collectors.joining()));
    }

    /** 합쳤던 이름을 다시 따로 쓴다. */
    void forgetMerged(String name) throws IOException {
        Map<String, String> merged = merged();
        if (merged.remove(name) != null) saveMerged(merged);
    }

    /** 여러 신발을 하나로 합치고 일지에 적힌 이름도 바꾼다. 도중에 실패하면 목록에 그대로 남아 다시 합칠 수 있다.
     *  @return 이름을 바꾼 일지의 수 */
    int merge(Collection<String> names, String keep) throws IOException {
        Set<String> gone = new LinkedHashSet<>(names);
        gone.remove(keep);
        int changed = 0;
        for (Path form : forms()) {
            DiaryForm read = DiaryForm.read(Files.readString(form));
            String old = read.get(DiaryForm.Field.SHOES);
            if (!gone.contains(old)) continue;
            Path text = form.resolveSibling(form.getFileName().toString().replaceFirst("\\.form$", ".txt"));
            if (Files.exists(text)) {
                String before = Files.readString(text), after = rename(before, old, keep);
                if (!after.equals(before)) DiaryStore.write(text, after);
            }
            DiaryStore.write(form, read.with(DiaryForm.Field.SHOES, keep).write());
            changed++;
        }
        Map<String, String> merged = merged();
        merged.replaceAll((from, to) -> gone.contains(to) ? keep : to);
        for (String name : gone) merged.put(name, keep);
        merged.remove(keep);
        saveMerged(merged);

        List<Shoe> shoes = load(), next = new ArrayList<>();
        List<Shoe> all = shoes.stream().filter(s -> s.name.equals(keep) || gone.contains(s.name))
                .sorted(Comparator.comparing(s -> !s.name.equals(keep))).toList(); // 남길 신발의 구입일과 메모를 먼저 쓴다.
        for (Shoe shoe : shoes) {
            if (gone.contains(shoe.name)) continue;
            next.add(!shoe.name.equals(keep) ? shoe : new Shoe(keep,
                    all.stream().map(Shoe::bought).filter(b -> !b.isEmpty()).findFirst().orElse(""),
                    all.stream().anyMatch(Shoe::active),
                    all.stream().map(Shoe::memo).filter(m -> !m.isEmpty()).distinct().collect(Collectors.joining(" / "))));
        }
        save(next);
        return changed;
    }

    /** 산행기 양식의 신발 줄에 그 이름만 적혀 있으면 바꾼다. 다른 말을 덧붙인 줄은 그대로 둔다. */
    static String rename(String text, String old, String name) {
        String gap = "[ \\t\\u00A0\\u200B\\uFEFF]*"; // 블로그에서 옮긴 글에는 보이지 않는 빈칸이 섞여 있다.
        return Pattern.compile("(?m)^(▶" + gap + "신" + gap + "발" + gap + ":" + gap + ")" + Pattern.quote(old) + "(?=" + gap + "$)")
                .matcher(text).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + name));
    }

    /** 모든 일지에서 신발별 누적 거리와 횟수를 센다. */
    Map<String, Usage> usage() throws IOException {
        Map<String, Usage> result = new HashMap<>();
        for (Path form : forms()) {
            DiaryForm read = DiaryForm.read(Files.readString(form));
            String shoes = read.get(DiaryForm.Field.SHOES);
            if (shoes.isEmpty()) continue;
            double km = read.number(DiaryForm.Field.DISTANCE);
            result.merge(shoes, new Usage(Double.isNaN(km) ? 0 : km, 1),
                    (a, b) -> new Usage(a.km + b.km, a.count + b.count));
        }
        return result;
    }

    /** 모든 일지의 입력칸 파일. */
    private List<Path> forms() throws IOException {
        List<Path> result = new ArrayList<>();
        if (!Files.isDirectory(root)) return result;
        List<Path> days;
        try (Stream<Path> files = Files.list(root)) {
            days = files.filter(f -> f.getFileName().toString().matches("\\d{4}-\\d{2}-\\d{2}")).toList();
        }
        for (Path day : days) {
            try (Stream<Path> files = Files.list(day)) {
                files.filter(f -> f.getFileName().toString().endsWith(DiaryStore.FORM)).forEach(result::add);
            }
        }
        return result;
    }
}
