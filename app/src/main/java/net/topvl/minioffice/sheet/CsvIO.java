package net.topvl.minioffice.sheet;

import net.topvl.minioffice.core.Util;
import net.topvl.minioffice.sheet.Model.Cell;
import net.topvl.minioffice.sheet.Model.Sheet;
import net.topvl.minioffice.sheet.Model.Workbook;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** CSV / TSV import and export. */
public final class CsvIO {
    private CsvIO() {
    }

    public static char detect(String text) {
        int end = text.indexOf('\n');
        String line = end < 0 ? text : text.substring(0, end);
        int comma = 0, semi = 0, tab = 0;
        boolean q = false;
        for (char c : line.toCharArray()) {
            if (c == '"') q = !q;
            if (q) continue;
            if (c == ',') comma++;
            else if (c == ';') semi++;
            else if (c == '\t') tab++;
        }
        if (tab > comma && tab > semi) return '\t';
        if (semi > comma) return ';';
        return ',';
    }

    public static Workbook read(byte[] data, String sheetName, char delim) {
        String text = Util.decodeText(data);
        if (delim == 0) delim = detect(text);
        Workbook wb = new Workbook();
        Sheet sh = new Sheet(sheetName);
        wb.sheets.add(sh);
        int row = 0, col = 0;
        StringBuilder f = new StringBuilder();
        boolean q = false, any = false;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (q) {
                if (c == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') {
                        f.append('"');
                        i++;
                    } else q = false;
                } else f.append(c);
                continue;
            }
            if (c == '"' && f.length() == 0) {
                q = true;
                any = true;
            } else if (c == delim) {
                put(sh, row, col++, f.toString());
                f.setLength(0);
                any = true;
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') i++;
                if (any || f.length() > 0) put(sh, row, col, f.toString());
                f.setLength(0);
                row++;
                col = 0;
                any = false;
            } else {
                f.append(c);
                any = true;
            }
        }
        if (any || f.length() > 0) put(sh, row, col, f.toString());
        wb.markLoaded();
        return wb;
    }

    private static void put(Sheet sh, int r, int c, String s) {
        if (s.isEmpty() || c > Model.MAX_COL) return;
        Cell cell = sh.getOrCreate(r, c);
        cell.input = s;
        Object v = Model.parseLiteral(s);
        cell.value = v;
        if (s.startsWith("=") && s.length() > 1) {
            cell.input = "'" + s;
            cell.value = s;
        }
    }

    public static byte[] write(Workbook wb, Sheet sh, char delim) {
        StringBuilder sb = new StringBuilder("\uFEFF");
        for (int r = 0; r <= sh.maxRow; r++) {
            List<String> fields = new ArrayList<>();
            int last = -1;
            for (int c = 0; c <= sh.maxCol; c++) {
                Cell cell = sh.get(r, c);
                String v = "";
                if (cell != null && cell.value != null) {
                    if (cell.value instanceof Double) v = NumFmt.general((Double) cell.value);
                    else v = wb.display(cell);
                }
                if (!v.isEmpty()) last = c;
                fields.add(v);
            }
            for (int c = 0; c <= last; c++) {
                if (c > 0) sb.append(delim);
                String v = fields.get(c);
                if (v.indexOf(delim) >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0)
                    sb.append('"').append(v.replace("\"", "\"\"")).append('"');
                else sb.append(v);
            }
            sb.append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }
}
