package net.topvl.minioffice.core;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Parse and write {@link XNode} trees. */
public final class XmlIO {
    private XmlIO() {
    }

    public static XmlPullParser newParser(InputStream in) throws IOException {
        return newParser(in, false);
    }

    public static XmlPullParser newParser(InputStream in, boolean relaxed) throws IOException {
        try {
            XmlPullParserFactory f = XmlPullParserFactory.newInstance();
            f.setNamespaceAware(false);
            XmlPullParser p = f.newPullParser();
            if (relaxed) {
                try {
                    p.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true);
                } catch (Exception ignored) {
                }
            }
            try {
                p.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
            } catch (Exception ignored) {
            }
            p.setInput(in, null);
            return p;
        } catch (XmlPullParserException e) {
            throw new IOException(e);
        }
    }

    public static XNode parse(byte[] data) throws IOException {
        if (data == null) return null;
        return parse(new ByteArrayInputStream(stripBom(data)));
    }

    private static byte[] stripBom(byte[] d) {
        if (d.length >= 3 && (d[0] & 0xFF) == 0xEF && (d[1] & 0xFF) == 0xBB && (d[2] & 0xFF) == 0xBF) {
            byte[] r = new byte[d.length - 3];
            System.arraycopy(d, 3, r, 0, r.length);
            return r;
        }
        return d;
    }

    /** Lenient parse for (X)HTML-ish content (unknown entities, unclosed tags). */
    public static XNode parseRelaxed(byte[] data) throws IOException {
        if (data == null) return null;
        return parse(new ByteArrayInputStream(stripBom(data)), true);
    }

    public static XNode parse(InputStream in) throws IOException {
        return parse(in, false);
    }

    public static XNode parse(InputStream in, boolean relaxed) throws IOException {
        XmlPullParser p = newParser(in, relaxed);
        try {
            XNode root = null;
            XNode cur = null;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    XNode n = XNode.elem(p.getName());
                    int ac = p.getAttributeCount();
                    for (int i = 0; i < ac; i++) n.attrs.put(p.getAttributeName(i), p.getAttributeValue(i));
                    if (cur == null) {
                        root = n;
                    } else {
                        cur.add(n);
                    }
                    cur = n;
                } else if (ev == XmlPullParser.END_TAG) {
                    if (cur != null) cur = cur.parent;
                } else if (ev == XmlPullParser.TEXT) {
                    if (cur != null) {
                        String t = p.getText();
                        if (t != null && t.length() > 0) {
                            int n = cur.kids.size();
                            if (n > 0 && cur.kids.get(n - 1).isText()) cur.kids.get(n - 1).text += t;
                            else cur.add(XNode.textNode(t));
                        }
                    }
                }
                ev = p.next();
            }
            if (root == null) throw new IOException("Empty XML");
            return root;
        } catch (XmlPullParserException e) {
            throw new IOException("XML error: " + e.getMessage(), e);
        }
    }

    public static byte[] write(XNode root) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n");
        writeNode(root, sb);
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void writeNode(XNode n, StringBuilder sb) {
        if (n.isText()) {
            escape(n.text, sb, false);
            return;
        }
        sb.append('<').append(n.name);
        for (Map.Entry<String, String> e : n.attrs.entrySet()) {
            sb.append(' ').append(e.getKey()).append("=\"");
            escape(e.getValue(), sb, true);
            sb.append('"');
        }
        if (n.kids.isEmpty()) {
            sb.append("/>");
            return;
        }
        sb.append('>');
        for (XNode k : n.kids) writeNode(k, sb);
        sb.append("</").append(n.name).append('>');
    }

    public static void escape(String s, StringBuilder sb, boolean attr) {
        if (s == null) return;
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
                    if (attr) sb.append("&quot;");
                    else sb.append(c);
                    break;
                case '\n':
                    if (attr) sb.append("&#10;");
                    else sb.append(c);
                    break;
                case '\r':
                    sb.append("&#13;");
                    break;
                case '\t':
                    if (attr) sb.append("&#9;");
                    else sb.append(c);
                    break;
                default:
                    // Drop characters that are illegal in XML 1.0.
                    if (c < 0x20) break;
                    if (c == 0xFFFE || c == 0xFFFF) break;
                    sb.append(c);
            }
        }
    }

    public static byte[] toBytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] concat(ByteArrayOutputStream bos) {
        return bos.toByteArray();
    }
}
