package net.topvl.minioffice.book;

import net.topvl.minioffice.core.Util;
import net.topvl.minioffice.core.XNode;
import net.topvl.minioffice.core.XmlIO;
import net.topvl.minioffice.core.ZipPkg;

import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** FictionBook 2 (.fb2 / .fb2.zip) to HTML. */
public final class Fb2Converter {
    private final Map<String, String> images = new HashMap<>();

    public static String toHtml(byte[] data, String fallbackTitle) throws IOException {
        if (ZipPkg.isZip(data)) {
            ZipPkg z = ZipPkg.read(data);
            byte[] inner = null;
            for (Map.Entry<String, byte[]> e : z.entries.entrySet())
                if (e.getKey().toLowerCase(Locale.ROOT).endsWith(".fb2")) inner = e.getValue();
            if (inner == null) throw new IOException("No .fb2 inside archive");
            data = inner;
        }
        XNode root = XmlIO.parseRelaxed(data);
        return new Fb2Converter().convert(root, fallbackTitle);
    }

    private String convert(XNode root, String fallbackTitle) {
        for (XNode b : root.children("binary")) {
            String id = b.a("id");
            String type = b.a("content-type");
            if (id != null) images.put(id, "data:" + (type == null ? "image/jpeg" : type) + ";base64," + b.text().replaceAll("\\s", ""));
        }
        String title = fallbackTitle;
        String author = "";
        XNode ti = root.path("description", "title-info");
        if (ti != null) {
            XNode bt = ti.child("book-title");
            if (bt != null) title = bt.text().trim();
            XNode a = ti.child("author");
            if (a != null) {
                StringBuilder sb = new StringBuilder();
                for (String part : new String[]{"first-name", "middle-name", "last-name"}) {
                    XNode n = a.child(part);
                    if (n != null) sb.append(n.text().trim()).append(' ');
                }
                author = sb.toString().trim();
            }
        }
        StringBuilder sb = new StringBuilder(128 * 1024);
        sb.append(Util.htmlHead(title, "body{font-size:17px;line-height:1.6;padding:16px 18px}"
                + "p{text-indent:1.2em;margin:0 0 .35em 0;text-align:justify}"
                + "h1,h2,h3,h4{text-align:center;text-indent:0}"
                + ".epigraph,.cite{margin:1em 2em;font-style:italic}.v{text-indent:0;margin:0}"
                + ".stanza{margin:1em 0 1em 2em}.author{text-align:center;color:#666;text-indent:0}"
                + ".cover{text-align:center}"));
        sb.append("<body>");
        if (ti != null) {
            XNode cover = ti.path("coverpage", "image");
            if (cover != null) {
                String src = imgSrc(cover);
                if (src != null) sb.append("<div class=\"cover\"><img src=\"").append(src).append("\"></div>");
            }
        }
        sb.append("<h1>").append(Util.esc(title)).append("</h1>");
        if (!author.isEmpty()) sb.append("<p class=\"author\">").append(Util.esc(author)).append("</p>");
        for (XNode body : root.children("body")) {
            if ("notes".equals(body.a("name"))) sb.append("<hr>");
            block(body, sb, 1);
        }
        sb.append("</body></html>");
        return sb.toString();
    }

    private String imgSrc(XNode img) {
        String href = img.a("href");
        if (href == null) return null;
        if (href.startsWith("#")) return images.get(href.substring(1));
        return null;
    }

    private void block(XNode n, StringBuilder sb, int depth) {
        for (XNode k : n.elements()) {
            switch (k.local()) {
                case "section":
                    if (k.a("id") != null) sb.append("<a id=\"").append(Util.esc(k.a("id"))).append("\"></a>");
                    block(k, sb, depth + 1);
                    break;
                case "title": {
                    int h = Math.min(4, Math.max(2, depth));
                    sb.append("<h").append(h).append('>');
                    boolean first = true;
                    for (XNode p : k.elements()) {
                        if (!first) sb.append("<br>");
                        inline(p, sb);
                        first = false;
                    }
                    sb.append("</h").append(h).append('>');
                    break;
                }
                case "subtitle":
                    sb.append("<h4>");
                    inline(k, sb);
                    sb.append("</h4>");
                    break;
                case "p":
                    sb.append("<p>");
                    inline(k, sb);
                    sb.append("</p>");
                    break;
                case "empty-line":
                    sb.append("<br>");
                    break;
                case "image": {
                    String src = imgSrc(k);
                    if (src != null) sb.append("<p style=\"text-align:center;text-indent:0\"><img src=\"").append(src).append("\"></p>");
                    break;
                }
                case "epigraph":
                case "cite":
                    sb.append("<div class=\"").append(k.local()).append("\">");
                    block(k, sb, depth);
                    sb.append("</div>");
                    break;
                case "text-author":
                    sb.append("<p class=\"author\">");
                    inline(k, sb);
                    sb.append("</p>");
                    break;
                case "poem":
                    block(k, sb, depth);
                    break;
                case "stanza":
                    sb.append("<div class=\"stanza\">");
                    block(k, sb, depth);
                    sb.append("</div>");
                    break;
                case "v":
                    sb.append("<p class=\"v\">");
                    inline(k, sb);
                    sb.append("</p>");
                    break;
                case "table":
                    sb.append("<div class=\"wrap\"><table>");
                    for (XNode tr : k.children("tr")) {
                        sb.append("<tr>");
                        for (XNode td : tr.elements()) {
                            String tag = td.is("th") ? "th" : "td";
                            sb.append('<').append(tag).append('>');
                            inline(td, sb);
                            sb.append("</").append(tag).append('>');
                        }
                        sb.append("</tr>");
                    }
                    sb.append("</table></div>");
                    break;
                default:
                    break;
            }
        }
    }

    private void inline(XNode n, StringBuilder sb) {
        if (n.kids == null) return;
        for (XNode k : n.kids) {
            if (k.isText()) {
                sb.append(Util.esc(k.text));
                continue;
            }
            switch (k.local()) {
                case "strong":
                    sb.append("<b>");
                    inline(k, sb);
                    sb.append("</b>");
                    break;
                case "emphasis":
                    sb.append("<i>");
                    inline(k, sb);
                    sb.append("</i>");
                    break;
                case "strikethrough":
                    sb.append("<s>");
                    inline(k, sb);
                    sb.append("</s>");
                    break;
                case "sup":
                case "sub":
                case "code":
                    sb.append('<').append(k.local()).append('>');
                    inline(k, sb);
                    sb.append("</").append(k.local()).append('>');
                    break;
                case "a": {
                    String href = k.a("href");
                    sb.append("<a href=\"").append(Util.esc(href == null ? "#" : href)).append("\">");
                    inline(k, sb);
                    sb.append("</a>");
                    break;
                }
                case "image": {
                    String src = imgSrc(k);
                    if (src != null) sb.append("<img src=\"").append(src).append("\">");
                    break;
                }
                default:
                    inline(k, sb);
            }
        }
    }
}
