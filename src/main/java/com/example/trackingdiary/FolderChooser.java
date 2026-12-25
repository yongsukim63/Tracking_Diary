package com.example.trackingdiary;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import javax.swing.JFileChooser;

/** 파일을 고른 폴더를 종류별로 기억해, 앱을 다시 켜도 그 폴더에서 여는 창. */
class FolderChooser extends JFileChooser {
    private static final String FILE = "folders.properties";

    private final Path memory;
    private final String kind;

    /** @param root 저장 폴더
     *  @param kind 폴더를 따로 기억할 종류 */
    FolderChooser(Path root, String kind) {
        memory = root.resolve(FILE);
        this.kind = kind;
        String last = read().getProperty(kind);
        // 지워졌거나 뽑은 USB의 폴더면 기본 폴더에서 연다.
        if (last != null && new File(last).isDirectory()) setCurrentDirectory(new File(last));
    }

    private Properties read() {
        Properties folders = new Properties();
        try (Reader in = Files.newBufferedReader(memory)) {
            folders.load(in);
        } catch (IOException | IllegalArgumentException e) {
            // 아직 기억한 폴더가 없다.
        }
        return folders;
    }

    @Override
    public void approveSelection() {
        File chosen = getSelectedFile();
        File folder = chosen == null ? null : chosen.getAbsoluteFile().getParentFile();
        if (folder != null && folder.isDirectory()) remember(folder);
        super.approveSelection();
    }

    private void remember(File folder) {
        Properties folders = read();
        folders.setProperty(kind, folder.getPath());
        try {
            Files.createDirectories(memory.getParent());
            try (Writer out = Files.newBufferedWriter(memory)) {
                folders.store(out, null);
            }
        } catch (IOException e) {
            // 기억하지 못해도 파일은 고를 수 있다.
        }
    }
}
