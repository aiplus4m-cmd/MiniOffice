package net.topvl.minioffice.book;

import net.topvl.minioffice.core.Util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Mobipocket / Kindle (.mobi, .azw, .azw3, .prc) reader for DRM-free, PalmDOC-compressed books. */
public final class MobiReader {
    public static final String RES = "https://res.local/mobi/";
    private byte[] d;
    private int[] recOff;
    private int firstImage = -1;
    public String title = "";

    public static MobiReader open(byte[] data) throws IOException {
        MobiReader m = new MobiReader();
        m.d = data;
        if (data.length < 78 + 8) throw new IOException("Not a MOBI file");
        int n = Util.be16(data, 76);
        m.recOff = new int[n + 1];
        for (int i = 0; i < n; i++) m.recOff[i] = Util.be32(data, 78 + i * 8);
        m.recOff[n] = data.length;
        return m;
    }

    private byte[] record(int i) {
        if (i < 0 || i + 1 >= recOff.length) return null;
        int a = recOff[i], b = recOff[i + 1];
        if (a < 0 || b > d.length || b < a) return null;
        byte[] r = new byte[b - a];
        System.arraycopy(d, a, r, 0, r.length);
        return r;
    }

    public byte[] image(int recindex) {
        if (firstImage < 0) return null;
        return record(firstImage + recindex - 1);
    }

    public String html() throws IOException {
        byte[] r0 = record(0);
        if (r0 == null || r0.length < 16) throw new IOException("Not a MOBI file");
        int compression = Util.be16(r0, 0);
        int textRecords = Util.be16(r0, 8);
        int encryption = Util.be16(r0, 12);
        if (encryption != 0) throw new IOException("DRM-protected book (not supported)");
        if (compression != 1 && compression != 2)
            throw new IOException("Unsupported compression (HUFF/CDIC)");
        Charset cs = StandardCharsets.UTF_8;
        int extraFlags = 0;
        if (r0.length >= 0x84 && r0[16] == 'M' && r0[17] == 'O' && r0[18] == 'B' && r0[19] == 'I') {
            int hlen = Util.be32(r0, 20);
            int enc = Util.be32(r0, 28);
            if (enc == 1252) cs = Util.charset("windows-1252", StandardCharsets.ISO_8859_1);
            firstImage = Util.be32(r0, 108);
            int nameOff = Util.be32(r0, 84), nameLen = Util.be32(r0, 88);
            if (nameOff > 0 && nameLen > 0 && nameOff + nameLen <= r0.length) title = new String(r0, nameOff, nameLen, cs);
            if (hlen >= 0xE4 && r0.length >= 16 + 0xF4) extraFlags = Util.be16(r0, 0xF2);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 1; i <= textRecords; i++) {
            byte[] r = record(i);
            if (r == null) break;
            int len = r.length - trailing(r, extraFlags);
            if (len <= 0) continue;
            if (compression == 2) palmdoc(r, len, out);
            else out.write(r, 0, len);
        }
        String text = new String(out.toByteArray(), cs);
        return clean(text);
    }

    private static int trailing(byte[] r, int flags) {
        int num = 0;
        int size = r.length;
        int f = flags >> 1;
        while (f != 0) {
            if ((f & 1) != 0) {
                int pos = size - num;
                int bitpos = 0, result = 0;
                while (pos > 0) {
                    int v = r[pos - 1] & 0xFF;
                    result |= (v & 0x7F) << bitpos;
                    bitpos += 7;
                    pos--;
                    if ((v & 0x80) != 0 || bitpos >= 28) break;
                }
                num += result;
            }
            f >>= 1;
        }
        if ((flags & 1) != 0 && size - num - 1 >= 0) num += (r[size - num - 1] & 0x3) + 1;
        return Math.min(num, size);
    }

    private static void palmdoc(byte[] in, int len, ByteArrayOutputStream out) {
        byte[] buf = new byte[8192];
        int o = 0;
        int i = 0;
        while (i < len) {
            int c = in[i++] & 0xFF;
            if (o + 16 > buf.length) buf = java.util.Arrays.copyOf(buf, buf.length * 2);
            if (c >= 1 && c <= 8) {
                for (int k = 0; k < c && i < len; k++) buf[o++] = in[i++];
            } else if (c < 0x80) {
                buf[o++] = (byte) c;
            } else if (c >= 0xC0) {
                buf[o++] = ' ';
                buf[o++] = (byte) (c ^ 0x80);
            } else {
                if (i >= len) break;
                int c2 = in[i++] & 0xFF;
                int x = (c << 8) | c2;
                int dist = (x >> 3) & 0x7FF;
                int n = (x & 7) + 3;
                if (dist == 0 || dist > o) continue;
                for (int k = 0; k < n; k++) {
                    if (o >= buf.length) buf = java.util.Arrays.copyOf(buf, buf.length * 2);
                    buf[o] = buf[o - dist];
                    o++;
                }
            }
        }
        out.write(buf, 0, o);
    }

    private static final Pattern RECINDEX = Pattern.compile("recindex=[\"']?0*(\\d+)[\"']?", Pattern.CASE_INSENSITIVE);
    private static final Pattern KINDLE_EMBED = Pattern.compile("kindle:embed:([0-9A-Va-v]{4})(\\?mime=[^\"')]*)?");

    private static String clean(String t) {
        t = t.replace("<mbp:pagebreak/>", "<hr>").replace("<mbp:pagebreak />", "<hr>");
        Matcher m = RECINDEX.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) m.appendReplacement(sb, "src=\"" + RES + m.group(1) + "\"");
        m.appendTail(sb);
        t = sb.toString();
        m = KINDLE_EMBED.matcher(t);
        sb = new StringBuffer();
        while (m.find()) {
            int idx = Integer.parseInt(m.group(1).toUpperCase(), 32);
            m.appendReplacement(sb, RES + idx);
        }
        m.appendTail(sb);
        t = sb.toString();
        // Strip filepos links (not supported)
        t = t.replaceAll("(?i)filepos=[\"']?\\d+[\"']?", "");
        int body = t.toLowerCase().indexOf("<body");
        String content = t;
        if (body >= 0) {
            int gt = t.indexOf('>', body);
            int end = t.toLowerCase().lastIndexOf("</body>");
            content = t.substring(gt + 1, end > gt ? end : t.length());
        }
        return content;
    }

    public String toHtml(String fallbackTitle) throws IOException {
        String content = html();
        String t = title.isEmpty() ? fallbackTitle : title;
        return Util.htmlHead(t, "body{font-size:17px;line-height:1.6;padding:16px 18px}p{margin:0 0 .5em 0}")
                + "<body>" + content + "</body></html>";
    }
}
