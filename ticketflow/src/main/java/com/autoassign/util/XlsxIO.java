package com.autoassign.util;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Minimal Excel (.xlsx) reader and writer in core Java (java.util.zip + the JDK XML parser), no extra library.
 * Reader: first sheet of the workbook, every row as a list of text cells (empty cells = "").
 * Writer: a one sheet workbook (bold header row, optional priority drop-down) used for the download template.
 */
public final class XlsxIO {

    private XlsxIO() { }

    // ------------------------------------------------------------------ read

    /** Rows of the first worksheet. Throws IllegalArgumentException when the bytes are not a readable .xlsx file. */
    public static List<List<String>> read(byte[] xlsx) {
        Map<String, byte[]> parts = new HashMap<String, byte[]>();
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(xlsx))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                String name = e.getName();
                if (e.isDirectory()) continue;
                if (name.equals("xl/sharedStrings.xml") || name.equals("xl/workbook.xml")
                        || name.equals("xl/_rels/workbook.xml.rels") || name.startsWith("xl/worksheets/")) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    long total = 0;
                    while ((n = zin.read(buf)) > 0) {
                        total += n;
                        if (total > 50L * 1024 * 1024) throw new IllegalArgumentException("The Excel file is too large");
                        bos.write(buf, 0, n);
                    }
                    parts.put(name, bos.toByteArray());
                }
            }
        } catch (IOException ex) {
            throw new IllegalArgumentException("This is not a valid .xlsx file");
        }
        if (parts.isEmpty()) throw new IllegalArgumentException("This is not a valid .xlsx file (save it as Excel Workbook .xlsx)");

        try {
            List<String> shared = readSharedStrings(parts.get("xl/sharedStrings.xml"));
            String sheetPath = firstSheetPath(parts);
            byte[] sheet = parts.get(sheetPath);
            if (sheet == null) throw new IllegalArgumentException("The Excel file has no sheet");
            return readSheet(sheet, shared);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("The Excel file could not be read: " + ex.getMessage());
        }
    }

    private static DocumentBuilder builder() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(false);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        return f.newDocumentBuilder();
    }

    private static Document parse(byte[] xml) throws Exception {
        return builder().parse(new InputSource(new ByteArrayInputStream(xml)));
    }

    private static String firstSheetPath(Map<String, byte[]> parts) throws Exception {
        byte[] wb = parts.get("xl/workbook.xml");
        byte[] rels = parts.get("xl/_rels/workbook.xml.rels");
        if (wb != null && rels != null) {
            Document w = parse(wb);
            NodeList sheets = w.getElementsByTagName("sheet");
            if (sheets.getLength() > 0) {
                String rid = ((Element) sheets.item(0)).getAttribute("r:id");
                Document r = parse(rels);
                NodeList rl = r.getElementsByTagName("Relationship");
                for (int i = 0; i < rl.getLength(); i++) {
                    Element rel = (Element) rl.item(i);
                    if (rid.equals(rel.getAttribute("Id"))) {
                        String target = rel.getAttribute("Target");
                        if (target.startsWith("/")) target = target.substring(1);
                        else target = "xl/" + target;
                        if (parts.containsKey(target)) return target;
                    }
                }
            }
        }
        String best = null; // fallback: lowest numbered sheetN.xml
        for (String name : parts.keySet()) {
            if (name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml") && (best == null || name.compareTo(best) < 0)) best = name;
        }
        if (best == null) throw new IllegalArgumentException("The Excel file has no sheet");
        return best;
    }

    private static List<String> readSharedStrings(byte[] xml) throws Exception {
        List<String> out = new ArrayList<String>();
        if (xml == null) return out;
        Document d = parse(xml);
        NodeList si = d.getElementsByTagName("si");
        for (int i = 0; i < si.getLength(); i++) out.add(textOf((Element) si.item(i)));
        return out;
    }

    /** All <t> text inside the element (rich text runs are joined, phonetic <rPh> text is skipped). */
    private static String textOf(Element e) {
        StringBuilder sb = new StringBuilder();
        collectText(e, sb);
        return sb.toString();
    }

    private static void collectText(Node n, StringBuilder sb) {
        NodeList kids = n.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            Node k = kids.item(i);
            if (k.getNodeType() != Node.ELEMENT_NODE) continue;
            String name = k.getNodeName();
            if (name.equals("rPh")) continue;
            if (name.equals("t")) sb.append(k.getTextContent());
            else collectText(k, sb);
        }
    }

    private static int columnIndex(String ref) {
        int col = 0;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c >= 'A' && c <= 'Z') col = col * 26 + (c - 'A' + 1);
            else if (c >= 'a' && c <= 'z') col = col * 26 + (c - 'a' + 1);
            else break;
        }
        return col - 1;
    }

    private static List<List<String>> readSheet(byte[] xml, List<String> shared) throws Exception {
        Document d = parse(xml);
        NodeList rows = d.getElementsByTagName("row");
        List<List<String>> out = new ArrayList<List<String>>();
        for (int i = 0; i < rows.getLength(); i++) {
            Element row = (Element) rows.item(i);
            List<String> cells = new ArrayList<String>();
            NodeList cs = row.getElementsByTagName("c");
            int next = 0;
            for (int j = 0; j < cs.getLength(); j++) {
                Element c = (Element) cs.item(j);
                String ref = c.getAttribute("r");
                int col = ref.isEmpty() ? next : columnIndex(ref);
                if (col < 0 || col > 200) continue;
                while (cells.size() < col) cells.add("");
                cells.add(cellValue(c, shared));
                next = col + 1;
            }
            out.add(cells);
        }
        return out;
    }

    private static String cellValue(Element c, List<String> shared) {
        String type = c.getAttribute("t");
        if ("inlineStr".equals(type)) {
            NodeList is = c.getElementsByTagName("is");
            return is.getLength() == 0 ? "" : textOf((Element) is.item(0));
        }
        NodeList vs = c.getElementsByTagName("v");
        if (vs.getLength() == 0) return "";
        String v = vs.item(0).getTextContent();
        if ("s".equals(type)) {
            try {
                int idx = Integer.parseInt(v.trim());
                return idx >= 0 && idx < shared.size() ? shared.get(idx) : "";
            } catch (NumberFormatException ex) {
                return "";
            }
        }
        if ("b".equals(type)) return "1".equals(v.trim()) ? "TRUE" : "FALSE";
        if (type.isEmpty() || "n".equals(type)) { // number: 3.0 -> 3
            try {
                double dv = Double.parseDouble(v.trim());
                if (dv == Math.rint(dv) && Math.abs(dv) < 1e15) return String.valueOf((long) dv);
            } catch (NumberFormatException ex) {
                // keep the text as it is
            }
        }
        return v;
    }

    // ------------------------------------------------------------------ write

    private static String esc(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                default: if (c >= 32 || c == '\n' || c == '\t') sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String colName(int i) {
        return String.valueOf((char) ('A' + i));
    }

    /**
     * Writes a workbook: header row (bold) + data rows. When priorityColumn >= 0 that column (from row 2 down) gets a
     * LOW / MEDIUM / HIGH / CRITICAL drop-down.
     */
    public static byte[] write(String sheetName, List<String> header, List<List<String>> rows, int[] widths, int priorityColumn) {
        StringBuilder sheet = new StringBuilder();
        sheet.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sheet.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        sheet.append("<cols>");
        for (int i = 0; i < widths.length; i++) {
            sheet.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1).append("\" width=\"")
                    .append(widths[i]).append("\" customWidth=\"1\"/>");
        }
        sheet.append("</cols><sheetData>");
        sheet.append("<row r=\"1\">");
        for (int i = 0; i < header.size(); i++) {
            sheet.append("<c r=\"").append(colName(i)).append("1\" t=\"inlineStr\" s=\"1\"><is><t>")
                    .append(esc(header.get(i))).append("</t></is></c>");
        }
        sheet.append("</row>");
        int r = 2;
        for (List<String> row : rows) {
            sheet.append("<row r=\"").append(r).append("\">");
            for (int i = 0; i < row.size(); i++) {
                String v = row.get(i);
                if (v == null || v.isEmpty()) continue;
                sheet.append("<c r=\"").append(colName(i)).append(r).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                        .append(esc(v)).append("</t></is></c>");
            }
            sheet.append("</row>");
            r++;
        }
        sheet.append("</sheetData>");
        if (priorityColumn >= 0) {
            String c = colName(priorityColumn);
            sheet.append("<dataValidations count=\"1\"><dataValidation type=\"list\" allowBlank=\"1\" showErrorMessage=\"1\" sqref=\"")
                    .append(c).append("2:").append(c).append("1000\"><formula1>\"LOW,MEDIUM,HIGH,CRITICAL\"</formula1></dataValidation></dataValidations>");
        }
        sheet.append("</worksheet>");

        String contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                + "</Types>";
        String rootRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>";
        String workbook = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                + "<sheets><sheet name=\"" + esc(sheetName) + "\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>";
        String wbRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                + "</Relationships>";
        String styles = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
                + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "</styleSheet>";

        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (ZipOutputStream zos = new ZipOutputStream(bos)) {
                put(zos, "[Content_Types].xml", contentTypes);
                put(zos, "_rels/.rels", rootRels);
                put(zos, "xl/workbook.xml", workbook);
                put(zos, "xl/_rels/workbook.xml.rels", wbRels);
                put(zos, "xl/styles.xml", styles);
                put(zos, "xl/worksheets/sheet1.xml", sheet.toString());
            }
            return bos.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Could not build the Excel file", ex);
        }
    }

    private static void put(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
