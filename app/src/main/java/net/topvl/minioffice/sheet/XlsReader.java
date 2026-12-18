package net.topvl.minioffice.sheet;

import net.topvl.minioffice.core.Cfb;
import net.topvl.minioffice.core.Util;
import net.topvl.minioffice.sheet.Model.Cell;
import net.topvl.minioffice.sheet.Model.CellStyle;
import net.topvl.minioffice.sheet.Model.ErrVal;
import net.topvl.minioffice.sheet.Model.Sheet;
import net.topvl.minioffice.sheet.Model.Workbook;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reads cell values from legacy Excel 97-2003 (.xls, BIFF8) workbooks. */
public final class XlsReader {
    private XlsReader() {
    }

    private static final class Rec {
        int type, off, len;
    }

    public static Workbook read(byte[] data) throws IOException {
        Cfb cfb = new Cfb(data);
        byte[] s = cfb.stream("Workbook");
        if (s == null) s = cfb.stream("Book");
        if (s == null) throw new IOException("Not an Excel workbook");
        List<Rec> recs = new ArrayList<>();
        int pos = 0;
        while (pos + 4 <= s.length) {
            Rec r = new Rec();
            r.type = Util.u16(s, pos);
            r.len = Util.u16(s, pos + 2);
            r.off = pos + 4;
            if (r.off + r.len > s.length) break;
            recs.add(r);
            pos = r.off + r.len;
        }
        Workbook wb = new Workbook();
        wb.styles.clear();
        wb.foreignStyles = true;
        List<String> sst = new ArrayList<>();
        Map<Integer, String> formats = new HashMap<>();
        List<int[]> xfs = new ArrayList<>(); // {fontIndex, fmtIndex}
        List<Boolean> fontBold = new ArrayList<>();
        List<Object[]> bounds = new ArrayList<>(); // {offset, name}
        Charset cp = Util.charset("windows-1252", Util.legacyCharset());

        int i = 0;
        // Globals substream
        for (; i < recs.size(); i++) {
            Rec r = recs.get(i);
            if (r.type == 0x0A) {
                i++;
                break;
            }
            switch (r.type) {
                case 0x002F: // FILEPASS
                    throw new IOException("Encrypted workbook");
                case 0x0042: { // CODEPAGE
                    int c = Util.u16(s, r.off);
                    if (c == 1258) cp = Util.charset("windows-1258", cp);
                    else if (c == 1252) cp = Util.charset("windows-1252", cp);
                    break;
                }
                case 0x0085: { // BOUNDSHEET
                    int off = Util.i32(s, r.off);
                    int type = s[r.off + 5] & 0xFF;
                    int cch = s[r.off + 6] & 0xFF;
                    int fl = s[r.off + 7] & 0xFF;
                    String name = (fl & 1) != 0 ? readUtf16(s, r.off + 8, cch) : readChars(s, r.off + 8, cch, cp);
                    if (type == 0) bounds.add(new Object[]{off, name});
                    break;
                }
                case 0x00FC: { // SST
                    List<Rec> parts = new ArrayList<>();
                    parts.add(r);
                    int j = i + 1;
                    while (j < recs.size() && recs.get(j).type == 0x003C) parts.add(recs.get(j++));
                    readSst(s, parts, sst, cp);
                    i = j - 1;
                    break;
                }
                case 0x041E: { // FORMAT
                    int idx = Util.u16(s, r.off);
                    int cch = Util.u16(s, r.off + 2);
                    int flags = s[r.off + 4] & 0xFF;
                    String code = (flags & 1) != 0 ? readUtf16(s, r.off + 5, cch) : readChars(s, r.off + 5, cch, cp);
                    formats.put(idx, code);
                    break;
                }
                case 0x0031: { // FONT
                    int w = Util.u16(s, r.off + 6);
                    fontBold.add(w >= 700);
                    break;
                }
                case 0x00E0: { // XF
                    xfs.add(new int[]{Util.u16(s, r.off), Util.u16(s, r.off + 2)});
                    break;
                }
                default:
                    break;
            }
        }
        for (int[] xf : xfs) {
            CellStyle cs = new CellStyle();
            int fi = xf[0] >= 4 ? xf[0] - 1 : xf[0];
            if (fi >= 0 && fi < fontBold.size()) cs.bold = fontBold.get(fi);
            cs.numFmtId = xf[1];
            cs.numFmt = formats.get(xf[1]);
            cs.isDate = cs.numFmt != null ? NumFmt.isDateCode(cs.numFmt) : NumFmt.isBuiltinDate(xf[1]);
            wb.styles.add(cs);
        }
        if (wb.styles.isEmpty()) wb.styles.add(new CellStyle());

        // Map stream offsets to record indexes.
        Map<Integer, Integer> offToRec = new HashMap<>();
        for (int k = 0; k < recs.size(); k++) offToRec.put(recs.get(k).off - 4, k);
        for (Object[] b : bounds) {
            Sheet sh = new Sheet((String) b[1]);
            wb.sheets.add(sh);
            Integer start = offToRec.get((Integer) b[0]);
            if (start == null) continue;
            Cell pendingString = null;
            for (int k = start + 1; k < recs.size(); k++) {
                Rec r = recs.get(k);
                if (r.type == 0x000A) break;
                int o = r.off;
                switch (r.type) {
                    case 0x00FD: { // LABELSST
                        int idx = Util.i32(s, o + 6);
                        put(sh, Util.u16(s, o), Util.u16(s, o + 2), Util.u16(s, o + 4), idx >= 0 && idx < sst.size() ? sst.get(idx) : "");
                        break;
                    }
                    case 0x0203: // NUMBER
                        put(sh, Util.u16(s, o), Util.u16(s, o + 2), Util.u16(s, o + 4), Util.f64(s, o + 6));
                        break;
                    case 0x027E: // RK
                        put(sh, Util.u16(s, o), Util.u16(s, o + 2), Util.u16(s, o + 4), rk(Util.i32(s, o + 6)));
                        break;
                    case 0x00BD: { // MULRK
                        int row = Util.u16(s, o), col = Util.u16(s, o + 2);
                        int n = (r.len - 6) / 6;
                        for (int q = 0; q < n; q++) {
                            int p = o + 4 + q * 6;
                            put(sh, row, col + q, Util.u16(s, p), rk(Util.i32(s, p + 2)));
                        }
                        break;
                    }
                    case 0x0204: { // LABEL
                        int cch = Util.u16(s, o + 6);
                        int flags = r.len > 8 ? s[o + 8] & 0xFF : 0;
                        String t = (flags & 1) != 0 ? readUtf16(s, o + 9, cch) : readChars(s, o + 9, cch, cp);
                        put(sh, Util.u16(s, o), Util.u16(s, o + 2), Util.u16(s, o + 4), t);
                        break;
                    }
                    case 0x0205: { // BOOLERR
                        int v = s[o + 6] & 0xFF;
                        boolean err = s[o + 7] != 0;
                        put(sh, Util.u16(s, o), Util.u16(s, o + 2), Util.u16(s, o + 4), err ? errCode(v) : (Object) (v != 0));
                        break;
                    }
                    case 0x0006: { // FORMULA (cached result only)
                        int row = Util.u16(s, o), col = Util.u16(s, o + 2), xf = Util.u16(s, o + 4);
                        if (Util.u16(s, o + 12) == 0xFFFF) {
                            int t = s[o + 6] & 0xFF;
                            if (t == 0) pendingString = put(sh, row, col, xf, "");
                            else if (t == 1) put(sh, row, col, xf, s[o + 8] != 0);
                            else if (t == 2) put(sh, row, col, xf, errCode(s[o + 8] & 0xFF));
                        } else put(sh, row, col, xf, Util.f64(s, o + 6));
                        break;
                    }
                    case 0x0207: { // STRING (result of preceding formula)
                        if (pendingString != null) {
                            int cch = Util.u16(s, o);
                            int flags = s[o + 2] & 0xFF;
                            String t = (flags & 1) != 0 ? readUtf16(s, o + 3, cch) : readChars(s, o + 3, cch, cp);
                            pendingString.value = t;
                            pendingString.input = XlsxIO.inputFor(t);
                            pendingString = null;
                        }
                        break;
                    }
                    case 0x007D: { // COLINFO
                        int first = Util.u16(s, o), last = Math.min(Util.u16(s, o + 2), first + 300);
                        float w = Util.u16(s, o + 4) / 256f;
                        for (int c = first; c <= last; c++) sh.colWidths.put(c, w);
                        break;
                    }
                    default:
                        break;
                }
            }
        }
        if (wb.sheets.isEmpty()) wb.sheets.add(new Sheet("Sheet1"));
        wb.markLoaded();
        return wb;
    }

    private static Cell put(Sheet sh, int row, int col, int xf, Object v) {
        Cell c = sh.getOrCreate(row, col);
        c.style = xf;
        c.value = v;
        c.input = XlsxIO.inputFor(v);
        return c;
    }

    private static ErrVal errCode(int v) {
        switch (v) {
            case 0x00:
                return ErrVal.NUL;
            case 0x07:
                return ErrVal.DIV0;
            case 0x0F:
                return ErrVal.VALUE;
            case 0x17:
                return ErrVal.REF;
            case 0x1D:
                return ErrVal.NAME;
            case 0x24:
                return ErrVal.NUM;
            default:
                return ErrVal.NA;
        }
    }

    private static double rk(int rk) {
        double v;
        if ((rk & 2) != 0) v = rk >> 2;
        else v = Double.longBitsToDouble(((long) (rk & 0xFFFFFFFC)) << 32);
        if ((rk & 1) != 0) v /= 100;
        return v;
    }

    private static String readChars(byte[] b, int off, int n, Charset cp) {
        n = Math.max(0, Math.min(n, b.length - off));
        return new String(b, off, n, cp);
    }

    private static String readUtf16(byte[] b, int off, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n && off + i * 2 + 1 < b.length; i++) sb.append((char) Util.u16(b, off + i * 2));
        return sb.toString();
    }

    /** Reader across SST + CONTINUE records. */
    private static final class Cont {
        final byte[] s;
        final List<Rec> parts;
        int pi, pos;

        Cont(byte[] s, List<Rec> parts) {
            this.s = s;
            this.parts = parts;
            pos = parts.get(0).off;
        }

        int end() {
            Rec r = parts.get(pi);
            return r.off + r.len;
        }

        boolean next() {
            if (pi + 1 >= parts.size()) return false;
            pi++;
            pos = parts.get(pi).off;
            return true;
        }

        void ensure(int n) {
            if (pos + n > end()) next();
        }

        int u8() {
            if (pos >= end() && !next()) throw new IndexOutOfBoundsException();
            return s[pos++] & 0xFF;
        }

        int u16() {
            ensure(2);
            int v = Util.u16(s, pos);
            pos += 2;
            return v;
        }

        int i32() {
            ensure(4);
            int v = Util.i32(s, pos);
            pos += 4;
            return v;
        }

        void skip(long n) {
            while (n > 0) {
                int avail = end() - pos;
                if (avail >= n) {
                    pos += (int) n;
                    return;
                }
                n -= avail;
                if (!next()) return;
            }
        }
    }

    private static void readSst(byte[] s, List<Rec> parts, List<String> out, Charset cp) {
        Cont c = new Cont(s, parts);
        try {
            c.i32();
            int unique = c.i32();
            for (int k = 0; k < unique; k++) {
                int cch = c.u16();
                int flags = c.u8();
                boolean high = (flags & 1) != 0;
                int runs = (flags & 8) != 0 ? c.u16() : 0;
                long ext = (flags & 4) != 0 ? c.i32() & 0xFFFFFFFFL : 0;
                StringBuilder sb = new StringBuilder(cch);
                int read = 0;
                while (read < cch) {
                    if (c.pos >= c.end()) {
                        if (!c.next()) break;
                        high = (c.u8() & 1) != 0;
                    }
                    if (high) {
                        if (c.pos + 2 > c.end()) {
                            c.pos = c.end();
                            continue;
                        }
                        sb.append((char) Util.u16(s, c.pos));
                        c.pos += 2;
                    } else {
                        sb.append(new String(s, c.pos, 1, cp));
                        c.pos += 1;
                    }
                    read++;
                }
                c.skip(runs * 4L);
                c.skip(ext);
                out.add(sb.toString());
            }
        } catch (IndexOutOfBoundsException ignored) {
        }
    }
}
