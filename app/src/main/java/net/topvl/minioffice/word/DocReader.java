package net.topvl.minioffice.word;

import net.topvl.minioffice.core.Cfb;
import net.topvl.minioffice.core.Util;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/** Text extraction from legacy Word 97-2003 (.doc) files using the piece table. */
public final class DocReader {
    private DocReader() {
    }

    public static List<String> paragraphs(byte[] data) throws IOException {
        Cfb cfb = new Cfb(data);
        byte[] wd = cfb.stream("WordDocument");
        if (wd == null || wd.length < 0x1AA) throw new IOException("Not a Word document");
        int ident = Util.u16(wd, 0);
        if (ident != 0xA5EC && ident != 0xA5DC) throw new IOException("Unsupported Word format");
        int flags = Util.u16(wd, 0x0A);
        if ((flags & 0x0100) != 0) throw new IOException("Encrypted document");
        int nFib = Util.u16(wd, 2);
        if (nFib < 101) throw new IOException("Word 6/95 documents are not supported");
        boolean table1 = (flags & 0x0200) != 0;
        byte[] tbl = cfb.stream(table1 ? "1Table" : "0Table");
        int ccpText = Util.i32(wd, 0x4C);
        int fcClx = Util.i32(wd, 0x1A2);
        int lcbClx = Util.i32(wd, 0x1A6);
        Charset cp = Util.charset("windows-1252", Util.legacyCharset());
        StringBuilder text = new StringBuilder();
        if (tbl != null && lcbClx > 0 && fcClx >= 0 && fcClx + lcbClx <= tbl.length) {
            int pos = fcClx;
            int end = fcClx + lcbClx;
            while (pos < end && tbl[pos] == 0x01) {
                int cb = Util.u16(tbl, pos + 1);
                pos += 3 + cb;
            }
            if (pos < end && tbl[pos] == 0x02) {
                int lcb = Util.i32(tbl, pos + 1);
                int plc = pos + 5;
                int nPieces = (lcb - 4) / 12;
                for (int i = 0; i < nPieces; i++) {
                    int cpStart = Util.i32(tbl, plc + i * 4);
                    int cpEnd = Util.i32(tbl, plc + (i + 1) * 4);
                    int pcd = plc + (nPieces + 1) * 4 + i * 8;
                    int fc = Util.i32(tbl, pcd + 2);
                    boolean compressed = (fc & 0x40000000) != 0;
                    int len = cpEnd - cpStart;
                    if (len <= 0) continue;
                    if (compressed) {
                        int off = (fc & 0x3FFFFFFF) / 2;
                        if (off + len > wd.length) len = Math.max(0, wd.length - off);
                        text.append(new String(wd, off, len, cp));
                    } else {
                        int off = fc;
                        if (off + len * 2 > wd.length) len = Math.max(0, (wd.length - off) / 2);
                        for (int k = 0; k < len; k++) text.append((char) Util.u16(wd, off + k * 2));
                    }
                    if (text.length() >= ccpText && ccpText > 0) break;
                }
            }
        }
        if (text.length() == 0) {
            // Fallback: fcMin..fcMac as 8-bit text.
            int fcMin = Util.i32(wd, 0x18), fcMac = Util.i32(wd, 0x1C);
            if (fcMin > 0 && fcMac > fcMin && fcMac <= wd.length)
                text.append(new String(wd, fcMin, fcMac - fcMin, cp));
        }
        if (ccpText > 0 && text.length() > ccpText) text.setLength(ccpText);
        return split(clean(text));
    }

    private static String clean(StringBuilder t) {
        StringBuilder out = new StringBuilder(t.length());
        int depth = 0;
        boolean[] inInstr = new boolean[64];
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == 0x13) {
                depth++;
                if (depth < 64) inInstr[depth] = true;
                continue;
            }
            if (c == 0x14) {
                if (depth > 0 && depth < 64) inInstr[depth] = false;
                continue;
            }
            if (c == 0x15) {
                if (depth > 0) depth--;
                continue;
            }
            if (depth > 0 && depth < 64 && inInstr[depth]) continue;
            switch (c) {
                case '\r':
                    out.append('\n');
                    break;
                case 0x0B:
                case 0x0C:
                case 0x0E:
                    out.append('\n');
                    break;
                case 0x07:
                    out.append('\u0007');
                    break;
                case 0x1E:
                    out.append('-');
                    break;
                case 0x1F:
                    break;
                case 0xA0:
                    out.append(' ');
                    break;
                case '\t':
                    out.append('\t');
                    break;
                default:
                    if (c >= 0x20) out.append(c);
            }
        }
        return out.toString();
    }

    private static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        // Row end: cell mark immediately followed by a row-end mark.
        s = s.replace("\u0007\u0007", "\n").replace("\u0007\n", "\n").replace("\u0007", "  |  ");
        for (String line : s.split("\n", -1)) out.add(line);
        while (!out.isEmpty() && out.get(out.size() - 1).trim().isEmpty()) out.remove(out.size() - 1);
        return out;
    }

    public static String toHtml(List<String> paras, String title) {
        StringBuilder sb = new StringBuilder();
        sb.append(Util.htmlHead(title, "body{font-size:12pt}"));
        sb.append("<body>");
        for (String p : paras) {
            if (p.trim().isEmpty()) sb.append("<p>&nbsp;</p>");
            else sb.append("<p>").append(Util.esc(p).replace("\t", "&emsp;")).append("</p>");
        }
        sb.append("</body></html>");
        return sb.toString();
    }
}
