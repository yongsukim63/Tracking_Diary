package com.example.trackingdiary;

import com.example.trackingdiary.DiaryForm.Field;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** 모든 일지에서 낱말을 찾는다. 한 번 읽어 두고 검색어가 바뀔 때마다 다시 거른다. */
final class JournalSearch {
    /** 글에서 찾은 낱말의 앞뒤로 보여 줄 글자 수. */
    private static final int BEFORE = 15, AFTER = 70;

    /**
     * 일지 한 건.
     *
     * @param file 일지의 파일. 하루 일기면 null
     * @param all  검색할 글을 모두 이은 것
     */
    record Entry(LocalDate date, Path file, String name, DiaryForm form, String text, String all) {
        static Entry of(LocalDate date, DiaryStore.Track journal) {
            DiaryForm form = journal.form();
            Path file = journal.file();
            String fileName = file == null || DiaryStore.isNote(file) ? "" : journal.fileName();
            StringBuilder all = new StringBuilder(date + "\n" + fileName + "\n" + journal.text());
            for (Field field : Field.values()) {
                // "공지"를 찾을 때 공지가 아닌 일지까지 나오지 않게 한다.
                if (!form.shown(field).equals("비공지")) all.append('\n').append(form.shown(field));
            }
            String name = form.get(Field.NAME).isEmpty() ? fileName.isEmpty() ? "하루 일기" : fileName : form.get(Field.NAME);
            return new Entry(date, file, name, form, journal.text(), plain(all.toString()));
        }

        /** 운동명과 장소 말고 다른 데서 찾은 낱말이 있으면 그 앞뒤의 글. 없으면 빈 글. */
        String excerpt(String query) {
            String seen = plain(name + "\n" + form.get(Field.PLACE) + "\n" + date);
            for (String word : words(query)) {
                if (seen.contains(word)) continue;
                String found = around(text, word);
                if (!found.isEmpty()) return found;
                for (Field field : Field.values()) {
                    if (plain(form.shown(field)).contains(word)) return field.label + ": " + around(form.shown(field), word);
                }
            }
            return "";
        }
    }

    private JournalSearch() {}

    /** 모든 일지를 최근 것부터 읽는다. GPX는 분석하지 않는다. */
    static List<Entry> load(DiaryStore store) throws IOException {
        List<LocalDate> dates = new ArrayList<>(store.dates());
        Collections.reverse(dates);
        try { // 작은 파일이 많아 여러 날짜를 함께 읽는다.
            return dates.parallelStream().flatMap(date -> {
                try {
                    return store.journals(date, form -> true).stream().map(journal -> Entry.of(date, journal));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }).toList();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    /** 띄어 쓴 낱말이 모두 들어 있는 일지. 찾을 낱말이 없으면 빈 목록. */
    static List<Entry> find(List<Entry> entries, String query) {
        List<String> words = words(query);
        return words.isEmpty() ? List.of() : entries.stream().filter(e -> words.stream().allMatch(e.all::contains)).toList();
    }

    private static List<String> words(String query) {
        return Arrays.stream(plain(query).split("\\s+")).filter(w -> !w.isEmpty()).toList();
    }

    /** 대문자와 소문자, 한글을 풀어 쓴 파일 이름을 가리지 않게 한다. */
    private static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    private static String around(String text, String word) {
        String line = Normalizer.normalize(text, Normalizer.Form.NFC).replaceAll("\\s+", " ").strip();
        int at = line.toLowerCase(Locale.ROOT).indexOf(word);
        if (at < 0) return "";
        int from = Math.max(0, at - BEFORE), to = Math.min(line.length(), at + word.length() + AFTER);
        return (from > 0 ? "…" : "") + line.substring(from, to) + (to < line.length() ? "…" : "");
    }
}
