package net.topvl.minioffice.sheet;

import net.topvl.minioffice.sheet.Model.CellStyle;
import net.topvl.minioffice.sheet.Model.ErrVal;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Locale;

/** Number/date formatting for cell display. */
public final class NumFmt {
    private NumFmt() {
    }

    public static String format(Object v, CellStyle st) {
        if (v == null) return "";
        if (v instanceof String) return (String) v;
        if (v instanceof Boolean) return ((Boolean) v) ? "TRUE" : "FALSE";
        if (v instanceof ErrVal) return ((ErrVal) v).code;
        if (!(v instanceof Double)) return v.toString();
        double d = (Double) v;
        if (st == null) return general(d);
        String code = st.numFmt;
        if (st.isDate) return formatDate(d, code == null ? builtinDate(st.numFmtId) : code);
        if (code == null) code = builtin(st.numFmtId);
        if (code == null) return general(d);
        return formatCode(d, code);
    }

    public static String general(double d) {
        if (Double.isNaN(d)) return "#NUM!";
        if (Double.isInfinite(d)) return "#DIV/0!";
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        double a = Math.abs(d);
        if (a >= 1e11 || a < 1e-9) return String.format(Locale.ROOT, "%.5E", d);
        BigDecimal b = new BigDecimal(d).round(new MathContext(11, RoundingMode.HALF_UP)).stripTrailingZeros();
        return b.toPlainString();
    }

    static String builtin(int id) {
        switch (id) {
            case 1:
                return "0";
            case 2:
                return "0.00";
            case 3:
                return "#,##0";
            case 4:
                return "#,##0.00";
            case 9:
                return "0%";
            case 10:
                return "0.00%";
            case 11:
                return "0.00E+00";
            case 37:
            case 38:
                return "#,##0";
            case 39:
            case 40:
                return "#,##0.00";
            default:
                return null;
        }
    }

    static String builtinDate(int id) {
        switch (id) {
            case 18:
                return "h:mm AM/PM";
            case 19:
                return "h:mm:ss AM/PM";
            case 20:
                return "h:mm";
            case 21:
                return "h:mm:ss";
            case 22:
                return "dd/mm/yyyy h:mm";
            case 45:
                return "mm:ss";
            case 46:
                return "[h]:mm:ss";
            case 47:
                return "mm:ss.0";
            default:
                return "dd/mm/yyyy";
        }
    }

    public static boolean isBuiltinDate(int id) {
        return (id >= 14 && id <= 22) || (id >= 45 && id <= 47) || (id >= 27 && id <= 36) || (id >= 50 && id <= 58);
    }

    /** True if a custom number format code represents a date/time. */
    public static boolean isDateCode(String code) {
        if (code == null) return false;
        String s = code;
        int semi = s.indexOf(';');
        if (semi >= 0) s = s.substring(0, semi);
        StringBuilder clean = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') {
                q = !q;
                continue;
            }
            if (q) continue;
            if (c == '\\' || c == '_') {
                i++;
                continue;
            }
            if (c == '[') {
                int e = s.indexOf(']', i);
                if (e < 0) break;
                String in = s.substring(i + 1, e).toLowerCase(Locale.ROOT);
                if (in.equals("h") || in.equals("hh") || in.equals("m") || in.equals("mm") || in.equals("s") || in.equals("ss"))
                    clean.append('h');
                i = e;
                continue;
            }
            clean.append(Character.toLowerCase(c));
        }
        String c = clean.toString();
        if (c.contains("general")) return false;
        return c.matches(".*[dmyhs].*") && !c.matches(".*[0#?].*");
    }

    private static String section(String code, double d) {
        String[] secs = code.split(";", -1);
        if (secs.length == 1) return secs[0];
        if (d > 0 || secs.length < 2) return secs[0];
        if (d < 0) return secs[1];
        return secs.length >= 3 ? secs[2] : secs[0];
    }

    public static String formatCode(double d, String code) {
        if (code == null || code.isEmpty() || code.equalsIgnoreCase("General") || code.equals("@")) return general(d);
        if (isDateCode(code)) return formatDate(d, code);
        String[] secs = code.split(";", -1);
        String sec = section(code, d);
        boolean negSection = d < 0 && secs.length >= 2;
        double v = negSection ? -d : d;
        // Strip colors, conditions and locale markers; keep currency symbol of [$x-yyy].
        StringBuilder prefix = new StringBuilder(), suffix = new StringBuilder(), pat = new StringBuilder();
        boolean seenDigit = false;
        for (int i = 0; i < sec.length(); i++) {
            char c = sec.charAt(i);
            if (c == '[') {
                int e = sec.indexOf(']', i);
                if (e < 0) break;
                String in = sec.substring(i + 1, e);
                if (in.startsWith("$")) {
                    int dash = in.indexOf('-');
                    String sym = dash > 0 ? in.substring(1, dash) : in.substring(1);
                    (seenDigit ? suffix : prefix).append(sym);
                }
                i = e;
                continue;
            }
            if (c == '"') {
                int e = sec.indexOf('"', i + 1);
                if (e < 0) e = sec.length();
                (seenDigit ? suffix : prefix).append(sec, i + 1, e);
                i = e;
                continue;
            }
            if (c == '\\' && i + 1 < sec.length()) {
                (seenDigit ? suffix : prefix).append(sec.charAt(++i));
                continue;
            }
            if (c == '_' || c == '*') {
                i++;
                if (c == '_') (seenDigit ? suffix : prefix).append(' ');
                continue;
            }
            if (c == '0' || c == '#' || c == '?' || c == '.' || c == ',') {
                if (seenDigit && suffix.length() > 0) {
                    // digits after literal text: treat literal as part of suffix anyway
                }
                seenDigit = true;
                pat.append(c);
                continue;
            }
            if (c == 'E' || c == 'e') {
                pat.append('E');
                seenDigit = true;
                continue;
            }
            if (c == '%') {
                (seenDigit ? suffix : prefix).append('%');
                v *= 100;
                continue;
            }
            if (c == '+' || c == '-') {
                if (pat.length() > 0 && pat.charAt(pat.length() - 1) == 'E') {
                    pat.append(c);
                    continue;
                }
            }
            (seenDigit ? suffix : prefix).append(c);
        }
        String p = pat.toString();
        if (p.isEmpty()) return prefix.toString() + suffix;
        String num;
        int ePos = p.indexOf('E');
        if (ePos >= 0) {
            String mant = p.substring(0, ePos);
            int dec = decimals(mant);
            num = String.format(Locale.ROOT, "%." + dec + "E", v).replace("E+0", "E+").replace("E-0", "E-");
        } else {
            // Trailing commas scale by 1000.
            while (p.endsWith(",")) {
                p = p.substring(0, p.length() - 1);
                v /= 1000;
            }
            int dec = decimals(p);
            int optional = 0;
            int dot = p.indexOf('.');
            if (dot >= 0) for (int i = dot + 1; i < p.length(); i++) if (p.charAt(i) == '#') optional++;
            boolean group = p.contains(",");
            BigDecimal b = new BigDecimal(Math.abs(v)).setScale(dec + optional, RoundingMode.HALF_UP);
            String s = b.toPlainString();
            String ip = s, fp = "";
            int di = s.indexOf('.');
            if (di >= 0) {
                ip = s.substring(0, di);
                fp = s.substring(di + 1);
            }
            // remove optional trailing zeros
            int keep = fp.length();
            while (keep > dec && fp.charAt(keep - 1) == '0') keep--;
            fp = fp.substring(0, keep);
            int minInt = 0;
            String intPat = dot >= 0 ? p.substring(0, dot) : p;
            for (char c : intPat.toCharArray()) if (c == '0') minInt++;
            if (ip.equals("0") && minInt == 0) ip = "";
            while (ip.length() < minInt) ip = "0" + ip;
            if (group) {
                StringBuilder g = new StringBuilder();
                for (int i = 0; i < ip.length(); i++) {
                    if (i > 0 && (ip.length() - i) % 3 == 0) g.append(',');
                    g.append(ip.charAt(i));
                }
                ip = g.toString();
            }
            num = fp.isEmpty() ? (dot >= 0 && dec > 0 ? ip + "." : ip) : ip + "." + fp;
            if (num.endsWith(".")) num = num.substring(0, num.length() - 1);
            if (num.isEmpty()) num = "0";
            if (v < 0 && !negSection && new BigDecimal(Math.abs(v)).setScale(dec + optional, RoundingMode.HALF_UP).signum() != 0)
                num = "-" + num;
        }
        return prefix + num + suffix;
    }

    private static int decimals(String p) {
        int dot = p.indexOf('.');
        if (dot < 0) return 0;
        int n = 0;
        for (int i = dot + 1; i < p.length(); i++) if (p.charAt(i) == '0') n++;
        return n;
    }

    // ------------------------------------------------------------------ dates

    public static long daysFromCivil(int y, int m, int d) {
        y -= m <= 2 ? 1 : 0;
        long era = (y >= 0 ? y : y - 399) / 400;
        long yoe = y - era * 400;
        long doy = (153L * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097 + doe - 719468;
    }

    public static int[] civilFromDays(long z) {
        z += 719468;
        long era = (z >= 0 ? z : z - 146096) / 146097;
        long doe = z - era * 146097;
        long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        long y = yoe + era * 400;
        long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        long mp = (5 * doy + 2) / 153;
        long d = doy - (153 * mp + 2) / 5 + 1;
        long m = mp + (mp < 10 ? 3 : -9);
        return new int[]{(int) (y + (m <= 2 ? 1 : 0)), (int) m, (int) d};
    }

    /** Parse "dd/mm/yyyy" or "yyyy-mm-dd" into an Excel serial, or null. */
    public static Double parseDate(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4})").matcher(s.trim());
        int y, mo, d;
        if (m.matches()) {
            d = Integer.parseInt(m.group(1));
            mo = Integer.parseInt(m.group(2));
            y = Integer.parseInt(m.group(3));
        } else {
            m = java.util.regex.Pattern.compile("(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[T ].*)?").matcher(s.trim());
            if (!m.matches()) return null;
            y = Integer.parseInt(m.group(1));
            mo = Integer.parseInt(m.group(2));
            d = Integer.parseInt(m.group(3));
        }
        if (mo < 1 || mo > 12 || d < 1 || d > 31) return null;
        return (double) (daysFromCivil(y, mo, d) + 25569);
    }

    public static String formatDate(double serial, String code) {
        if (serial < 0 || serial > 2958465) return general(serial);
        long days = (long) Math.floor(serial);
        long secs = Math.round((serial - days) * 86400);
        if (secs >= 86400) {
            days++;
            secs -= 86400;
        }
        int[] ymd = civilFromDays(days - 25569);
        int hh = (int) (secs / 3600), mi = (int) (secs / 60 % 60), ss = (int) (secs % 60);
        String sec = code.split(";", -1)[0];
        boolean ampm = sec.toUpperCase(Locale.ROOT).contains("AM/PM");
        StringBuilder out = new StringBuilder();
        String lower = sec.toLowerCase(Locale.ROOT);
        int i = 0;
        boolean lastWasHour = false;
        while (i < sec.length()) {
            char c = lower.charAt(i);
            if (sec.charAt(i) == '"') {
                int e = sec.indexOf('"', i + 1);
                if (e < 0) e = sec.length();
                out.append(sec, i + 1, e);
                i = e + 1;
                continue;
            }
            if (c == '\\' && i + 1 < sec.length()) {
                out.append(sec.charAt(i + 1));
                i += 2;
                continue;
            }
            if (c == '[') {
                int e = sec.indexOf(']', i);
                if (e < 0) break;
                String in = lower.substring(i + 1, e);
                if (in.startsWith("h")) out.append(days * 24 + hh);
                else if (in.startsWith("m")) out.append((days * 24 + hh) * 60 + mi);
                i = e + 1;
                continue;
            }
            if (lower.startsWith("am/pm", i)) {
                out.append(hh < 12 ? "AM" : "PM");
                i += 5;
                continue;
            }
            int run = 1;
            while (i + run < sec.length() && lower.charAt(i + run) == c) run++;
            switch (c) {
                case 'y':
                    out.append(run <= 2 ? String.format(Locale.ROOT, "%02d", ymd[0] % 100) : String.valueOf(ymd[0]));
                    break;
                case 'd':
                    if (run == 1) out.append(ymd[2]);
                    else if (run == 2) out.append(String.format(Locale.ROOT, "%02d", ymd[2]));
                    else out.append(dow(days, run > 3));
                    break;
                case 'm': {
                    boolean minute = lastWasHour || nextIsSecond(lower, i + run);
                    if (minute) out.append(run == 1 ? String.valueOf(mi) : String.format(Locale.ROOT, "%02d", mi));
                    else if (run == 1) out.append(ymd[1]);
                    else if (run == 2) out.append(String.format(Locale.ROOT, "%02d", ymd[1]));
                    else out.append(month(ymd[1], run > 3));
                    break;
                }
                case 'h': {
                    int h = ampm ? (hh % 12 == 0 ? 12 : hh % 12) : hh;
                    out.append(run == 1 ? String.valueOf(h) : String.format(Locale.ROOT, "%02d", h));
                    break;
                }
                case 's':
                    out.append(run == 1 ? String.valueOf(ss) : String.format(Locale.ROOT, "%02d", ss));
                    break;
                case '.':
                case ',':
                case '0':
                    if (c == '0') break;
                    out.append(sec.charAt(i));
                    break;
                default:
                    for (int k = 0; k < run; k++) out.append(sec.charAt(i + k));
            }
            if (c == 'h') lastWasHour = true;
            else if (Character.isLetter(c)) lastWasHour = false;
            i += run;
        }
        return out.toString();
    }

    private static boolean nextIsSecond(String s, int from) {
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == 's') return true;
            if (Character.isLetter(c)) return false;
        }
        return false;
    }

    private static final String[] MONTHS = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
    private static final String[] MONTHS_L = {"January", "February", "March", "April", "May", "June", "July", "August",
            "September", "October", "November", "December"};
    private static final String[] DOW = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
    private static final String[] DOW_L = {"Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"};

    private static String month(int m, boolean longName) {
        return longName ? MONTHS_L[m - 1] : MONTHS[m - 1];
    }

    private static String dow(long serialDays, boolean longName) {
        int wd = (int) Math.floorMod(serialDays - 1, 7L);
        return longName ? DOW_L[wd] : DOW[wd];
    }
}
