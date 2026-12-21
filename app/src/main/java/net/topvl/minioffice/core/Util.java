package net.topvl.minioffice.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Portable helpers (no Android dependencies). */
public final class Util {
    private Util() {
    }

    public static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[32768];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    public static String ext(String name) {
        if (name == null) return "";
        int q = name.indexOf('?');
        if (q >= 0) name = name.substring(0, q);
        int i = name.lastIndexOf('.');
        if (i < 0 || i == name.length() - 1) return "";
        return name.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    public static String esc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '<':
                    sb.append("&lt;");
                    break;
                case '>':
                    sb.append("&gt;");
                    break;
                case '&':
                    sb.append("&amp;");
                    break;
                case '"':
                    sb.append("&quot;");
                    break;
                default:
                    sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Decode text with BOM detection, UTF-8 validation and a legacy fallback. */
    public static String decodeText(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF)
            return new String(b, 3, b.length - 3, StandardCharsets.UTF_8);
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE)
            return new String(b, 2, b.length - 2, StandardCharsets.UTF_16LE);
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF)
            return new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE);
        CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return dec.decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return new String(b, legacyCharset());
        }
    }

    public static Charset legacyCharset() {
        for (String n : new String[]{"windows-1258", "windows-1252", "ISO-8859-1"}) {
            try {
                if (Charset.isSupported(n)) return Charset.forName(n);
            } catch (Exception ignored) {
            }
        }
        return StandardCharsets.ISO_8859_1;
    }

    public static Charset charset(String name, Charset def) {
        try {
            if (name != null && Charset.isSupported(name)) return Charset.forName(name);
        } catch (Exception ignored) {
        }
        return def;
    }

    public static int u16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    public static int i32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    public static int be16(byte[] b, int o) {
        return ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF);
    }

    public static int be32(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    public static long i64(byte[] b, int o) {
        return (i32(b, o) & 0xFFFFFFFFL) | ((long) i32(b, o + 4) << 32);
    }

    public static double f64(byte[] b, int o) {
        return Double.longBitsToDouble(i64(b, o));
    }

    private static final String B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

    public static byte[] base64Decode(String s) {
        int[] map = new int[128];
        java.util.Arrays.fill(map, -1);
        for (int i = 0; i < 64; i++) map[B64.charAt(i)] = i;
        map['-'] = 62;
        map['_'] = 63;
        ByteArrayOutputStream bos = new ByteArrayOutputStream(s.length() * 3 / 4);
        int acc = 0, bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 128 || map[c] < 0) continue;
            acc = (acc << 6) | map[c];
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                bos.write((acc >> bits) & 0xFF);
            }
        }
        return bos.toByteArray();
    }

    public static String base64Encode(byte[] b) {
        StringBuilder sb = new StringBuilder((b.length + 2) / 3 * 4);
        int i = 0;
        while (i + 2 < b.length) {
            int v = ((b[i] & 0xFF) << 16) | ((b[i + 1] & 0xFF) << 8) | (b[i + 2] & 0xFF);
            sb.append(B64.charAt(v >> 18)).append(B64.charAt((v >> 12) & 63)).append(B64.charAt((v >> 6) & 63)).append(B64.charAt(v & 63));
            i += 3;
        }
        int rem = b.length - i;
        if (rem == 1) {
            int v = (b[i] & 0xFF) << 16;
            sb.append(B64.charAt(v >> 18)).append(B64.charAt((v >> 12) & 63)).append("==");
        } else if (rem == 2) {
            int v = ((b[i] & 0xFF) << 16) | ((b[i + 1] & 0xFF) << 8);
            sb.append(B64.charAt(v >> 18)).append(B64.charAt((v >> 12) & 63)).append(B64.charAt((v >> 6) & 63)).append('=');
        }
        return sb.toString();
    }

    public static String mimeFor(String path) {
        switch (ext(path)) {
            case "png":
                return "image/png";
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "gif":
                return "image/gif";
            case "bmp":
                return "image/bmp";
            case "webp":
                return "image/webp";
            case "svg":
                return "image/svg+xml";
            case "css":
                return "text/css";
            case "js":
                return "application/javascript";
            case "xhtml":
            case "xht":
                return "application/xhtml+xml";
            case "html":
            case "htm":
                return "text/html";
            case "ttf":
                return "font/ttf";
            case "otf":
                return "font/otf";
            case "woff":
                return "font/woff";
            case "woff2":
                return "font/woff2";
            case "xml":
            case "ncx":
            case "opf":
                return "application/xml";
            default:
                return "application/octet-stream";
        }
    }

    /** Common HTML head for converted documents. */
    public static String htmlHead(String title, String extraCss) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, maximum-scale=8, user-scalable=yes\">"
                + "<title>" + esc(title) + "</title><style>"
                + "html{-webkit-text-size-adjust:100%}"
                + "body{font-family:sans-serif;margin:0;padding:14px;line-height:1.45;color:#202124;background:#fff;word-wrap:break-word;overflow-wrap:break-word}"
                + "img{max-width:100%;height:auto}"
                + "table{border-collapse:collapse;margin:8px 0;max-width:100%}"
                + "td,th{border:1px solid #bbb;padding:4px 6px;vertical-align:top}"
                + "p{margin:0 0 .45em 0}"
                + ".wrap{overflow-x:auto}"
                + "body.night{background:#121212;color:#ddd}"
                + "body.night td,body.night th{border-color:#555}"
                + "body.night a{color:#8ab4f8}"
                + (extraCss == null ? "" : extraCss)
                + "@media print{html,body,body.night{background:#fff !important;color:#000 !important}"
                + "body.night td,body.night th{border-color:#999 !important}body.night a{color:#1a0dab !important}"
                + "table,tr,img{page-break-inside:avoid;break-inside:avoid}}"
                + "</style></head>";
    }
}
