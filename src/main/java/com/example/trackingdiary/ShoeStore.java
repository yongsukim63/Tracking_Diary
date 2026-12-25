package com.example.trackingdiary;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    ShoeStore(Path root) {
        this.root = root;
        file = root.resolve("shoes.txt");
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

    /** 모든 일지에서 신발별 누적 거리와 횟수를 센다. */
    Map<String, Usage> usage() throws IOException {
        Map<String, Usage> result = new HashMap<>();
        if (!Files.isDirectory(root)) return result;
        List<Path> days;
        try (Stream<Path> files = Files.list(root)) {
            days = files.filter(f -> f.getFileName().toString().matches("\\d{4}-\\d{2}-\\d{2}")).toList();
        }
        for (Path day : days) {
            List<Path> forms;
            try (Stream<Path> files = Files.list(day)) {
                forms = files.filter(f -> f.getFileName().toString().endsWith(DiaryStore.FORM)).toList();
            }
            for (Path form : forms) {
                DiaryForm read = DiaryForm.read(Files.readString(form));
                String shoes = read.get(DiaryForm.Field.SHOES);
                if (shoes.isEmpty()) continue;
                double km = read.number(DiaryForm.Field.DISTANCE);
                result.merge(shoes, new Usage(Double.isNaN(km) ? 0 : km, 1),
                        (a, b) -> new Usage(a.km + b.km, a.count + b.count));
            }
        }
        return result;
    }
}
