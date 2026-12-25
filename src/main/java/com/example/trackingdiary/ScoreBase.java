package com.example.trackingdiary;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Properties;

/**
 * 이미 정해진 행산 점수. 그 뒤의 일지만 식으로 세어 여기에 더한다. 저장 폴더의 score-base.properties에 둔다.
 *
 * @param until  점수를 정해 둔 마지막 날. 정해 두지 않았으면 LocalDate.MIN
 * @param notice 그날까지의 공지점수
 * @param hike   그날까지의 산행점수
 */
record ScoreBase(LocalDate until, int notice, int hike) {
    static final String FILE = "score-base.properties";
    static final ScoreBase NONE = new ScoreBase(LocalDate.MIN, 0, 0);

    static ScoreBase load(Path root) throws IOException {
        Path file = root.resolve(FILE);
        if (!Files.exists(file)) return NONE;
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(file)) {
            p.load(in);
            return new ScoreBase(LocalDate.parse(p.getProperty("until", "").strip()),
                    Integer.parseInt(p.getProperty("notice", "").strip()), Integer.parseInt(p.getProperty("hike", "").strip()));
        } catch (DateTimeException | IllegalArgumentException e) {
            // 틀린 점수를 세지 않도록 알린다.
            throw new IOException(FILE + "의 until(날짜), notice, hike(점수)를 읽을 수 없습니다.", e);
        }
    }

    /** 정해 둔 점수에 더해야 하는 날인지. 아니면 처음부터 식으로 센다. */
    boolean covers(LocalDate date) {
        return date.isAfter(until);
    }
}
