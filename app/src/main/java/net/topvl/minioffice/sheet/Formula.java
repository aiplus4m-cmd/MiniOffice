package net.topvl.minioffice.sheet;

import net.topvl.minioffice.sheet.Model.Cell;
import net.topvl.minioffice.sheet.Model.ErrVal;
import net.topvl.minioffice.sheet.Model.Sheet;
import net.topvl.minioffice.sheet.Model.Workbook;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Formula tokenizer, parser and evaluator supporting a practical subset of Excel. */
public final class Formula {
    private Formula() {
    }

    public static final String[] FUNCTIONS = {
            "SUM", "AVERAGE", "MIN", "MAX", "COUNT", "COUNTA", "COUNTBLANK", "IF", "IFERROR", "AND", "OR", "NOT",
            "ROUND", "ROUNDUP", "ROUNDDOWN", "INT", "ABS", "SQRT", "POWER", "MOD", "PI", "PRODUCT", "CEILING", "FLOOR",
            "MEDIAN", "SUMIF", "COUNTIF", "AVERAGEIF", "SUMPRODUCT", "VLOOKUP", "HLOOKUP", "MATCH", "INDEX",
            "LEN", "LEFT", "RIGHT", "MID", "UPPER", "LOWER", "PROPER", "TRIM", "CONCATENATE", "CONCAT", "TEXT",
            "VALUE", "FIND", "SEARCH", "SUBSTITUTE", "REPT", "EXACT",
            "TODAY", "NOW", "DATE", "YEAR", "MONTH", "DAY", "WEEKDAY", "HOUR", "MINUTE", "SECOND", "DAYS",
            "ISBLANK", "ISNUMBER", "ISTEXT", "ISERROR", "ISNA", "NA", "TRUE", "FALSE", "SIGN", "EXP", "LN", "LOG", "LOG10", "RAND", "RANDBETWEEN"
    };

    // ------------------------------------------------------------------ AST

    abstract static class Node {
    }

    static final class Num extends Node {
        final double v;

        Num(double v) {
            this.v = v;
        }
    }

    static final class Str extends Node {
        final String v;

        Str(String v) {
            this.v = v;
        }
    }

    static final class Bool extends Node {
        final boolean v;

        Bool(boolean v) {
            this.v = v;
        }
    }

    static final class Err extends Node {
        final ErrVal v;

        Err(ErrVal v) {
            this.v = v;
        }
    }

    static final class Ref extends Node {
        final String sheet;
        final int r, c;

        Ref(String sheet, int r, int c) {
            this.sheet = sheet;
            this.r = r;
            this.c = c;
        }
    }

    static final class Area extends Node {
        final String sheet;
        final int r1, c1, r2, c2;

        Area(String sheet, int r1, int c1, int r2, int c2) {
            this.sheet = sheet;
            this.r1 = Math.min(r1, r2);
            this.r2 = Math.max(r1, r2);
            this.c1 = Math.min(c1, c2);
            this.c2 = Math.max(c1, c2);
        }
    }

    static final class Fn extends Node {
        final String name;
        final List<Node> args;

        Fn(String name, List<Node> args) {
            this.name = name;
            this.args = args;
        }
    }

    static final class Bin extends Node {
        final String op;
        final Node a, b;

        Bin(String op, Node a, Node b) {
            this.op = op;
            this.a = a;
            this.b = b;
        }
    }

    static final class Un extends Node {
        final char op;
        final Node a;

        Un(char op, Node a) {
            this.op = op;
            this.a = a;
        }
    }

    /** Evaluated range value. */
    static final class RangeV {
        final Sheet sheet;
        final int r1, c1, r2, c2;

        RangeV(Sheet s, int r1, int c1, int r2, int c2) {
            sheet = s;
            this.r1 = r1;
            this.c1 = c1;
            this.r2 = Math.min(r2, Math.max(r1, s.maxRow));
            this.c2 = Math.min(c2, Math.max(c1, s.maxCol));
        }

        int rows() {
            return r2 - r1 + 1;
        }

        int cols() {
            return c2 - c1 + 1;
        }
    }

    // ------------------------------------------------------------------ tokenizer

    static final int T_NUM = 1, T_STR = 2, T_ID = 3, T_QSHEET = 4, T_OP = 5, T_LP = 6, T_RP = 7, T_SEP = 8,
            T_COLON = 9, T_ERR = 10;

    static final class Tok {
        final int type;
        final String text;

        Tok(int t, String s) {
            type = t;
            text = s;
        }
    }

    private static final String[] ERRS = {"#DIV/0!", "#N/A", "#NAME?", "#NULL!", "#NUM!", "#REF!", "#VALUE!", "#GETTING_DATA"};

    static List<Tok> lex(String f) {
        List<Tok> out = new ArrayList<>();
        int i = 0, n = f.length();
        while (i < n) {
            char ch = f.charAt(i);
            if (Character.isWhitespace(ch)) {
                i++;
                continue;
            }
            if (ch == '"') {
                StringBuilder sb = new StringBuilder();
                i++;
                while (i < n) {
                    char c = f.charAt(i);
                    if (c == '"') {
                        if (i + 1 < n && f.charAt(i + 1) == '"') {
                            sb.append('"');
                            i += 2;
                            continue;
                        }
                        break;
                    }
                    sb.append(c);
                    i++;
                }
                i++;
                out.add(new Tok(T_STR, sb.toString()));
                continue;
            }
            if (ch == '\'') {
                StringBuilder sb = new StringBuilder();
                i++;
                while (i < n) {
                    char c = f.charAt(i);
                    if (c == '\'') {
                        if (i + 1 < n && f.charAt(i + 1) == '\'') {
                            sb.append('\'');
                            i += 2;
                            continue;
                        }
                        break;
                    }
                    sb.append(c);
                    i++;
                }
                i++;
                if (i < n && f.charAt(i) == '!') i++;
                out.add(new Tok(T_QSHEET, sb.toString()));
                continue;
            }
            if (Character.isDigit(ch) || (ch == '.' && i + 1 < n && Character.isDigit(f.charAt(i + 1)))) {
                int s = i;
                while (i < n && (Character.isDigit(f.charAt(i)) || f.charAt(i) == '.')) i++;
                if (i < n && (f.charAt(i) == 'e' || f.charAt(i) == 'E')) {
                    int save = i;
                    i++;
                    if (i < n && (f.charAt(i) == '+' || f.charAt(i) == '-')) i++;
                    if (i < n && Character.isDigit(f.charAt(i))) {
                        while (i < n && Character.isDigit(f.charAt(i))) i++;
                    } else i = save;
                }
                // A number directly followed by letters is part of an identifier (e.g. sheet "2024!A1").
                if (i < n && (Character.isLetter(f.charAt(i)) || f.charAt(i) == '!' || f.charAt(i) == '_')) {
                    i = s;
                } else {
                    out.add(new Tok(T_NUM, f.substring(s, i)));
                    continue;
                }
            }
            if (ch == '#') {
                String rest = f.substring(i).toUpperCase(Locale.ROOT);
                String found = null;
                for (String e : ERRS) if (rest.startsWith(e)) found = e;
                if (found == null) throw new IllegalArgumentException("bad error literal");
                out.add(new Tok(T_ERR, found));
                i += found.length();
                continue;
            }
            if (Character.isLetterOrDigit(ch) || ch == '_' || ch == '$' || ch == '\\') {
                int s = i;
                while (i < n) {
                    char c = f.charAt(i);
                    if (Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '.' || c == '\\') i++;
                    else if (c == '!' && i + 1 < n) i++;
                    else break;
                }
                out.add(new Tok(T_ID, f.substring(s, i)));
                continue;
            }
            switch (ch) {
                case '(':
                    out.add(new Tok(T_LP, "("));
                    i++;
                    continue;
                case ')':
                    out.add(new Tok(T_RP, ")"));
                    i++;
                    continue;
                case ',':
                case ';':
                    out.add(new Tok(T_SEP, ","));
                    i++;
                    continue;
                case ':':
                    out.add(new Tok(T_COLON, ":"));
                    i++;
                    continue;
                case '<':
                    if (i + 1 < n && (f.charAt(i + 1) == '=' || f.charAt(i + 1) == '>')) {
                        out.add(new Tok(T_OP, f.substring(i, i + 2)));
                        i += 2;
                    } else {
                        out.add(new Tok(T_OP, "<"));
                        i++;
                    }
                    continue;
                case '>':
                    if (i + 1 < n && f.charAt(i + 1) == '=') {
                        out.add(new Tok(T_OP, ">="));
                        i += 2;
                    } else {
                        out.add(new Tok(T_OP, ">"));
                        i++;
                    }
                    continue;
                case '=':
                case '+':
                case '-':
                case '*':
                case '/':
                case '^':
                case '&':
                case '%':
                    out.add(new Tok(T_OP, String.valueOf(ch)));
                    i++;
                    continue;
                default:
                    throw new IllegalArgumentException("Unexpected character: " + ch);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ parser

    public static Node parse(String f) {
        P p = new P(lex(f));
        Node n = p.cmp();
        if (p.i < p.t.size()) throw new IllegalArgumentException("Unexpected token");
        return n;
    }

    /** Check a formula for syntax errors; returns null if OK, else a message. */
    public static String check(String f) {
        try {
            parse(f);
            return null;
        } catch (Exception e) {
            return e.getMessage() == null ? "Syntax error" : e.getMessage();
        }
    }

    private static final class P {
        final List<Tok> t;
        int i;

        P(List<Tok> t) {
            this.t = t;
        }

        Tok peek() {
            return i < t.size() ? t.get(i) : null;
        }

        boolean isOp(String op) {
            Tok k = peek();
            return k != null && k.type == T_OP && k.text.equals(op);
        }

        Node cmp() {
            Node a = concat();
            while (true) {
                Tok k = peek();
                if (k != null && k.type == T_OP && (k.text.equals("=") || k.text.equals("<>") || k.text.equals("<")
                        || k.text.equals(">") || k.text.equals("<=") || k.text.equals(">="))) {
                    i++;
                    a = new Bin(k.text, a, concat());
                } else return a;
            }
        }

        Node concat() {
            Node a = add();
            while (isOp("&")) {
                i++;
                a = new Bin("&", a, add());
            }
            return a;
        }

        Node add() {
            Node a = mul();
            while (isOp("+") || isOp("-")) {
                String op = t.get(i++).text;
                a = new Bin(op, a, mul());
            }
            return a;
        }

        Node mul() {
            Node a = pow();
            while (isOp("*") || isOp("/")) {
                String op = t.get(i++).text;
                a = new Bin(op, a, pow());
            }
            return a;
        }

        Node pow() {
            Node a = unary();
            while (isOp("^")) {
                i++;
                a = new Bin("^", a, unary());
            }
            return a;
        }

        Node unary() {
            if (isOp("-")) {
                i++;
                return new Un('-', unary());
            }
            if (isOp("+")) {
                i++;
                return unary();
            }
            Node a = primary();
            while (isOp("%")) {
                i++;
                a = new Un('%', a);
            }
            return a;
        }

        Node primary() {
            Tok k = peek();
            if (k == null) throw new IllegalArgumentException("Unexpected end of formula");
            i++;
            switch (k.type) {
                case T_NUM: {
                    Tok c = peek();
                    if (c != null && c.type == T_COLON && i + 1 < t.size() && t.get(i + 1).type == T_NUM) {
                        int r1 = (int) Double.parseDouble(k.text) - 1;
                        i++;
                        int r2 = (int) Double.parseDouble(t.get(i++).text) - 1;
                        return new Area(null, r1, 0, r2, Model.MAX_COL);
                    }
                    return new Num(Double.parseDouble(k.text));
                }
                case T_STR:
                    return new Str(k.text);
                case T_ERR:
                    return new Err(ErrVal.of(k.text));
                case T_LP: {
                    Node e = cmp();
                    expect(T_RP);
                    return e;
                }
                case T_QSHEET: {
                    Tok r = peek();
                    if (r == null || r.type != T_ID) throw new IllegalArgumentException("Bad reference");
                    i++;
                    return refOrArea(k.text, r.text);
                }
                case T_ID: {
                    Tok nx = peek();
                    if (nx != null && nx.type == T_LP) {
                        i++;
                        String name = k.text.toUpperCase(Locale.ROOT);
                        if (name.startsWith("_XLFN.")) name = name.substring(6);
                        if (name.startsWith("_XLWS.")) name = name.substring(6);
                        List<Node> args = new ArrayList<>();
                        if (peek() != null && peek().type == T_RP) {
                            i++;
                            return new Fn(name, args);
                        }
                        while (true) {
                            Tok a = peek();
                            if (a != null && (a.type == T_SEP || a.type == T_RP)) args.add(null); // empty arg
                            else args.add(cmp());
                            Tok s = peek();
                            if (s == null) throw new IllegalArgumentException("Missing )");
                            i++;
                            if (s.type == T_RP) break;
                            if (s.type != T_SEP) throw new IllegalArgumentException("Expected , or )");
                        }
                        return new Fn(name, args);
                    }
                    String up = k.text.toUpperCase(Locale.ROOT);
                    if (up.equals("TRUE")) return new Bool(true);
                    if (up.equals("FALSE")) return new Bool(false);
                    String sheet = null, ref = k.text;
                    int bang = k.text.lastIndexOf('!');
                    if (bang >= 0) {
                        sheet = k.text.substring(0, bang);
                        ref = k.text.substring(bang + 1);
                    }
                    return refOrArea(sheet, ref);
                }
                default:
                    throw new IllegalArgumentException("Unexpected token " + k.text);
            }
        }

        Node refOrArea(String sheet, String ref) {
            Tok c = peek();
            if (c != null && c.type == T_COLON) {
                i++;
                Tok r2 = peek();
                if (r2 == null || (r2.type != T_ID && r2.type != T_NUM))
                    throw new IllegalArgumentException("Bad range");
                i++;
                String second = r2.text;
                int b = second.lastIndexOf('!');
                if (b >= 0) second = second.substring(b + 1);
                int[] a1 = Model.parseRef(ref), a2 = Model.parseRef(second);
                if (a1 != null && a2 != null) return new Area(sheet, a1[0], a1[1], a2[0], a2[1]);
                int col1 = Model.colIndex(ref.replace("$", "")), col2 = Model.colIndex(second.replace("$", ""));
                if (col1 >= 0 && col2 >= 0 && !ref.replace("$", "").isEmpty())
                    return new Area(sheet, 0, col1, Model.MAX_ROW, col2);
                try {
                    int row1 = Integer.parseInt(ref.replace("$", "")) - 1, row2 = Integer.parseInt(second.replace("$", "")) - 1;
                    return new Area(sheet, row1, 0, row2, Model.MAX_COL);
                } catch (NumberFormatException ignored) {
                }
                throw new IllegalArgumentException("Bad range");
            }
            int[] a = Model.parseRef(ref);
            if (a == null) return new Err(ErrVal.NAME);
            return new Ref(sheet, a[0], a[1]);
        }

        void expect(int type) {
            Tok k = peek();
            if (k == null || k.type != type) throw new IllegalArgumentException("Missing )");
            i++;
        }
    }

    // ------------------------------------------------------------------ shared-formula shifting

    /** Shift relative references in a formula by (dr, dc). Used to expand xlsx shared formulas. */
    public static String shift(String f, int dr, int dc) {
        if (dr == 0 && dc == 0) return f;
        List<Tok> ts;
        try {
            ts = lex(f);
        } catch (Exception e) {
            return f;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ts.size(); i++) {
            Tok k = ts.get(i);
            boolean nextIsLp = i + 1 < ts.size() && ts.get(i + 1).type == T_LP;
            boolean nearColon = (i + 1 < ts.size() && ts.get(i + 1).type == T_COLON)
                    || (i > 0 && ts.get(i - 1).type == T_COLON);
            switch (k.type) {
                case T_STR:
                    sb.append('"').append(k.text.replace("\"", "\"\"")).append('"');
                    break;
                case T_QSHEET:
                    sb.append('\'').append(k.text.replace("'", "''")).append("'!");
                    break;
                case T_ID:
                    if (nextIsLp) sb.append(k.text);
                    else {
                        String sheet = "", ref = k.text;
                        int bang = ref.lastIndexOf('!');
                        if (bang >= 0) {
                            sheet = ref.substring(0, bang + 1);
                            ref = ref.substring(bang + 1);
                        }
                        sb.append(sheet).append(shiftRef(ref, dr, dc, nearColon));
                    }
                    break;
                case T_NUM:
                    if (nearColon && k.text.matches("\\d+")) sb.append(Integer.parseInt(k.text) + dr);
                    else sb.append(k.text);
                    break;
                default:
                    sb.append(k.text);
            }
        }
        return sb.toString();
    }

    private static String shiftRef(String ref, int dr, int dc, boolean inRange) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\$?)([A-Za-z]{1,3})(\\$?)(\\d+)").matcher(ref);
        if (m.matches()) {
            int c = Model.colIndex(m.group(2));
            int r = Integer.parseInt(m.group(4)) - 1;
            if (m.group(1).isEmpty()) c += dc;
            if (m.group(3).isEmpty()) r += dr;
            if (c < 0 || r < 0) return "#REF!";
            return m.group(1) + Model.colName(c) + m.group(3) + (r + 1);
        }
        if (inRange) {
            java.util.regex.Matcher mc = java.util.regex.Pattern.compile("(\\$?)([A-Za-z]{1,3})").matcher(ref);
            if (mc.matches()) {
                int c = Model.colIndex(mc.group(2));
                if (mc.group(1).isEmpty()) c += dc;
                if (c < 0) return "#REF!";
                return mc.group(1) + Model.colName(c);
            }
        }
        return ref;
    }

    // ------------------------------------------------------------------ evaluator

    static final class Evaluator {
        final Workbook wb;
        final Sheet sheet;

        Evaluator(Workbook wb, Sheet sheet) {
            this.wb = wb;
            this.sheet = sheet;
        }

        Sheet sheetOf(String name) {
            if (name == null) return sheet;
            return wb.sheet(name);
        }

        /** Reduce a range to a single value (top-left) when used as a scalar. */
        static Object scalar(Workbook wb, Object v) {
            if (v instanceof RangeV) {
                RangeV r = (RangeV) v;
                return wb.valueAt(r.sheet, r.r1, r.c1);
            }
            return v;
        }

        Object eval(Node n) {
            if (n == null) return null;
            if (n instanceof Num) return ((Num) n).v;
            if (n instanceof Str) return ((Str) n).v;
            if (n instanceof Bool) return ((Bool) n).v;
            if (n instanceof Err) return ((Err) n).v;
            if (n instanceof Ref) {
                Ref r = (Ref) n;
                Sheet s = sheetOf(r.sheet);
                if (s == null) return ErrVal.REF;
                return wb.valueAt(s, r.r, r.c);
            }
            if (n instanceof Area) {
                Area a = (Area) n;
                Sheet s = sheetOf(a.sheet);
                if (s == null) return ErrVal.REF;
                return new RangeV(s, a.r1, a.c1, a.r2, a.c2);
            }
            if (n instanceof Un) {
                Un u = (Un) n;
                Object v = scalar(wb, eval(u.a));
                if (v instanceof ErrVal) return v;
                Object d = num(v);
                if (d instanceof ErrVal) return d;
                return u.op == '-' ? -(Double) d : (Double) d / 100.0;
            }
            if (n instanceof Bin) return bin((Bin) n);
            if (n instanceof Fn) return fn((Fn) n);
            return ErrVal.VALUE;
        }

        Object bin(Bin b) {
            Object x = scalar(wb, eval(b.a));
            Object y = scalar(wb, eval(b.b));
            if (x instanceof ErrVal) return x;
            if (y instanceof ErrVal) return y;
            switch (b.op) {
                case "&":
                    return str(x) + str(y);
                case "=":
                case "<>":
                case "<":
                case ">":
                case "<=":
                case ">=": {
                    int c = compare(x, y);
                    switch (b.op) {
                        case "=":
                            return c == 0;
                        case "<>":
                            return c != 0;
                        case "<":
                            return c < 0;
                        case ">":
                            return c > 0;
                        case "<=":
                            return c <= 0;
                        default:
                            return c >= 0;
                    }
                }
            }
            Object dx = num(x), dy = num(y);
            if (dx instanceof ErrVal) return dx;
            if (dy instanceof ErrVal) return dy;
            double a = (Double) dx, c = (Double) dy;
            switch (b.op) {
                case "+":
                    return a + c;
                case "-":
                    return a - c;
                case "*":
                    return a * c;
                case "/":
                    if (c == 0) return ErrVal.DIV0;
                    return a / c;
                case "^": {
                    double r = Math.pow(a, c);
                    if (Double.isNaN(r) || Double.isInfinite(r)) return ErrVal.NUM;
                    return r;
                }
            }
            return ErrVal.VALUE;
        }

        // --- coercion

        static Object num(Object v) {
            if (v == null) return 0.0;
            if (v instanceof Double) return v;
            if (v instanceof Boolean) return ((Boolean) v) ? 1.0 : 0.0;
            if (v instanceof ErrVal) return v;
            if (v instanceof String) {
                String s = ((String) v).trim();
                if (s.isEmpty()) return 0.0;
                Double d = Model.parseNumber(s);
                if (d != null) return d;
                Double dt = NumFmt.parseDate(s);
                if (dt != null) return dt;
                return ErrVal.VALUE;
            }
            return ErrVal.VALUE;
        }

        static String str(Object v) {
            if (v == null) return "";
            if (v instanceof Double) return NumFmt.general((Double) v);
            if (v instanceof Boolean) return ((Boolean) v) ? "TRUE" : "FALSE";
            if (v instanceof ErrVal) return ((ErrVal) v).code;
            return v.toString();
        }

        static Object bool(Object v) {
            if (v == null) return false;
            if (v instanceof Boolean) return v;
            if (v instanceof Double) return ((Double) v) != 0;
            if (v instanceof ErrVal) return v;
            String s = v.toString();
            if (s.equalsIgnoreCase("TRUE")) return true;
            if (s.equalsIgnoreCase("FALSE")) return false;
            return ErrVal.VALUE;
        }

        static int rank(Object v) {
            if (v == null || v instanceof Double) return 0;
            if (v instanceof String) return 1;
            if (v instanceof Boolean) return 2;
            return 3;
        }

        static int compare(Object x, Object y) {
            if (x == null && y instanceof String) x = "";
            if (y == null && x instanceof String) y = "";
            if (x == null && y instanceof Boolean) x = false;
            if (y == null && x instanceof Boolean) y = false;
            if (x == null) x = 0.0;
            if (y == null) y = 0.0;
            int rx = rank(x), ry = rank(y);
            if (rx != ry) return Integer.compare(rx, ry);
            if (x instanceof Double) return Double.compare((Double) x, (Double) y);
            if (x instanceof String) return ((String) x).compareToIgnoreCase((String) y);
            if (x instanceof Boolean) return Boolean.compare((Boolean) x, (Boolean) y);
            return 0;
        }

        // --- arg helpers

        Object arg(Fn f, int i) {
            if (i >= f.args.size()) return null;
            return scalar(wb, eval(f.args.get(i)));
        }

        boolean has(Fn f, int i) {
            return i < f.args.size() && f.args.get(i) != null;
        }

        /** Numeric argument; returns ErrVal on failure. */
        Object nArg(Fn f, int i) {
            return num(arg(f, i));
        }

        interface Visitor {
            /** @return non-null ErrVal to abort. */
            ErrVal visit(Object v, boolean fromRange);
        }

        ErrVal each(Fn f, Visitor vis) {
            for (Node a : f.args) {
                if (a == null) continue;
                Object v = eval(a);
                if (v instanceof RangeV) {
                    RangeV r = (RangeV) v;
                    for (int row = r.r1; row <= r.r2; row++) {
                        for (int col = r.c1; col <= r.c2; col++) {
                            Object cv = wb.valueAt(r.sheet, row, col);
                            ErrVal e = vis.visit(cv, true);
                            if (e != null) return e;
                        }
                    }
                } else {
                    ErrVal e = vis.visit(v, a instanceof Ref);
                    if (e != null) return e;
                }
            }
            return null;
        }

        List<Double> numbers(Fn f, Object[] errOut) {
            final List<Double> out = new ArrayList<>();
            ErrVal e = each(f, (v, fromRange) -> {
                if (v instanceof ErrVal) return (ErrVal) v;
                if (v instanceof Double) out.add((Double) v);
                else if (!fromRange && v != null) {
                    Object d = num(v);
                    if (d instanceof ErrVal) return (ErrVal) d;
                    out.add((Double) d);
                }
                return null;
            });
            errOut[0] = e;
            return out;
        }

        RangeV range(Fn f, int i) {
            if (i >= f.args.size() || f.args.get(i) == null) return null;
            Object v = eval(f.args.get(i));
            if (v instanceof RangeV) return (RangeV) v;
            Node n = f.args.get(i);
            if (n instanceof Ref) {
                Ref r = (Ref) n;
                Sheet s = sheetOf(r.sheet);
                if (s != null) return new RangeV(s, r.r, r.c, r.r, r.c);
            }
            return null;
        }

        Object fn(Fn f) {
            Object[] err = new Object[1];
            switch (f.name) {
                case "SUM": {
                    List<Double> ns = numbers(f, err);
                    if (err[0] != null) return err[0];
                    double s = 0;
                    for (double d : ns) s += d;
                    return s;
                }
                case "PRODUCT": {
                    List<Double> ns = numbers(f, err);
                    if (err[0] != null) return err[0];
                    double s = 1;
                    for (double d : ns) s *= d;
                    return ns.isEmpty() ? 0.0 : s;
                }
                case "AVERAGE": {
                    List<Double> ns = numbers(f, err);
                    if (err[0] != null) return err[0];
                    if (ns.isEmpty()) return ErrVal.DIV0;
                    double s = 0;
                    for (double d : ns) s += d;
                    return s / ns.size();
                }
                case "MIN":
                case "MAX": {
                    List<Double> ns = numbers(f, err);
                    if (err[0] != null) return err[0];
                    if (ns.isEmpty()) return 0.0;
                    double m = ns.get(0);
                    for (double d : ns) m = f.name.equals("MIN") ? Math.min(m, d) : Math.max(m, d);
                    return m;
                }
                case "MEDIAN": {
                    List<Double> ns = numbers(f, err);
                    if (err[0] != null) return err[0];
                    if (ns.isEmpty()) return ErrVal.NUM;
                    double[] a = new double[ns.size()];
                    for (int i = 0; i < a.length; i++) a[i] = ns.get(i);
                    Arrays.sort(a);
                    int m = a.length / 2;
                    return a.length % 2 == 1 ? a[m] : (a[m - 1] + a[m]) / 2;
                }
                case "COUNT": {
                    final int[] c = {0};
                    each(f, (v, fr) -> {
                        if (v instanceof Double) c[0]++;
                        else if (!fr && v instanceof String && Model.parseNumber((String) v) != null) c[0]++;
                        return null;
                    });
                    return (double) c[0];
                }
                case "COUNTA": {
                    final int[] c = {0};
                    each(f, (v, fr) -> {
                        if (v != null && !(v instanceof String && ((String) v).isEmpty() && fr)) c[0]++;
                        return null;
                    });
                    return (double) c[0];
                }
                case "COUNTBLANK": {
                    final int[] c = {0};
                    RangeV r = range(f, 0);
                    if (r == null) return ErrVal.VALUE;
                    for (int row = r.r1; row <= r.r2; row++)
                        for (int col = r.c1; col <= r.c2; col++) {
                            Object v = wb.valueAt(r.sheet, row, col);
                            if (v == null || "".equals(v)) c[0]++;
                        }
                    // Cells beyond used range are blank too
                    return (double) c[0];
                }
                case "IF": {
                    Object c = bool(arg(f, 0));
                    if (c instanceof ErrVal) return c;
                    if ((Boolean) c) return has(f, 1) ? eval(f.args.get(1)) : Boolean.TRUE;
                    return has(f, 2) ? eval(f.args.get(2)) : (f.args.size() > 2 ? 0.0 : Boolean.FALSE);
                }
                case "IFERROR": {
                    Object v = arg(f, 0);
                    if (v instanceof ErrVal) return has(f, 1) ? eval(f.args.get(1)) : "";
                    return v;
                }
                case "AND":
                case "OR": {
                    final boolean and = f.name.equals("AND");
                    final boolean[] res = {and};
                    final int[] cnt = {0};
                    ErrVal e = each(f, (v, fr) -> {
                        if (v instanceof ErrVal) return (ErrVal) v;
                        if (v == null || (fr && v instanceof String)) return null;
                        Object b = bool(v);
                        if (b instanceof ErrVal) return (ErrVal) b;
                        cnt[0]++;
                        if (and) res[0] &= (Boolean) b;
                        else res[0] |= (Boolean) b;
                        return null;
                    });
                    if (e != null) return e;
                    if (cnt[0] == 0) return ErrVal.VALUE;
                    return res[0];
                }
                case "NOT": {
                    Object b = bool(arg(f, 0));
                    if (b instanceof ErrVal) return b;
                    return !(Boolean) b;
                }
                case "TRUE":
                    return true;
                case "FALSE":
                    return false;
                case "ROUND":
                case "ROUNDUP":
                case "ROUNDDOWN": {
                    Object x = nArg(f, 0);
                    if (x instanceof ErrVal) return x;
                    Object d = has(f, 1) ? nArg(f, 1) : 0.0;
                    if (d instanceof ErrVal) return d;
                    RoundingMode m = f.name.equals("ROUND") ? RoundingMode.HALF_UP
                            : f.name.equals("ROUNDUP") ? RoundingMode.UP : RoundingMode.DOWN;
                    double xv = (Double) x;
                    if (Double.isNaN(xv) || Double.isInfinite(xv)) return ErrVal.NUM;
                    return new BigDecimal(Double.toString(xv)).setScale(((Double) d).intValue(), m).doubleValue();
                }
                case "INT": {
                    Object x = nArg(f, 0);
                    if (x instanceof ErrVal) return x;
                    return Math.floor((Double) x);
                }
                case "ABS": {
                    Object x = nArg(f, 0);
                    if (x instanceof ErrVal) return x;
                    return Math.abs((Double) x);
                }
                case "SIGN": {
                    Object x = nArg(f, 0);
                    if (x instanceof ErrVal) return x;
                    return Math.signum((Double) x);
                }
                case "SQRT": {
                    Object x = nArg(f, 0);
                    if (x instanceof ErrVal) return x;
                    if ((Double) x < 0) return ErrVal.NUM;
                    return Math.sqrt((Double) x);
                }
                case "EXP": {
                    Object x = nArg(f, 0);
                    if (x instanceof ErrVal) return x;
                    return Math.exp((Double) x);
                }
                case "LN":
                case "LOG10":
                case "LOG": {
                    Object x = nArg(f, 0);
                    if (x instanceof ErrVal) return x;
                    double xv = (Double) x;
                    if (xv <= 0) return ErrVal.NUM;
                    if (f.name.equals("LN")) return Math.log(xv);
                    double base = 10;
                    if (f.name.equals("LOG") && has(f, 1)) {
                        Object b = nArg(f, 1);
                        if (b instanceof ErrVal) return b;
                        base = (Double) b;
                    }
                    return Math.log(xv) / Math.log(base);
                }
                case "POWER": {
                    Object x = nArg(f, 0), y = nArg(f, 1);
                    if (x instanceof ErrVal) return x;
                    if (y instanceof ErrVal) return y;
                    double r = Math.pow((Double) x, (Double) y);
                    return Double.isNaN(r) || Double.isInfinite(r) ? ErrVal.NUM : r;
                }
                case "MOD": {
                    Object x = nArg(f, 0), y = nArg(f, 1);
                    if (x instanceof ErrVal) return x;
                    if (y instanceof ErrVal) return y;
                    double a = (Double) x, b = (Double) y;
                    if (b == 0) return ErrVal.DIV0;
                    return a - b * Math.floor(a / b);
                }
                case "CEILING":
                case "FLOOR": {
                    Object x = nArg(f, 0);
                    if (x instanceof ErrVal) return x;
                    Object s = has(f, 1) ? nArg(f, 1) : 1.0;
                    if (s instanceof ErrVal) return s;
                    double sig = (Double) s;
                    if (sig == 0) return 0.0;
                    double q = (Double) x / sig;
                    return (f.name.equals("CEILING") ? Math.ceil(q - 1e-12) : Math.floor(q + 1e-12)) * sig;
                }
                case "PI":
                    return Math.PI;
                case "RAND":
                    return Math.random();
                case "RANDBETWEEN": {
                    Object a = nArg(f, 0), b = nArg(f, 1);
                    if (a instanceof ErrVal) return a;
                    if (b instanceof ErrVal) return b;
                    double lo = Math.ceil((Double) a), hi = Math.floor((Double) b);
                    return lo + Math.floor(Math.random() * (hi - lo + 1));
                }
                case "SUMIF":
                case "COUNTIF":
                case "AVERAGEIF": {
                    RangeV r = range(f, 0);
                    if (r == null) return ErrVal.VALUE;
                    Object crit = arg(f, 1);
                    RangeV sr = f.name.equals("COUNTIF") ? null : range(f, 2);
                    double sum = 0;
                    int cnt = 0;
                    for (int row = r.r1; row <= r.r2; row++) {
                        for (int col = r.c1; col <= r.c2; col++) {
                            Object v = wb.valueAt(r.sheet, row, col);
                            if (!matches(v, crit)) continue;
                            if (f.name.equals("COUNTIF")) {
                                cnt++;
                                continue;
                            }
                            Object sv = sr == null ? v : wb.valueAt(sr.sheet, sr.r1 + row - r.r1, sr.c1 + col - r.c1);
                            if (sv instanceof Double) {
                                sum += (Double) sv;
                                cnt++;
                            }
                        }
                    }
                    if (f.name.equals("COUNTIF")) return (double) cnt;
                    if (f.name.equals("SUMIF")) return sum;
                    return cnt == 0 ? ErrVal.DIV0 : sum / cnt;
                }
                case "SUMPRODUCT": {
                    List<RangeV> rs = new ArrayList<>();
                    for (int i = 0; i < f.args.size(); i++) {
                        RangeV r = range(f, i);
                        if (r == null) return ErrVal.VALUE;
                        rs.add(r);
                    }
                    if (rs.isEmpty()) return ErrVal.VALUE;
                    int rows = rs.get(0).r2 - rs.get(0).r1 + 1, cols = rs.get(0).c2 - rs.get(0).c1 + 1;
                    double total = 0;
                    for (int i = 0; i < rows; i++)
                        for (int j = 0; j < cols; j++) {
                            double p = 1;
                            for (RangeV r : rs) {
                                Object v = wb.valueAt(r.sheet, r.r1 + i, r.c1 + j);
                                if (v instanceof ErrVal) return v;
                                p *= v instanceof Double ? (Double) v : 0;
                            }
                            total += p;
                        }
                    return total;
                }
                case "VLOOKUP":
                case "HLOOKUP": {
                    Object key = arg(f, 0);
                    if (key instanceof ErrVal) return key;
                    RangeV r = range(f, 1);
                    if (r == null) return ErrVal.VALUE;
                    Object idx = nArg(f, 2);
                    if (idx instanceof ErrVal) return idx;
                    int k = ((Double) idx).intValue() - 1;
                    boolean approx = true;
                    if (has(f, 3)) {
                        Object b = bool(arg(f, 3));
                        if (b instanceof ErrVal) return b;
                        approx = (Boolean) b;
                    }
                    boolean v = f.name.equals("VLOOKUP");
                    // use the full (unclamped) area for lookup length
                    int n = v ? r.r2 - r.r1 + 1 : r.c2 - r.c1 + 1;
                    if (k < 0) return ErrVal.VALUE;
                    int found = -1;
                    for (int i = 0; i < n; i++) {
                        Object cv = v ? wb.valueAt(r.sheet, r.r1 + i, r.c1) : wb.valueAt(r.sheet, r.r1, r.c1 + i);
                        if (approx) {
                            if (cv == null) continue;
                            if (rank(cv) != rank(key)) continue;
                            if (compare(cv, key) <= 0) found = i;
                            else break;
                        } else if (cv != null && (compare(cv, key) == 0 && rank(cv) == rank(key)
                                || (key instanceof String && cv instanceof String && wildcard((String) cv, (String) key)))) {
                            found = i;
                            break;
                        }
                    }
                    if (found < 0) return ErrVal.NA;
                    return v ? wb.valueAt(r.sheet, r.r1 + found, r.c1 + k) : wb.valueAt(r.sheet, r.r1 + k, r.c1 + found);
                }
                case "MATCH": {
                    Object key = arg(f, 0);
                    if (key instanceof ErrVal) return key;
                    RangeV r = range(f, 1);
                    if (r == null) return ErrVal.NA;
                    int type = 1;
                    if (has(f, 2)) {
                        Object t = nArg(f, 2);
                        if (t instanceof ErrVal) return t;
                        type = (int) Math.signum((Double) t);
                    }
                    boolean vertical = r.c1 == r.c2;
                    int n = vertical ? r.rows() : r.cols();
                    int found = -1;
                    for (int i = 0; i < n; i++) {
                        Object cv = vertical ? wb.valueAt(r.sheet, r.r1 + i, r.c1) : wb.valueAt(r.sheet, r.r1, r.c1 + i);
                        if (cv == null) continue;
                        if (type == 0) {
                            if (rank(cv) == rank(key) && compare(cv, key) == 0
                                    || (key instanceof String && cv instanceof String && wildcard((String) cv, (String) key))) {
                                found = i;
                                break;
                            }
                        } else if (type == 1) {
                            if (rank(cv) == rank(key) && compare(cv, key) <= 0) found = i;
                            else if (rank(cv) == rank(key)) break;
                        } else {
                            if (rank(cv) == rank(key) && compare(cv, key) >= 0) found = i;
                            else if (rank(cv) == rank(key)) break;
                        }
                    }
                    return found < 0 ? ErrVal.NA : (Object) (double) (found + 1);
                }
                case "INDEX": {
                    RangeV r = range(f, 0);
                    if (r == null) return ErrVal.REF;
                    Object ro = has(f, 1) ? nArg(f, 1) : 1.0;
                    if (ro instanceof ErrVal) return ro;
                    Object co = has(f, 2) ? nArg(f, 2) : 1.0;
                    if (co instanceof ErrVal) return co;
                    int ri = ((Double) ro).intValue(), ci = ((Double) co).intValue();
                    if (r.r1 == r.r2 && !has(f, 2) && ri > 1) {
                        ci = ri;
                        ri = 1;
                    }
                    if (ri < 1 || ci < 1) return ErrVal.REF;
                    return wb.valueAt(r.sheet, r.r1 + ri - 1, r.c1 + ci - 1);
                }
                case "LEN": {
                    Object v = arg(f, 0);
                    if (v instanceof ErrVal) return v;
                    return (double) str(v).length();
                }
                case "LEFT":
                case "RIGHT": {
                    Object v = arg(f, 0);
                    if (v instanceof ErrVal) return v;
                    Object nn = has(f, 1) ? nArg(f, 1) : 1.0;
                    if (nn instanceof ErrVal) return nn;
                    String s = str(v);
                    int k = Math.max(0, Math.min(s.length(), ((Double) nn).intValue()));
                    return f.name.equals("LEFT") ? s.substring(0, k) : s.substring(s.length() - k);
                }
                case "MID": {
                    Object v = arg(f, 0);
                    if (v instanceof ErrVal) return v;
                    Object st = nArg(f, 1), ln = nArg(f, 2);
                    if (st instanceof ErrVal) return st;
                    if (ln instanceof ErrVal) return ln;
                    String s = str(v);
                    int a = ((Double) st).intValue() - 1;
                    if (a < 0) return ErrVal.VALUE;
                    if (a >= s.length()) return "";
                    int b = Math.min(s.length(), a + Math.max(0, ((Double) ln).intValue()));
                    return s.substring(a, b);
                }
                case "UPPER":
                case "LOWER":
                case "PROPER":
                case "TRIM": {
                    Object v = arg(f, 0);
                    if (v instanceof ErrVal) return v;
                    String s = str(v);
                    switch (f.name) {
                        case "UPPER":
                            return s.toUpperCase();
                        case "LOWER":
                            return s.toLowerCase();
                        case "TRIM":
                            return s.trim().replaceAll(" +", " ");
                        default: {
                            StringBuilder sb = new StringBuilder();
                            boolean up = true;
                            for (char ch : s.toCharArray()) {
                                sb.append(up ? Character.toUpperCase(ch) : Character.toLowerCase(ch));
                                up = !Character.isLetter(ch);
                            }
                            return sb.toString();
                        }
                    }
                }
                case "CONCATENATE":
                case "CONCAT": {
                    final StringBuilder sb = new StringBuilder();
                    ErrVal e = each(f, (v, fr) -> {
                        if (v instanceof ErrVal) return (ErrVal) v;
                        sb.append(str(v));
                        return null;
                    });
                    if (e != null) return e;
                    return sb.toString();
                }
                case "REPT": {
                    Object v = arg(f, 0);
                    if (v instanceof ErrVal) return v;
                    Object nn = nArg(f, 1);
                    if (nn instanceof ErrVal) return nn;
                    StringBuilder sb = new StringBuilder();
                    String s = str(v);
                    for (int i = 0; i < Math.min(10000, ((Double) nn).intValue()); i++) sb.append(s);
                    return sb.toString();
                }
                case "EXACT": {
                    Object a = arg(f, 0), b = arg(f, 1);
                    if (a instanceof ErrVal) return a;
                    if (b instanceof ErrVal) return b;
                    return str(a).equals(str(b));
                }
                case "FIND":
                case "SEARCH": {
                    Object a = arg(f, 0), b = arg(f, 1);
                    if (a instanceof ErrVal) return a;
                    if (b instanceof ErrVal) return b;
                    int start = 0;
                    if (has(f, 2)) {
                        Object s = nArg(f, 2);
                        if (s instanceof ErrVal) return s;
                        start = ((Double) s).intValue() - 1;
                    }
                    String needle = str(a), hay = str(b);
                    if (f.name.equals("SEARCH")) {
                        needle = needle.toLowerCase();
                        hay = hay.toLowerCase();
                    }
                    if (start < 0 || start > hay.length()) return ErrVal.VALUE;
                    int p = hay.indexOf(needle, start);
                    return p < 0 ? ErrVal.VALUE : (Object) (double) (p + 1);
                }
                case "SUBSTITUTE": {
                    Object a = arg(f, 0), b = arg(f, 1), c = arg(f, 2);
                    if (a instanceof ErrVal) return a;
                    if (b instanceof ErrVal) return b;
                    if (c instanceof ErrVal) return c;
                    String s = str(a), from = str(b), to = str(c);
                    if (from.isEmpty()) return s;
                    if (has(f, 3)) {
                        Object nth = nArg(f, 3);
                        if (nth instanceof ErrVal) return nth;
                        int k = ((Double) nth).intValue(), pos = -1;
                        for (int i = 0; i < k; i++) {
                            pos = s.indexOf(from, pos + 1);
                            if (pos < 0) return s;
                        }
                        return s.substring(0, pos) + to + s.substring(pos + from.length());
                    }
                    return s.replace(from, to);
                }
                case "TEXT": {
                    Object v = arg(f, 0);
                    if (v instanceof ErrVal) return v;
                    Object code = arg(f, 1);
                    Object d = num(v);
                    if (d instanceof ErrVal) return str(v);
                    return NumFmt.formatCode((Double) d, str(code));
                }
                case "VALUE": {
                    Object v = arg(f, 0);
                    if (v instanceof ErrVal) return v;
                    return num(v);
                }
                case "TODAY":
                case "NOW": {
                    long now = System.currentTimeMillis();
                    now += TimeZone.getDefault().getOffset(now);
                    double serial = now / 86400000.0 + 25569;
                    return f.name.equals("TODAY") ? Math.floor(serial) : serial;
                }
                case "DATE": {
                    Object y = nArg(f, 0), m = nArg(f, 1), d = nArg(f, 2);
                    if (y instanceof ErrVal) return y;
                    if (m instanceof ErrVal) return m;
                    if (d instanceof ErrVal) return d;
                    int yy = ((Double) y).intValue();
                    if (yy < 1900) yy += 1900;
                    int mm = ((Double) m).intValue() - 1;
                    yy += Math.floorDiv(mm, 12);
                    mm = Math.floorMod(mm, 12) + 1;
                    return (double) (NumFmt.daysFromCivil(yy, mm, 1) + 25569 + ((Double) d).intValue() - 1);
                }
                case "YEAR":
                case "MONTH":
                case "DAY":
                case "WEEKDAY":
                case "HOUR":
                case "MINUTE":
                case "SECOND": {
                    Object v = nArg(f, 0);
                    if (v instanceof ErrVal) return v;
                    double serial = (Double) v;
                    int[] ymd = NumFmt.civilFromDays((long) Math.floor(serial) - 25569);
                    long secs = Math.round((serial - Math.floor(serial)) * 86400);
                    switch (f.name) {
                        case "YEAR":
                            return (double) ymd[0];
                        case "MONTH":
                            return (double) ymd[1];
                        case "DAY":
                            return (double) ymd[2];
                        case "HOUR":
                            return (double) (secs / 3600 % 24);
                        case "MINUTE":
                            return (double) (secs / 60 % 60);
                        case "SECOND":
                            return (double) (secs % 60);
                        default: {
                            long days = (long) Math.floor(serial);
                            int wd = (int) Math.floorMod(days - 1, 7L) + 1; // 1 = Sunday
                            int type = 1;
                            if (has(f, 1)) {
                                Object t = nArg(f, 1);
                                if (t instanceof ErrVal) return t;
                                type = ((Double) t).intValue();
                            }
                            if (type == 2) return (double) ((wd + 5) % 7 + 1);
                            if (type == 3) return (double) ((wd + 5) % 7);
                            return (double) wd;
                        }
                    }
                }
                case "DAYS": {
                    Object a = nArg(f, 0), b = nArg(f, 1);
                    if (a instanceof ErrVal) return a;
                    if (b instanceof ErrVal) return b;
                    return Math.floor((Double) a) - Math.floor((Double) b);
                }
                case "ISBLANK":
                    return arg(f, 0) == null;
                case "ISNUMBER":
                    return arg(f, 0) instanceof Double;
                case "ISTEXT":
                    return arg(f, 0) instanceof String;
                case "ISERROR":
                    return arg(f, 0) instanceof ErrVal;
                case "ISNA":
                    return arg(f, 0) == ErrVal.NA;
                case "NA":
                    return ErrVal.NA;
                default:
                    return ErrVal.NAME;
            }
        }

        static boolean wildcard(String text, String pattern) {
            if (pattern.indexOf('*') < 0 && pattern.indexOf('?') < 0) return text.equalsIgnoreCase(pattern);
            StringBuilder re = new StringBuilder("(?is)");
            for (int i = 0; i < pattern.length(); i++) {
                char c = pattern.charAt(i);
                if (c == '~' && i + 1 < pattern.length()) {
                    re.append(java.util.regex.Pattern.quote(String.valueOf(pattern.charAt(++i))));
                } else if (c == '*') re.append(".*");
                else if (c == '?') re.append('.');
                else re.append(java.util.regex.Pattern.quote(String.valueOf(c)));
            }
            return text.matches(re.toString());
        }

        static boolean matches(Object v, Object crit) {
            if (crit instanceof Double) {
                if (v instanceof Double) return ((Double) v).doubleValue() == (Double) crit;
                if (v instanceof String) {
                    Double d = Model.parseNumber((String) v);
                    return d != null && d.doubleValue() == (Double) crit;
                }
                return false;
            }
            if (crit instanceof Boolean) return crit.equals(v);
            String c = crit == null ? "" : crit.toString();
            String op = "=";
            for (String o : new String[]{"<=", ">=", "<>", "<", ">", "="}) {
                if (c.startsWith(o)) {
                    op = o;
                    c = c.substring(o.length());
                    break;
                }
            }
            Double cn = Model.parseNumber(c);
            if (cn != null) {
                if (!(v instanceof Double)) return op.equals("<>");
                int cmp = Double.compare((Double) v, cn);
                return test(op, cmp);
            }
            if (c.isEmpty()) {
                boolean blank = v == null || "".equals(v);
                return op.equals("<>") != blank;
            }
            String vs = v == null ? "" : str(v);
            if (op.equals("=")) return !(v instanceof Double) && wildcard(vs, c);
            if (op.equals("<>")) return !wildcard(vs, c);
            if (!(v instanceof String)) return false;
            return test(op, vs.compareToIgnoreCase(c));
        }

        static boolean test(String op, int cmp) {
            switch (op) {
                case "=":
                    return cmp == 0;
                case "<>":
                    return cmp != 0;
                case "<":
                    return cmp < 0;
                case ">":
                    return cmp > 0;
                case "<=":
                    return cmp <= 0;
                default:
                    return cmp >= 0;
            }
        }
    }

    /** Value of a single cell, used by tests. */
    static Object valueOf(Workbook wb, Sheet s, Cell c) {
        return wb.value(s, c);
    }
}
