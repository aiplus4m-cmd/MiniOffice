package net.topvl.minioffice.slide;

import net.topvl.minioffice.core.Cfb;
import net.topvl.minioffice.core.Util;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/** Text-only preview of legacy PowerPoint 97-2003 (.ppt) files. */
public final class PptReader {
    private PptReader() {
    }

    public static List<List<String>> slides(byte[] data) throws IOException {
        Cfb cfb = new Cfb(data);
        byte[] s = cfb.stream("PowerPoint Document");
        if (s == null) throw new IOException("Not a PowerPoint file");
        Charset cp = Util.charset("windows-1252", Util.legacyCharset());
        List<List<String>> slwt = new ArrayList<>();
        List<List<String>> drawn = new ArrayList<>();
        walk(s, 0, s.length, cp, slwt, drawn, false, false, 0);
        int n = Math.max(slwt.size(), drawn.size());
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            List<String> t = new ArrayList<>();
            if (i < slwt.size()) t.addAll(slwt.get(i));
            if (i < drawn.size()) for (String x : drawn.get(i)) if (!t.contains(x)) t.add(x);
            out.add(t);
        }
        return out;
    }

    private static void walk(byte[] s, int start, int end, Charset cp, List<List<String>> slwt, List<List<String>> drawn,
                             boolean inSlwt, boolean inSlide, int depth) {
        if (depth > 40) return;
        int pos = start;
        while (pos + 8 <= end) {
            int verInst = Util.u16(s, pos);
            int type = Util.u16(s, pos + 2);
            int len = Util.i32(s, pos + 4);
            int body = pos + 8;
            if (len < 0 || body + len > end) break;
            int ver = verInst & 0xF, inst = verInst >> 4;
            if (ver == 0xF) {
                if (type == 0x0FF0) {
                    walk(s, body, body + len, cp, slwt, drawn, inst == 0, false, depth + 1);
                } else if (type == 0x03EE) {
                    drawn.add(new ArrayList<>());
                    walk(s, body, body + len, cp, slwt, drawn, false, true, depth + 1);
                } else if (type == 0x03F0 || type == 0x03F8 || type == 0x0FC8) {
                    // notes, main master, handout: skip
                } else {
                    walk(s, body, body + len, cp, slwt, drawn, inSlwt, inSlide, depth + 1);
                }
            } else {
                if (inSlwt && type == 0x03F3) slwt.add(new ArrayList<>());
                if (type == 0x0FA0 || type == 0x0FA8) {
                    String t;
                    if (type == 0x0FA0) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i + 1 < len; i += 2) sb.append((char) Util.u16(s, body + i));
                        t = sb.toString();
                    } else t = new String(s, body, len, cp);
                    t = t.replace('\r', '\n').replace('\u000B', '\n').trim();
                    if (!t.isEmpty() && !t.startsWith("*")) {
                        if (inSlwt && !slwt.isEmpty()) slwt.get(slwt.size() - 1).add(t);
                        else if (inSlide && !drawn.isEmpty()) drawn.get(drawn.size() - 1).add(t);
                    }
                }
            }
            pos = body + len;
        }
    }

    public static String toHtml(List<List<String>> slides, String title) {
        StringBuilder sb = new StringBuilder();
        sb.append(Util.htmlHead(title, "body{background:#e8eaed}body.night{background:#202124}"
                + ".card{background:#fff;border-radius:6px;padding:14px 18px;margin:0 0 14px 0;box-shadow:0 1px 3px rgba(0,0,0,.3)}"
                + "body.night .card{background:#2d2e30}"
                + ".card h3{margin:0 0 8px 0;color:#1a73e8;font-size:14px}"
                + ".card p:first-of-type{font-weight:bold;font-size:1.15em}"));
        sb.append("<body>");
        int i = 0;
        for (List<String> s : slides) {
            i++;
            sb.append("<div class=\"card\"><h3>").append(i).append(" / ").append(slides.size()).append("</h3>");
            for (String t : s) sb.append("<p>").append(Util.esc(t).replace("\n", "<br>")).append("</p>");
            sb.append("</div>");
        }
        if (slides.isEmpty()) sb.append("<p>(No text found)</p>");
        sb.append("</body></html>");
        return sb.toString();
    }
}
