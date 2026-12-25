package com.example.trackingdiary;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** 엑셀 통합 문서(.xlsx)에서 이 앱에 필요한 값만 읽고 쓴다. */
final class ExcelFile {
    /** 엑셀 칸 하나에 들어가는 최대 글자 수. */
    static final int MAX_TEXT = 32_767;

    enum Style { NORMAL, DATE, MINUTES, SECONDS, HEADER }

    /** @param number 수로 저장된 칸인지. 날짜와 시각도 수다. */
    record Cell(String value, boolean number, Style style) {
        static Cell text(String value) {
            return new Cell(value, false, Style.NORMAL);
        }

        static Cell number(double value, Style style) {
            return new Cell(java.math.BigDecimal.valueOf(value).toPlainString(), true, style);
        }
    }

    /** @param rows 줄마다 열 번호(0부터)와 값. 빈칸은 없다. */
    record Sheet(String name, List<Map<Integer, Cell>> rows) {}

    /** @param from1904 날짜를 1904년부터 세는 파일인지 */
    record Book(List<Sheet> sheets, boolean from1904) {}

    private static final Pattern ESCAPED = Pattern.compile("_x([0-9A-Fa-f]{4})_");
    private static final String MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String RELATIONS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    private ExcelFile() {}

    static Book read(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            Map<String, String> targets = new HashMap<>();
            each(zip, "xl/_rels/workbook.xml.rels", xml -> {
                if (xml.getLocalName().equals("Relationship")) {
                    targets.put(xml.getAttributeValue(null, "Id"), xml.getAttributeValue(null, "Target"));
                }
            });
            Map<String, String> sheets = new LinkedHashMap<>();
            boolean[] from1904 = {false};
            each(zip, "xl/workbook.xml", xml -> {
                if (xml.getLocalName().equals("workbookPr")) {
                    String value = xml.getAttributeValue(null, "date1904");
                    from1904[0] = "1".equals(value) || "true".equals(value);
                } else if (xml.getLocalName().equals("sheet")) {
                    String id = xml.getAttributeValue(RELATIONS, "id");
                    if (targets.containsKey(id)) sheets.put(xml.getAttributeValue(null, "name"), targets.get(id));
                }
            });
            if (sheets.isEmpty()) throw new IOException("엑셀 통합 문서(.xlsx)가 아닙니다.");
            List<String> shared = sharedStrings(zip);
            List<Sheet> result = new ArrayList<>();
            for (var e : sheets.entrySet()) {
                String path = e.getValue().startsWith("/") ? e.getValue().substring(1) : "xl/" + e.getValue();
                if (path.contains("worksheets/")) result.add(new Sheet(e.getKey(), rows(zip, path, shared)));
            }
            return new Book(result, from1904[0]);
        } catch (ZipException e) {
            throw new IOException("엑셀 통합 문서(.xlsx)로 읽을 수 없습니다. 예전 형식(.xls)이나 암호가 걸린 파일이면 "
                    + "엑셀에서 암호 없는 .xlsx로 다시 저장해 주세요.", e);
        } catch (XMLStreamException | IllegalArgumentException | IndexOutOfBoundsException e) {
            throw new IOException("엑셀 파일 내용이 손상되어 읽지 못했습니다.", e);
        }
    }

    private interface Visitor {
        void start(XMLStreamReader xml) throws XMLStreamException;
    }

    private static XMLStreamReader open(InputStream in) throws XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        // 외부에서 받은 파일이므로 DTD와 외부 엔티티를 막는다.
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        return factory.createXMLStreamReader(in);
    }

    private static void each(ZipFile zip, String name, Visitor visitor) throws IOException, XMLStreamException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) return;
        try (InputStream in = zip.getInputStream(entry)) {
            XMLStreamReader xml = open(in);
            while (xml.hasNext()) if (xml.next() == XMLStreamConstants.START_ELEMENT) visitor.start(xml);
        }
    }

    private static List<String> sharedStrings(ZipFile zip) throws IOException, XMLStreamException {
        List<String> result = new ArrayList<>();
        each(zip, "xl/sharedStrings.xml", xml -> {
            if (xml.getLocalName().equals("si")) result.add(text(xml, "si"));
        });
        return result;
    }

    /** 안에 든 t 요소의 글을 잇는다. 발음 표기(rPh)는 뺀다. */
    private static String text(XMLStreamReader xml, String end) throws XMLStreamException {
        StringBuilder text = new StringBuilder();
        boolean phonetic = false;
        while (xml.hasNext()) {
            int event = xml.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                if (xml.getLocalName().equals("rPh")) phonetic = true;
                else if (xml.getLocalName().equals("t") && !phonetic) text.append(xml.getElementText());
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                if (xml.getLocalName().equals("rPh")) phonetic = false;
                else if (xml.getLocalName().equals(end)) break;
            }
        }
        return ESCAPED.matcher(text).replaceAll(m ->
                Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(m.group(1), 16))));
    }

    private static List<Map<Integer, Cell>> rows(ZipFile zip, String path, List<String> shared)
            throws IOException, XMLStreamException {
        List<Map<Integer, Cell>> rows = new ArrayList<>();
        int[] next = {0};
        each(zip, path, xml -> {
            if (xml.getLocalName().equals("row")) {
                rows.add(new TreeMap<>());
                next[0] = 0;
            } else if (xml.getLocalName().equals("c") && !rows.isEmpty()) {
                String at = xml.getAttributeValue(null, "r"), type = xml.getAttributeValue(null, "t");
                int column = at == null ? next[0] : column(at);
                next[0] = column + 1;
                String value = null;
                while (xml.hasNext()) {
                    int event = xml.next();
                    if (event == XMLStreamConstants.END_ELEMENT && xml.getLocalName().equals("c")) break;
                    if (event != XMLStreamConstants.START_ELEMENT) continue;
                    if (xml.getLocalName().equals("v")) value = xml.getElementText();
                    else if (xml.getLocalName().equals("is")) value = text(xml, "is");
                }
                if (value == null || value.isEmpty() || "e".equals(type)) return;
                if ("s".equals(type)) value = shared.get(Integer.parseInt(value.strip()));
                boolean number = type == null || type.equals("n");
                rows.get(rows.size() - 1).put(column, new Cell(value, number, Style.NORMAL));
            }
        });
        return rows;
    }

    private static int column(String reference) {
        int column = 0;
        for (int i = 0; i < reference.length() && Character.isLetter(reference.charAt(i)); i++) {
            column = column * 26 + reference.charAt(i) - 'A' + 1;
        }
        return column - 1;
    }

    private static String columnName(int column) {
        return (column >= 26 ? columnName(column / 26 - 1) : "") + (char) ('A' + column % 26);
    }

    /** 첫 줄이 제목인 표 하나를 저장한다. null인 칸은 비운다. */
    static void write(Path file, String sheet, int[] widths, List<List<Cell>> rows) throws IOException {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            try (OutputStream out = Files.newOutputStream(temp); ZipOutputStream zip = new ZipOutputStream(out)) {
                String head = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
                String types = "application/vnd.openxmlformats-officedocument.spreadsheetml.";
                put(zip, "[Content_Types].xml", head
                        + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                        + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                        + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                        + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"" + types + "sheet.main+xml\"/>"
                        + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"" + types + "worksheet+xml\"/>"
                        + "<Override PartName=\"/xl/styles.xml\" ContentType=\"" + types + "styles+xml\"/></Types>");
                String rels = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">";
                put(zip, "_rels/.rels", head + rels + "<Relationship Id=\"rId1\" Type=\"" + RELATIONS
                        + "/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
                put(zip, "xl/_rels/workbook.xml.rels", head + rels + "<Relationship Id=\"rId1\" Type=\"" + RELATIONS
                        + "/worksheet\" Target=\"worksheets/sheet1.xml\"/><Relationship Id=\"rId2\" Type=\"" + RELATIONS
                        + "/styles\" Target=\"styles.xml\"/></Relationships>");
                put(zip, "xl/workbook.xml", head + "<workbook xmlns=\"" + MAIN + "\" xmlns:r=\"" + RELATIONS
                        + "\"><sheets><sheet name=\"" + escape(sheet) + "\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
                put(zip, "xl/styles.xml", head + styles());
                put(zip, "xl/worksheets/sheet1.xml", head + sheet(widths, rows));
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    /** cellXfs의 순서는 {@link Style}과 같다. */
    private static String styles() {
        String xf = "<xf numFmtId=\"%d\" fontId=\"%d\" fillId=\"%d\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\" "
                + "applyFont=\"1\" applyFill=\"1\" applyAlignment=\"1\"><alignment vertical=\"%s\"/></xf>";
        String font = "<sz val=\"11\"/><name val=\"맑은 고딕\"/><family val=\"2\"/>";
        return "<styleSheet xmlns=\"" + MAIN + "\"><numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"yyyy\\-mm\\-dd\"/></numFmts>"
                + "<fonts count=\"2\"><font>" + font + "</font><font><b/>" + font + "</font></fonts>"
                + "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>"
                + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFE6F2EC\"/></patternFill></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"5\">" + xf.formatted(0, 0, 0, "top") + xf.formatted(164, 0, 0, "top")
                + xf.formatted(20, 0, 0, "top") + xf.formatted(21, 0, 0, "top") + xf.formatted(0, 1, 2, "center")
                + "</cellXfs></styleSheet>";
    }

    private static String sheet(int[] widths, List<List<Cell>> rows) {
        StringBuilder x = new StringBuilder("<worksheet xmlns=\"" + MAIN + "\"><sheetViews><sheetView workbookViewId=\"0\">"
                + "<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>"
                + "<sheetFormatPr defaultRowHeight=\"16.5\"/><cols>");
        for (int i = 0; i < widths.length; i++) {
            x.append("<col min=\"%d\" max=\"%d\" width=\"%d\" customWidth=\"1\"/>".formatted(i + 1, i + 1, widths[i]));
        }
        x.append("</cols><sheetData>");
        for (int r = 0; r < rows.size(); r++) {
            // 여러 줄짜리 훈련내용이 줄을 높이지 않게 높이를 정해 둔다.
            x.append("<row r=\"").append(r + 1).append("\" ht=\"16.5\" customHeight=\"1\">");
            List<Cell> row = rows.get(r);
            for (int c = 0; c < row.size(); c++) {
                Cell cell = row.get(c);
                if (cell == null || cell.value.isEmpty()) continue;
                x.append("<c r=\"").append(columnName(c)).append(r + 1).append("\" s=\"").append(cell.style.ordinal()).append('"');
                if (cell.number) x.append("><v>").append(cell.value).append("</v></c>");
                else x.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(escape(cell.value)).append("</t></is></c>");
            }
            x.append("</row>");
        }
        return x.append("</sheetData><autoFilter ref=\"A1:").append(columnName(widths.length - 1)).append(Math.max(1, rows.size()))
                .append("\"/></worksheet>").toString();
    }

    private static String escape(String text) {
        // 글에 엑셀의 문자 표기(_x000D_ 꼴)가 그대로 들어 있으면 다른 글자로 바뀌지 않게 한다.
        String safe = ESCAPED.matcher(text).replaceAll("_x005F_x$1_").replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]", "");
        return safe.replace("\r", "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
