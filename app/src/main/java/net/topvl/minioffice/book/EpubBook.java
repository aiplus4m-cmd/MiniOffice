package net.topvl.minioffice.book;

import net.topvl.minioffice.core.XNode;
import net.topvl.minioffice.core.XmlIO;
import net.topvl.minioffice.core.ZipPkg;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** EPUB 2/3 container: spine, table of contents and resources. */
public final class EpubBook {
    public ZipPkg pkg;
    public String title = "";
    public String author = "";
    public final List<String> spine = new ArrayList<>();
    public final List<TocEntry> toc = new ArrayList<>();

    public static final class TocEntry {
        public String label, href;
        public int depth;
    }

    public static EpubBook load(byte[] data) throws IOException {
        EpubBook b = new EpubBook();
        b.pkg = ZipPkg.read(data);
        String opf = null;
        XNode container = b.pkg.xml("META-INF/container.xml");
        if (container != null) {
            XNode rf = container.find("rootfile");
            if (rf != null) opf = rf.a("full-path");
        }
        if (opf == null) {
            for (String k : b.pkg.entries.keySet()) if (k.toLowerCase(Locale.ROOT).endsWith(".opf")) opf = k;
        }
        if (opf == null) throw new IOException("Invalid EPUB (no OPF)");
        XNode o = XmlIO.parseRelaxed(b.pkg.get(opf));
        if (o == null) throw new IOException("Invalid EPUB (OPF missing)");
        String base = ZipPkg.dir(opf);
        XNode meta = o.child("metadata");
        if (meta != null) {
            XNode t = meta.find("title");
            if (t != null) b.title = t.text().trim();
            XNode c = meta.find("creator");
            if (c != null) b.author = c.text().trim();
        }
        Map<String, String> hrefs = new HashMap<>();
        String navPath = null;
        XNode manifest = o.child("manifest");
        if (manifest != null) {
            for (XNode it : manifest.children("item")) {
                String href = ZipPkg.resolve(base, it.a("href"));
                hrefs.put(it.a("id"), href);
                String props = it.a("properties");
                if (props != null && props.contains("nav")) navPath = href;
            }
        }
        XNode sp = o.child("spine");
        String ncxPath = null;
        if (sp != null) {
            if (sp.a("toc") != null) ncxPath = hrefs.get(sp.a("toc"));
            for (XNode ir : sp.children("itemref")) {
                String h = hrefs.get(ir.a("idref"));
                if (h != null && b.pkg.has(h)) b.spine.add(h);
            }
        }
        if (ncxPath == null) {
            for (String h : hrefs.values()) if (h.toLowerCase(Locale.ROOT).endsWith(".ncx")) ncxPath = h;
        }
        try {
            if (navPath != null) b.readNav(navPath);
        } catch (Exception ignored) {
        }
        if (b.toc.isEmpty() && ncxPath != null) {
            try {
                b.readNcx(ncxPath);
            } catch (Exception ignored) {
            }
        }
        if (b.toc.isEmpty()) {
            int i = 1;
            for (String s : b.spine) {
                TocEntry e = new TocEntry();
                e.label = i++ + ". " + s.substring(s.lastIndexOf('/') + 1);
                e.href = s;
                b.toc.add(e);
            }
        }
        if (b.spine.isEmpty()) throw new IOException("EPUB has no readable chapters");
        return b;
    }

    private void readNav(String path) throws IOException {
        XNode h = XmlIO.parseRelaxed(pkg.get(path));
        if (h == null) return;
        XNode navToc = null;
        for (XNode nav : h.findAll("nav")) {
            String t = nav.a("type");
            if (t != null && t.contains("toc")) {
                navToc = nav;
                break;
            }
            if (navToc == null) navToc = nav;
        }
        if (navToc == null) return;
        XNode ol = navToc.find("ol");
        if (ol != null) navList(ol, ZipPkg.dir(path), 0);
    }

    private void navList(XNode ol, String base, int depth) {
        for (XNode li : ol.children("li")) {
            XNode a = li.child("a");
            if (a == null) a = li.child("span");
            if (a != null) {
                TocEntry e = new TocEntry();
                e.label = a.text().trim().replaceAll("\\s+", " ");
                String href = a.a("href");
                if (href != null) {
                    e.href = resolveWithFragment(base, href);
                    e.depth = depth;
                    if (!e.label.isEmpty()) toc.add(e);
                }
            }
            XNode sub = li.child("ol");
            if (sub != null) navList(sub, base, depth + 1);
        }
    }

    private void readNcx(String path) throws IOException {
        XNode n = XmlIO.parseRelaxed(pkg.get(path));
        if (n == null) return;
        XNode map = n.child("navMap");
        if (map != null) navPoints(map, ZipPkg.dir(path), 0);
    }

    private void navPoints(XNode parent, String base, int depth) {
        for (XNode np : parent.children("navPoint")) {
            XNode label = np.find("text");
            XNode content = np.child("content");
            if (label != null && content != null && content.a("src") != null) {
                TocEntry e = new TocEntry();
                e.label = label.text().trim().replaceAll("\\s+", " ");
                e.href = resolveWithFragment(base, content.a("src"));
                e.depth = depth;
                toc.add(e);
            }
            navPoints(np, base, depth + 1);
        }
    }

    private static String resolveWithFragment(String base, String href) {
        String frag = "";
        int h = href.indexOf('#');
        if (h >= 0) {
            frag = href.substring(h);
            href = href.substring(0, h);
        }
        return (href.isEmpty() ? "" : ZipPkg.resolve(base, href)) + frag;
    }

    /** Index of a spine item for a package path (fragment ignored), or -1. */
    public int spineIndex(String path) {
        if (path == null) return -1;
        int h = path.indexOf('#');
        if (h >= 0) path = path.substring(0, h);
        for (int i = 0; i < spine.size(); i++) if (spine.get(i).equalsIgnoreCase(path)) return i;
        return -1;
    }

    /** Insert reader CSS into an (X)HTML chapter. */
    public static byte[] injectCss(byte[] html, String css) {
        return injectCssString(new String(html, StandardCharsets.UTF_8), css).getBytes(StandardCharsets.UTF_8);
    }

    public static String injectCssString(String s, String css) {
        String style = "<style type=\"text/css\">" + css + "</style>";
        String lower = s.toLowerCase(Locale.ROOT);
        int i = lower.indexOf("</head>");
        if (i >= 0) s = s.substring(0, i) + style + s.substring(i);
        else {
            int b = lower.indexOf("<body");
            if (b >= 0) s = s.substring(0, b) + "<head>" + style + "</head>" + s.substring(b);
            else s = style + s;
        }
        return s;
    }
}
