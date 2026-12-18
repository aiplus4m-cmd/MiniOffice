package net.topvl.minioffice.sheet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/** Spreadsheet data model: Workbook, Sheet, Cell, CellStyle, ErrVal. */
public final class Model {
    private Model() {
    }

    public static final int MAX_ROW = 1048575;
    public static final int MAX_COL = 16383;

    public static final class ErrVal {
        public final String code;

        private ErrVal(String c) {
            code = c;
        }

        public static final ErrVal DIV0 = new ErrVal("#DIV/0!");
        public static final ErrVal NA = new ErrVal("#N/A");
        public static final ErrVal NAME = new ErrVal("#NAME?");
        public static final ErrVal NUL = new ErrVal("#NULL!");
        public static final ErrVal NUM = new ErrVal("#NUM!");
        public static final ErrVal REF = new ErrVal("#REF!");
        public static final ErrVal VALUE = new ErrVal("#VALUE!");

        public static ErrVal of(String code) {
            if (code == null) return VALUE;
            switch (code.toUpperCase(Locale.ROOT)) {
                case "#DIV/0!":
                    return DIV0;
                case "#N/A":
                    return NA;
                case "#NAME?":
                    return NAME;
                case "#NULL!":
                    return NUL;
                case "#NUM!":
                    return NUM;
                case "#REF!":
                    return REF;
                default:
                    return VALUE;
            }
        }

        @Override
        public String toString() {
            return code;
        }
    }

    public static final class CellStyle {
        public boolean bold, italic, underline, wrap;
        public int fontColor, fill; // ARGB, 0 = default
        public int numFmtId;
        public String numFmt; // format code or null
        public boolean isDate;
        public String hAlign;
        public float fontSize;
    }

    public static final class Cell {
        /** What the user typed / formula bar text ("=SUM(A1:A3)", "abc", "12.5"). */
        public String input;
        /** Current value: Double, String, Boolean, ErrVal or null. */
        public Object value;
        /** Value cached in the source file for formulas (kept if our engine cannot evaluate). */
        public Object fileValue;
        public int style;
        Formula.Node ast;
        boolean parsed;
        int gen = -1;
        boolean busy;

        public boolean isFormula() {
            return input != null && input.length() > 1 && input.charAt(0) == '=';
        }
    }

    public static final class Sheet {
        public String name;
        /** Package part path in xlsx, or null for a new sheet. */
        public String part;
        public final HashMap<Long, Cell> cells = new HashMap<>();
        public int maxRow = -1, maxCol = -1;
        public final HashMap<Integer, Float> colWidths = new HashMap<>(); // in characters
        public float defaultColWidth = 9.14f;
        public final HashSet<Long> dirty = new HashSet<>();

        public Sheet(String name) {
            this.name = name;
        }

        public static long key(int r, int c) {
            return ((long) r << 14) | c;
        }

        public static int keyRow(long k) {
            return (int) (k >> 14);
        }

        public static int keyCol(long k) {
            return (int) (k & 0x3FFF);
        }

        public Cell get(int r, int c) {
            return cells.get(key(r, c));
        }

        public Cell getOrCreate(int r, int c) {
            long k = key(r, c);
            Cell cell = cells.get(k);
            if (cell == null) {
                cell = new Cell();
                cells.put(k, cell);
                if (r > maxRow) maxRow = r;
                if (c > maxCol) maxCol = c;
            }
            return cell;
        }

        public float colWidth(int c) {
            Float w = colWidths.get(c);
            return w == null ? defaultColWidth : w;
        }

        public long[] sortedKeys() {
            long[] ks = new long[cells.size()];
            int i = 0;
            for (Long k : cells.keySet()) ks[i++] = k;
            Arrays.sort(ks);
            return ks;
        }
    }

    public static final class Workbook {
        public final List<Sheet> sheets = new ArrayList<>();
        public final List<CellStyle> styles = new ArrayList<>();
        /** Original package for xlsx files (null for new / xls / csv). */
        public net.topvl.minioffice.core.ZipPkg pkg;
        public String workbookPart = "xl/workbook.xml";
        /** Styles came from a non-xlsx source; only date-ness is preserved on export. */
        public boolean foreignStyles;
        public boolean modified;
        int gen = 0;

        public Workbook() {
            styles.add(new CellStyle());
        }

        public Sheet sheet(String name) {
            if (name == null) return null;
            for (Sheet s : sheets) if (s.name.equalsIgnoreCase(name)) return s;
            return null;
        }

        public CellStyle style(int i) {
            return i >= 0 && i < styles.size() ? styles.get(i) : styles.get(0);
        }

        public String uniqueSheetName(String base) {
            String n = base;
            int i = 1;
            while (sheet(n) != null) n = base + (++i);
            return n;
        }

        public Sheet addSheet(String name) {
            Sheet s = new Sheet(uniqueSheetName(name));
            sheets.add(s);
            modified = true;
            return s;
        }

        /** Set the content of a cell from user input. */
        public void setInput(Sheet s, int r, int c, String text) {
            if (text == null) text = "";
            Cell cell = s.get(r, c);
            if (cell == null) {
                if (text.isEmpty()) return;
                cell = s.getOrCreate(r, c);
            }
            if (text.equals(cell.input == null ? "" : cell.input)) return;
            cell.input = text.isEmpty() ? null : text;
            cell.ast = null;
            cell.parsed = false;
            cell.fileValue = null;
            if (cell.isFormula()) {
                cell.value = null;
                cell.gen = -1;
            } else {
                cell.value = parseLiteral(text);
                if (cell.value instanceof String && text.startsWith("'")) cell.input = text;
            }
            s.dirty.add(Sheet.key(r, c));
            modified = true;
            gen++;
            recalc();
        }

        /** Recalculate every formula. Runs on a thread with a large stack for deep chains. */
        public void recalc() {
            final Runnable job = () -> {
                for (Sheet s : sheets) {
                    for (long k : s.sortedKeys()) {
                        Cell c = s.cells.get(k);
                        if (c != null && c.isFormula()) value(s, c);
                    }
                }
            };
            Thread t = new Thread(null, job, "recalc", 64L * 1024 * 1024);
            t.start();
            try {
                t.join();
            } catch (InterruptedException ignored) {
            }
        }

        /** Value of a cell, evaluating formulas lazily. */
        public Object value(Sheet s, Cell c) {
            if (c == null) return null;
            if (!c.isFormula()) return c.value;
            if (c.gen == gen) return c.value;
            if (c.busy) return ErrVal.REF;
            c.busy = true;
            try {
                if (!c.parsed) {
                    c.parsed = true;
                    try {
                        c.ast = Formula.parse(c.input.substring(1));
                    } catch (Exception e) {
                        c.ast = null;
                    }
                }
                Object v;
                if (c.ast == null) v = ErrVal.NAME;
                else {
                    try {
                        v = new Formula.Evaluator(this, s).eval(c.ast);
                        v = Formula.Evaluator.scalar(this, v);
                    } catch (StackOverflowError e) {
                        v = ErrVal.REF;
                    } catch (RuntimeException e) {
                        v = ErrVal.VALUE;
                    }
                }
                if (v == null) v = 0.0;
                if (v == ErrVal.NAME && c.fileValue != null) v = c.fileValue;
                c.value = v;
                c.gen = gen;
                return v;
            } finally {
                c.busy = false;
            }
        }

        public Object valueAt(Sheet s, int r, int c) {
            return value(s, s.get(r, c));
        }

        public String display(Cell c) {
            if (c == null) return "";
            return NumFmt.format(c.value, style(c.style));
        }

        /** Mark loaded formula values as current (call after loading a file). */
        public void markLoaded() {
            for (Sheet s : sheets) {
                for (Cell c : s.cells.values()) {
                    if (c.isFormula()) {
                        if (c.value != null) {
                            c.gen = gen;
                            c.fileValue = c.value;
                        }
                    }
                }
                s.dirty.clear();
            }
            modified = false;
            // Evaluate formulas that had no cached value.
            boolean need = false;
            for (Sheet s : sheets) for (Cell c : s.cells.values()) if (c.isFormula() && c.gen != gen) need = true;
            if (need) recalc();
        }
    }

    public static Object parseLiteral(String s) {
        if (s == null || s.isEmpty()) return null;
        if (s.charAt(0) == '\'') return s.substring(1);
        String t = s.trim();
        if (t.equalsIgnoreCase("TRUE")) return Boolean.TRUE;
        if (t.equalsIgnoreCase("FALSE")) return Boolean.FALSE;
        Double d = parseNumber(t);
        if (d != null) return d;
        if (t.startsWith("#")) {
            ErrVal e = ErrVal.of(t);
            if (e.code.equalsIgnoreCase(t)) return e;
        }
        return s;
    }

    public static Double parseNumber(String t) {
        if (t == null) return null;
        t = t.trim();
        if (t.isEmpty()) return null;
        boolean pct = false;
        if (t.endsWith("%")) {
            pct = true;
            t = t.substring(0, t.length() - 1).trim();
        }
        if (t.matches("[-+]?\\d{1,3}(,\\d{3})+(\\.\\d+)?")) t = t.replace(",", "");
        if (!t.matches("[-+]?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?")) return null;
        try {
            double v = Double.parseDouble(t);
            return pct ? v / 100.0 : v;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static String colName(int c) {
        StringBuilder sb = new StringBuilder();
        c++;
        while (c > 0) {
            int m = (c - 1) % 26;
            sb.insert(0, (char) ('A' + m));
            c = (c - 1) / 26;
        }
        return sb.toString();
    }

    /** Column letters to 0-based index, or -1. */
    public static int colIndex(String letters) {
        int c = 0;
        for (int i = 0; i < letters.length(); i++) {
            char ch = Character.toUpperCase(letters.charAt(i));
            if (ch < 'A' || ch > 'Z') return -1;
            c = c * 26 + (ch - 'A' + 1);
        }
        return c - 1;
    }

    public static String ref(int r, int c) {
        return colName(c) + (r + 1);
    }

    /** Parse "B12" into {row, col} (0-based) or null. */
    public static int[] parseRef(String s) {
        if (s == null) return null;
        s = s.replace("$", "");
        int i = 0;
        while (i < s.length() && Character.isLetter(s.charAt(i))) i++;
        if (i == 0 || i > 3 || i == s.length()) return null;
        int c = colIndex(s.substring(0, i));
        try {
            int r = Integer.parseInt(s.substring(i)) - 1;
            if (r < 0 || c < 0 || r > MAX_ROW || c > MAX_COL) return null;
            return new int[]{r, c};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
