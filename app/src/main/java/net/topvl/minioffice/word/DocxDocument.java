package net.topvl.minioffice.word;

import net.topvl.minioffice.core.Util;
import net.topvl.minioffice.core.XNode;
import net.topvl.minioffice.core.XmlIO;
import net.topvl.minioffice.core.ZipPkg;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Word (.docx) document: HTML rendering for reading, and simple paragraph-level text editing that
 * keeps the rest of the package (styles, images, headers...) intact.
 */
public final class DocxDocument {
    public static final String RES = "https://res.local/";

    public ZipPkg pkg;
    private String mainPart = "word/document.xml";
    private XNode root;
    private XNode body;
    private Map<String, ZipPkg.Rel> rels = new HashMap<>();
    private final Map<String, Style> styles = new HashMap<>();
    private final Map<String, String> numToAbstract = new HashMap<>();
    private final Map<String, XNode> abstractNums = new HashMap<>();
    private final Map<String, int[]> numCounters = new HashMap<>();
    private double defaultSizePt = 11;
    private String defaultFont;

    private static final class Style {
        String id, name, basedOn, type;
        XNode pPr, rPr;
    }

    private static final class Fmt {
        Boolean b, i, u, strike, caps;
        String color, highlight, shd, vert, font;
        Double sz;

        void apply(XNode rPr) {
            if (rPr == null) return;
            for (XNode k : rPr.elements()) {
                switch (k.local()) {
                    case "b":
                        b = on(k);
                        break;
                    case "i":
                        i = on(k);
                        break;
                    case "strike":
                    case "dstrike":
                        strike = on(k);
                        break;
                    case "caps":
                        caps = on(k);
                        break;
                    case "u": {
                        String v = k.a("val");
                        u = v == null || !v.equals("none");
                        break;
                    }
                    case "color": {
                        String v = k.a("val");
                        if (v != null && !v.equalsIgnoreCase("auto") && v.length() == 6) color = v;
                        break;
                    }
                    case "highlight": {
                        String v = k.a("val");
                        if (v != null && !v.equals("none")) highlight = v;
                        break;
                    }
                    case "shd": {
                        String v = k.a("fill");
                        if (v != null && !v.equalsIgnoreCase("auto") && v.length() == 6) shd = v;
                        break;
                    }
                    case "vertAlign":
                        vert = k.a("val");
                        break;
                    case "sz": {
                        int v = k.aInt("val", 0);
                        if (v > 0) sz = v / 2.0;
                        break;
                    }
                    case "rFonts": {
                        String f = k.a("ascii");
                        if (f == null) f = k.a("hAnsi");
                        if (f != null) font = f;
                        break;
                    }
                }
            }
        }

        static boolean on(XNode k) {
            String v = k.a("val");
            return v == null || !(v.equals("0") || v.equals("false") || v.equals("off") || v.equals("none"));
        }
    }

    // ------------------------------------------------------------------ loading

    public static DocxDocument load(byte[] data) throws IOException {
        DocxDocument d = new DocxDocument();
        d.pkg = ZipPkg.read(data);
        d.init();
        return d;
    }

    public static DocxDocument blank() throws IOException {
        DocxDocument d = new DocxDocument();
        d.pkg = blankPackage();
        d.init();
        return d;
    }

    /** Build a new document from plain paragraphs (used to convert legacy .doc for editing). */
    public static DocxDocument fromParagraphs(List<String> paras) throws IOException {
        DocxDocument d = blank();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < paras.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(paras.get(i).replace('\n', ' '));
        }
        d.applyEdit(sb.toString());
        return d;
    }

    private void init() throws IOException {
        Map<String, ZipPkg.Rel> top = pkg.rels("");
        ZipPkg.Rel off = ZipPkg.firstOfType(top, "officeDocument");
        if (off != null && pkg.has(off.target)) mainPart = off.target;
        root = pkg.xml(mainPart);
        if (root == null) throw new IOException("word/document.xml not found");
        body = root.child("body");
        if (body == null) {
            body = XNode.elem(root.pfx() + "body");
            root.add(body);
        }
        rels = pkg.rels(mainPart);
        loadStyles();
        loadNumbering();
    }

    private void loadStyles() {
        ZipPkg.Rel sr = ZipPkg.firstOfType(rels, "styles");
        String path = sr != null ? sr.target : ZipPkg.dir(mainPart) + "styles.xml";
        try {
            XNode s = pkg.xml(path);
            if (s == null) return;
            XNode dd = s.path("docDefaults", "rPrDefault", "rPr");
            if (dd != null) {
                XNode sz = dd.child("sz");
                if (sz != null && sz.aInt("val", 0) > 0) defaultSizePt = sz.aInt("val", 22) / 2.0;
                XNode rf = dd.child("rFonts");
                if (rf != null) defaultFont = rf.a("ascii");
            }
            for (XNode st : s.children("style")) {
                Style y = new Style();
                y.id = st.a("styleId");
                y.type = st.a("type");
                XNode n = st.child("name");
                y.name = n == null ? "" : n.a("val");
                XNode b = st.child("basedOn");
                y.basedOn = b == null ? null : b.a("val");
                y.pPr = st.child("pPr");
                y.rPr = st.child("rPr");
                if (y.id != null) styles.put(y.id, y);
            }
        } catch (IOException ignored) {
        }
    }

    private void loadNumbering() {
        ZipPkg.Rel nr = ZipPkg.firstOfType(rels, "numbering");
        if (nr == null) return;
        try {
            XNode n = pkg.xml(nr.target);
            if (n == null) return;
            for (XNode an : n.children("abstractNum")) abstractNums.put(an.a("abstractNumId"), an);
            for (XNode num : n.children("num")) {
                XNode a = num.child("abstractNumId");
                if (a != null) numToAbstract.put(num.a("numId"), a.a("val"));
            }
        } catch (IOException ignored) {
        }
    }

    // ------------------------------------------------------------------ HTML rendering

    public String toHtml(String title) {
        numCounters.clear();
        StringBuilder sb = new StringBuilder(64 * 1024);
        String font = defaultFont != null ? "font-family:'" + Util.esc(defaultFont) + "',sans-serif;" : "";
        sb.append(Util.htmlHead(title, "body{font-size:" + fmt(defaultSizePt) + "pt;" + font + "}"
                + "h1,h2,h3,h4,h5,h6{margin:.6em 0 .3em 0;line-height:1.25}"
                + "hr.pb{border:0;border-top:1px dashed #999;margin:16px 0}"
                + ".box{border:1px solid #999;padding:6px;margin:4px 0}"
                + ".lbl{display:inline-block;min-width:1.6em}"));
        sb.append("<body>");
        renderBlocks(body, sb);
        sb.append("</body></html>");
        return sb.toString();
    }

    private void renderBlocks(XNode container, StringBuilder sb) {
        for (XNode k : container.elements()) {
            switch (k.local()) {
                case "p":
                    renderParagraph(k, sb);
                    break;
                case "tbl":
                    renderTable(k, sb);
                    break;
                case "sdt": {
                    XNode c = k.child("sdtContent");
                    if (c != null) renderBlocks(c, sb);
                    break;
                }
                case "customXml":
                case "ins":
                case "txbxContent":
                    renderBlocks(k, sb);
                    break;
                default:
                    break;
            }
        }
    }

    private Style style(String id) {
        return id == null ? null : styles.get(id);
    }

    private int headingLevel(String styleId) {
        Style s = style(styleId);
        int guard = 0;
        while (s != null && guard++ < 10) {
            String n = s.name == null ? "" : s.name.toLowerCase(Locale.ROOT);
            if (n.equals("title")) return 1;
            if (n.equals("subtitle")) return 3;
            if (n.startsWith("heading ")) {
                try {
                    int l = Integer.parseInt(n.substring(8).trim());
                    return Math.max(1, Math.min(6, l));
                } catch (NumberFormatException ignored) {
                }
            }
            if (s.pPr != null) {
                XNode ol = s.pPr.child("outlineLvl");
                if (ol != null) {
                    int l = ol.aInt("val", 9);
                    if (l < 6) return l + 1;
                }
            }
            s = style(s.basedOn);
        }
        return 0;
    }

    private void styleChainRpr(String styleId, Fmt f) {
        ArrayList<Style> chain = new ArrayList<>();
        Style s = style(styleId);
        int guard = 0;
        while (s != null && guard++ < 10) {
            chain.add(0, s);
            s = style(s.basedOn);
        }
        for (Style c : chain) f.apply(c.rPr);
    }

    private XNode styleNumPr(String styleId) {
        Style s = style(styleId);
        int guard = 0;
        while (s != null && guard++ < 10) {
            if (s.pPr != null && s.pPr.child("numPr") != null) return s.pPr.child("numPr");
            s = style(s.basedOn);
        }
        return null;
    }

    private void renderParagraph(XNode p, StringBuilder sb) {
        XNode pPr = p.child("pPr");
        String styleId = null;
        StringBuilder css = new StringBuilder();
        String label = null;
        if (pPr != null) {
            XNode ps = pPr.child("pStyle");
            if (ps != null) styleId = ps.a("val");
            XNode jc = pPr.child("jc");
            if (jc != null) {
                String v = jc.a("val");
                if ("center".equals(v)) css.append("text-align:center;");
                else if ("right".equals(v) || "end".equals(v)) css.append("text-align:right;");
                else if ("both".equals(v) || "distribute".equals(v)) css.append("text-align:justify;");
            }
            XNode ind = pPr.child("ind");
            if (ind != null) {
                int left = ind.aInt("left", ind.aInt("start", 0));
                int first = ind.aInt("firstLine", 0);
                int hanging = ind.aInt("hanging", 0);
                if (left > 0) css.append("margin-left:").append(fmt(Math.min(left, 7200) / 20.0)).append("pt;");
                if (first > 0) css.append("text-indent:").append(fmt(first / 20.0)).append("pt;");
                else if (hanging > 0 && left > 0)
                    css.append("text-indent:-").append(fmt(Math.min(hanging, left) / 20.0)).append("pt;");
            }
            XNode shd = pPr.child("shd");
            if (shd != null) {
                String fill = shd.a("fill");
                if (fill != null && fill.length() == 6 && !fill.equalsIgnoreCase("auto"))
                    css.append("background:#").append(fill).append(';');
            }
        }
        XNode numPr = pPr == null ? null : pPr.child("numPr");
        if (numPr == null) numPr = styleNumPr(styleId);
        if (numPr != null) label = numberLabel(numPr);

        int h = headingLevel(styleId);
        String tag = h > 0 ? "h" + h : "p";
        Fmt base = new Fmt();
        styleChainRpr(styleId, base);
        StringBuilder inner = new StringBuilder();
        renderInline(p, base, inner);
        sb.append('<').append(tag);
        if (css.length() > 0) sb.append(" style=\"").append(css).append('"');
        sb.append('>');
        if (label != null) sb.append("<span class=\"lbl\">").append(Util.esc(label)).append("</span> ");
        if (inner.length() == 0 && label == null) sb.append("&nbsp;");
        else sb.append(inner);
        sb.append("</").append(tag).append('>');
    }

    private String numberLabel(XNode numPr) {
        XNode idN = numPr.child("numId");
        if (idN == null) return null;
        String numId = idN.a("val");
        if (numId == null || numId.equals("0")) return null;
        XNode il = numPr.child("ilvl");
        int lvl = il == null ? 0 : Math.max(0, Math.min(8, il.aInt("val", 0)));
        XNode an = abstractNums.get(numToAbstract.get(numId));
        String numFmt = "bullet";
        String lvlText = "\u2022";
        int[] starts = new int[9];
        java.util.Arrays.fill(starts, 1);
        String[] fmts = new String[9];
        if (an != null) {
            for (XNode l : an.children("lvl")) {
                int li = l.aInt("ilvl", 0);
                if (li < 0 || li > 8) continue;
                XNode st = l.child("start");
                if (st != null) starts[li] = st.aInt("val", 1);
                XNode nf = l.child("numFmt");
                fmts[li] = nf == null ? "decimal" : nf.a("val");
                if (li == lvl) {
                    numFmt = fmts[li];
                    XNode lt = l.child("lvlText");
                    lvlText = lt == null ? "" : lt.a("val");
                }
            }
        }
        int[] c = numCounters.get(numId);
        if (c == null) {
            c = new int[9];
            for (int i = 0; i < 9; i++) c[i] = starts[i] - 1;
            numCounters.put(numId, c);
        }
        c[lvl]++;
        for (int i = lvl + 1; i < 9; i++) c[i] = starts[i] - 1;
        if ("bullet".equals(numFmt)) {
            if (lvlText == null || lvlText.isEmpty() || lvlText.charAt(0) >= 0xF000 || lvlText.charAt(0) < 0x20)
                return lvl % 2 == 0 ? "\u2022" : "\u25E6";
            return lvlText;
        }
        if ("none".equals(numFmt)) return null;
        if (lvlText == null) lvlText = "%" + (lvl + 1) + ".";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lvlText.length(); i++) {
            char ch = lvlText.charAt(i);
            if (ch == '%' && i + 1 < lvlText.length() && Character.isDigit(lvlText.charAt(i + 1))) {
                int l = lvlText.charAt(i + 1) - '1';
                i++;
                if (l >= 0 && l < 9) out.append(formatNum(Math.max(c[l], 1), fmts[l] == null ? "decimal" : fmts[l]));
            } else out.append(ch);
        }
        return out.toString();
    }

    private static String formatNum(int n, String f) {
        switch (f) {
            case "lowerLetter":
                return letters(n).toLowerCase(Locale.ROOT);
            case "upperLetter":
                return letters(n);
            case "lowerRoman":
                return roman(n).toLowerCase(Locale.ROOT);
            case "upperRoman":
                return roman(n);
            default:
                return String.valueOf(n);
        }
    }

    private static String letters(int n) {
        StringBuilder sb = new StringBuilder();
        while (n > 0) {
            n--;
            sb.insert(0, (char) ('A' + n % 26));
            n /= 26;
        }
        return sb.toString();
    }

    private static String roman(int n) {
        int[] v = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] s = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length && n > 0; i++)
            while (n >= v[i]) {
                sb.append(s[i]);
                n -= v[i];
            }
        return sb.toString();
    }

    private void renderInline(XNode parent, Fmt base, StringBuilder sb) {
        for (XNode k : parent.elements()) {
            switch (k.local()) {
                case "r":
                    renderRun(k, base, sb);
                    break;
                case "hyperlink": {
                    String href = null;
                    String rid = k.aPfx("id");
                    if (rid != null && rels.containsKey(rid)) href = rels.get(rid).target;
                    else if (k.a("anchor") != null) href = "#" + k.a("anchor");
                    if (href != null) sb.append("<a href=\"").append(Util.esc(href)).append("\">");
                    renderInline(k, base, sb);
                    if (href != null) sb.append("</a>");
                    break;
                }
                case "ins":
                case "smartTag":
                case "fldSimple":
                case "customXml":
                case "moveTo":
                case "dir":
                case "bdo":
                    renderInline(k, base, sb);
                    break;
                case "sdt": {
                    XNode c = k.child("sdtContent");
                    if (c != null) renderInline(c, base, sb);
                    break;
                }
                case "oMath":
                case "oMathPara":
                    sb.append("<i>").append(Util.esc(k.text())).append("</i>");
                    break;
                default:
                    break;
            }
        }
    }

    private void renderRun(XNode r, Fmt base, StringBuilder sb) {
        Fmt f = new Fmt();
        f.b = base.b;
        f.i = base.i;
        f.u = base.u;
        f.strike = base.strike;
        f.color = base.color;
        f.sz = base.sz;
        f.font = base.font;
        f.highlight = base.highlight;
        f.shd = base.shd;
        f.vert = base.vert;
        f.caps = base.caps;
        XNode rPr = r.child("rPr");
        if (rPr != null) {
            XNode rs = rPr.child("rStyle");
            if (rs != null) styleChainRpr(rs.a("val"), f);
            f.apply(rPr);
        }
        StringBuilder content = new StringBuilder();
        for (XNode k : r.elements()) {
            switch (k.local()) {
                case "t":
                    content.append(Util.esc(k.text()));
                    break;
                case "tab":
                case "ptab":
                    content.append("&emsp;");
                    break;
                case "br": {
                    String t = k.a("type");
                    if ("page".equals(t)) content.append("<hr class=\"pb\">");
                    else content.append("<br>");
                    break;
                }
                case "cr":
                    content.append("<br>");
                    break;
                case "noBreakHyphen":
                    content.append('-');
                    break;
                case "drawing":
                case "pict":
                case "object":
                    renderDrawing(k, sb);
                    break;
                case "AlternateContent": {
                    XNode ch = k.child("Choice");
                    if (ch == null) ch = k.child("Fallback");
                    if (ch != null) renderDrawing(ch, sb);
                    break;
                }
                case "footnoteReference":
                case "endnoteReference":
                    content.append("<sup>*</sup>");
                    break;
                default:
                    break;
            }
        }
        if (content.length() == 0) return;
        StringBuilder css = new StringBuilder();
        if (Boolean.TRUE.equals(f.b)) css.append("font-weight:bold;");
        if (Boolean.TRUE.equals(f.i)) css.append("font-style:italic;");
        boolean u = Boolean.TRUE.equals(f.u), s = Boolean.TRUE.equals(f.strike);
        if (u || s)
            css.append("text-decoration:").append(u ? "underline " : "").append(s ? "line-through" : "").append(';');
        if (Boolean.TRUE.equals(f.caps)) css.append("text-transform:uppercase;");
        if (f.color != null) css.append("color:#").append(f.color).append(';');
        if (f.sz != null && Math.abs(f.sz - defaultSizePt) > 0.01)
            css.append("font-size:").append(fmt(f.sz)).append("pt;");
        if (f.highlight != null) css.append("background:").append(highlightCss(f.highlight)).append(';');
        else if (f.shd != null) css.append("background:#").append(f.shd).append(';');
        if (f.font != null && !f.font.equals(defaultFont))
            css.append("font-family:'").append(Util.esc(f.font)).append("',sans-serif;");
        String open = "", close = "";
        if ("superscript".equals(f.vert)) {
            open = "<sup>";
            close = "</sup>";
        } else if ("subscript".equals(f.vert)) {
            open = "<sub>";
            close = "</sub>";
        }
        sb.append(open);
        if (css.length() > 0) sb.append("<span style=\"").append(css).append("\">").append(content).append("</span>");
        else sb.append(content);
        sb.append(close);
    }

    private static String highlightCss(String h) {
        switch (h) {
            case "yellow":
                return "#ffff00";
            case "green":
                return "#00ff00";
            case "cyan":
                return "#00ffff";
            case "magenta":
                return "#ff00ff";
            case "blue":
                return "#0000ff";
            case "red":
                return "#ff0000";
            case "darkBlue":
                return "#000080";
            case "darkCyan":
                return "#008080";
            case "darkGreen":
                return "#008000";
            case "darkMagenta":
                return "#800080";
            case "darkRed":
                return "#800000";
            case "darkYellow":
                return "#808000";
            case "darkGray":
                return "#808080";
            case "lightGray":
                return "#c0c0c0";
            case "black":
                return "#000000";
            default:
                return "#ffff00";
        }
    }

    private void renderDrawing(XNode d, StringBuilder sb) {
        // Images
        List<XNode> blips = d.findAll("blip");
        for (XNode b : blips) {
            String rid = b.a("embed");
            if (rid == null) rid = b.a("link");
            img(rid, d, sb);
        }
        for (XNode im : d.findAll("imagedata")) {
            img(im.aPfx("id"), d, sb);
        }
        // Text boxes
        for (XNode tx : d.findAll("txbxContent")) {
            if (tx.hasAncestor("Fallback") && d.find("Choice") != null) continue;
            sb.append("<div class=\"box\">");
            renderBlocks(tx, sb);
            sb.append("</div>");
        }
    }

    private void img(String rid, XNode d, StringBuilder sb) {
        if (rid == null) return;
        ZipPkg.Rel rel = rels.get(rid);
        if (rel == null || rel.external()) return;
        String e = Util.ext(rel.target);
        if (e.equals("emf") || e.equals("wmf") || e.equals("tif") || e.equals("tiff")) return;
        String w = "";
        XNode ext = d.find("extent");
        if (ext != null) {
            long cx = ext.aLong("cx", 0);
            if (cx > 0) w = " style=\"width:" + (cx / 9525) + "px\"";
        }
        sb.append("<img src=\"").append(RES).append(Util.esc(rel.target)).append('"').append(w).append(">");
    }

    private void renderTable(XNode tbl, StringBuilder sb) {
        final class Cell {
            final StringBuilder html = new StringBuilder();
            int colspan = 1, rowspan = 1;
            String bg;
            boolean skip;
        }
        List<List<Cell>> rows = new ArrayList<>();
        Map<Integer, Cell> vmergeOwner = new HashMap<>();
        for (XNode tr : tbl.children("tr")) {
            List<Cell> row = new ArrayList<>();
            int gc = 0;
            List<XNode> tcs = new ArrayList<>();
            for (XNode k : tr.elements()) {
                if (k.is("tc")) tcs.add(k);
                else if (k.is("sdt")) {
                    XNode c = k.child("sdtContent");
                    if (c != null) tcs.addAll(c.children("tc"));
                }
            }
            for (XNode tc : tcs) {
                Cell c = new Cell();
                XNode tcPr = tc.child("tcPr");
                String vm = null;
                boolean hasVm = false;
                if (tcPr != null) {
                    XNode gs = tcPr.child("gridSpan");
                    if (gs != null) c.colspan = Math.max(1, gs.aInt("val", 1));
                    XNode v = tcPr.child("vMerge");
                    if (v != null) {
                        hasVm = true;
                        vm = v.a("val");
                    }
                    XNode shd = tcPr.child("shd");
                    if (shd != null) {
                        String fill = shd.a("fill");
                        if (fill != null && fill.length() == 6 && !fill.equalsIgnoreCase("auto")) c.bg = fill;
                    }
                }
                if (hasVm && !"restart".equals(vm)) {
                    Cell owner = vmergeOwner.get(gc);
                    if (owner != null) {
                        owner.rowspan++;
                        c.skip = true;
                    }
                } else if (hasVm) {
                    vmergeOwner.put(gc, c);
                } else {
                    vmergeOwner.remove(gc);
                }
                if (!c.skip) renderBlocks(tc, c.html);
                row.add(c);
                gc += c.colspan;
            }
            rows.add(row);
        }
        sb.append("<div class=\"wrap\"><table>");
        for (List<Cell> row : rows) {
            sb.append("<tr>");
            for (Cell c : row) {
                if (c.skip) continue;
                sb.append("<td");
                if (c.colspan > 1) sb.append(" colspan=\"").append(c.colspan).append('"');
                if (c.rowspan > 1) sb.append(" rowspan=\"").append(c.rowspan).append('"');
                if (c.bg != null) sb.append(" style=\"background:#").append(c.bg).append('"');
                sb.append('>').append(c.html).append("</td>");
            }
            sb.append("</tr>");
        }
        sb.append("</table></div>");
    }

    private static String fmt(double d) {
        if (d == Math.rint(d)) return String.valueOf((long) d);
        return String.format(Locale.ROOT, "%.1f", d);
    }

    // ------------------------------------------------------------------ editing

    /** Editable paragraphs in document order (body + table cells). */
    private List<XNode> paragraphs() {
        List<XNode> out = new ArrayList<>();
        collectParas(body, out);
        return out;
    }

    private static void collectParas(XNode n, List<XNode> out) {
        for (XNode k : n.elements()) {
            String l = k.local();
            if (l.equals("p")) out.add(k);
            else if (l.equals("tbl") || l.equals("tr") || l.equals("tc") || l.equals("sdt")
                    || l.equals("sdtContent") || l.equals("customXml") || l.equals("ins")) collectParas(k, out);
        }
    }

    public static String paraText(XNode p) {
        StringBuilder sb = new StringBuilder();
        inlineText(p, sb);
        return sb.toString();
    }

    private static void inlineText(XNode n, StringBuilder sb) {
        for (XNode k : n.elements()) {
            switch (k.local()) {
                case "r":
                    for (XNode c : k.elements()) {
                        switch (c.local()) {
                            case "t":
                                sb.append(c.text());
                                break;
                            case "tab":
                            case "ptab":
                                sb.append('\t');
                                break;
                            case "br":
                            case "cr":
                                sb.append(' ');
                                break;
                            case "noBreakHyphen":
                                sb.append('-');
                                break;
                            default:
                                break;
                        }
                    }
                    break;
                case "hyperlink":
                case "ins":
                case "smartTag":
                case "fldSimple":
                case "customXml":
                case "moveTo":
                case "sdt":
                case "sdtContent":
                case "dir":
                case "bdo":
                    inlineText(k, sb);
                    break;
                default:
                    break;
            }
        }
    }

    public String editText() {
        StringBuilder sb = new StringBuilder();
        List<XNode> ps = paragraphs();
        for (int i = 0; i < ps.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(paraText(ps.get(i)).replace('\n', ' '));
        }
        return sb.toString();
    }

    /** Plain text of the whole document (for sharing / stats). */
    public String plainText() {
        return editText();
    }

    private static final int KEEP = 0, DEL = 1, INS = 2, MOD = 3;

    /**
     * Apply edited text (one line per paragraph). Unchanged paragraphs keep all formatting;
     * changed paragraphs keep paragraph style and first-run formatting.
     *
     * @return true if anything changed.
     */
    public boolean applyEdit(String newText) {
        List<XNode> paras = paragraphs();
        List<String> oldT = new ArrayList<>();
        for (XNode p : paras) oldT.add(paraText(p).replace('\n', ' '));
        String[] nt = newText.split("\n", -1);
        List<String> newT = new ArrayList<>();
        for (String s : nt) newT.add(s.replace("\r", ""));
        if (oldT.equals(newT)) return false;

        int n = oldT.size(), m = newT.size();
        int pre = 0;
        while (pre < n && pre < m && oldT.get(pre).equals(newT.get(pre))) pre++;
        int suf = 0;
        while (suf < n - pre && suf < m - pre && oldT.get(n - 1 - suf).equals(newT.get(m - 1 - suf))) suf++;

        // ops: {type, oldIndex, newIndex}
        List<int[]> ops = new ArrayList<>();
        for (int i = 0; i < pre; i++) ops.add(new int[]{KEEP, i, i});
        int on = n - pre - suf, nn = m - pre - suf;
        List<int[]> mid = new ArrayList<>();
        if ((long) on * nn <= 4_000_000L) {
            int[][] lcs = new int[on + 1][nn + 1];
            for (int i = on - 1; i >= 0; i--)
                for (int j = nn - 1; j >= 0; j--)
                    lcs[i][j] = oldT.get(pre + i).equals(newT.get(pre + j)) ? lcs[i + 1][j + 1] + 1
                            : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            int i = 0, j = 0;
            while (i < on || j < nn) {
                if (i < on && j < nn && oldT.get(pre + i).equals(newT.get(pre + j))) {
                    mid.add(new int[]{KEEP, pre + i, pre + j});
                    i++;
                    j++;
                } else if (j < nn && (i >= on || lcs[i][j + 1] >= lcs[i + 1][j])) {
                    mid.add(new int[]{INS, -1, pre + j});
                    j++;
                } else {
                    mid.add(new int[]{DEL, pre + i, -1});
                    i++;
                }
            }
        } else {
            int k = Math.min(on, nn);
            for (int i = 0; i < k; i++) mid.add(new int[]{MOD, pre + i, pre + i});
            for (int i = k; i < on; i++) mid.add(new int[]{DEL, pre + i, -1});
            for (int j = k; j < nn; j++) mid.add(new int[]{INS, -1, pre + j});
        }
        // Pair runs of DEL/INS into modifications so formatting is preserved.
        int idx = 0;
        while (idx < mid.size()) {
            if (mid.get(idx)[0] == KEEP || mid.get(idx)[0] == MOD) {
                ops.add(mid.get(idx++));
                continue;
            }
            List<int[]> dels = new ArrayList<>(), ins = new ArrayList<>();
            while (idx < mid.size() && (mid.get(idx)[0] == DEL || mid.get(idx)[0] == INS)) {
                if (mid.get(idx)[0] == DEL) dels.add(mid.get(idx));
                else ins.add(mid.get(idx));
                idx++;
            }
            int k = Math.min(dels.size(), ins.size());
            for (int i = 0; i < k; i++) ops.add(new int[]{MOD, dels.get(i)[1], ins.get(i)[2]});
            for (int i = k; i < dels.size(); i++) ops.add(dels.get(i));
            for (int i = k; i < ins.size(); i++) ops.add(ins.get(i));
        }
        for (int i = 0; i < suf; i++) ops.add(new int[]{KEEP, n - suf + i, m - suf + i});

        XNode first = paras.isEmpty() ? null : paras.get(0);
        XNode last = null;
        XNode template = first;
        for (int[] op : ops) {
            switch (op[0]) {
                case KEEP:
                    last = paras.get(op[1]);
                    template = last;
                    break;
                case MOD: {
                    XNode p = paras.get(op[1]);
                    setParaText(p, newT.get(op[2]));
                    last = p;
                    template = p;
                    break;
                }
                case DEL: {
                    XNode p = paras.get(op[1]);
                    boolean onlyInCell = p.parent != null && p.parent.is("tc") && p.parent.children("p").size() <= 1;
                    XNode pPr = p.child("pPr");
                    boolean sect = pPr != null && pPr.child("sectPr") != null;
                    if (onlyInCell || sect) {
                        setParaText(p, "");
                        last = p;
                    } else {
                        if (template == p) template = null;
                        p.remove();
                    }
                    break;
                }
                case INS: {
                    XNode np = newParagraph(template != null ? template : first, newT.get(op[2]));
                    if (last != null && last.parent != null) last.insertAfter(np);
                    else if (first != null && first.parent != null) first.insertBefore(np);
                    else appendToBody(np);
                    last = np;
                    break;
                }
            }
        }
        if (body.children("p").isEmpty() && body.children("tbl").isEmpty()) appendToBody(newParagraph(null, ""));
        return true;
    }

    private void appendToBody(XNode p) {
        XNode sect = body.child("sectPr");
        if (sect != null) sect.insertBefore(p);
        else body.add(p);
    }

    private XNode newParagraph(XNode template, String text) {
        String w = template != null ? template.pfx() : body.pfx();
        XNode p = XNode.elem(w + "p");
        if (template != null) {
            XNode pPr = template.child("pPr");
            if (pPr != null) {
                XNode c = pPr.deepCopy();
                c.removeChildren("sectPr");
                p.add(c);
            }
        }
        XNode rPr = template == null ? null : firstRunProps(template);
        p.add(makeRun(w, rPr, text));
        return p;
    }

    private static XNode firstRunProps(XNode p) {
        for (XNode r : p.findAll("r")) {
            if (r.hasAncestor("pPr")) continue;
            XNode rp = r.child("rPr");
            if (rp != null) return rp;
            if (r.child("t") != null) return null;
        }
        return null;
    }

    private static XNode makeRun(String w, XNode rPr, String text) {
        XNode r = XNode.elem(w + "r");
        if (rPr != null) r.add(rPr.deepCopy());
        String[] parts = text.split("\t", -1);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) r.add(XNode.elem(w + "tab"));
            if (!parts[i].isEmpty()) {
                XNode t = XNode.elem(w + "t");
                t.set("xml:space", "preserve");
                t.add(XNode.textNode(parts[i]));
                r.add(t);
            }
        }
        return r;
    }

    private static boolean hasGraphic(XNode n) {
        return n.find("drawing") != null || n.find("pict") != null || n.find("object") != null
                || n.is("bookmarkStart") || n.is("bookmarkEnd") || n.is("commentRangeStart") || n.is("commentRangeEnd");
    }

    private static void setParaText(XNode p, String text) {
        XNode rPr = firstRunProps(p);
        if (rPr != null) rPr = rPr.deepCopy();
        String w = p.pfx();
        for (int i = p.kids.size() - 1; i >= 0; i--) {
            XNode k = p.kids.get(i);
            if (k.isText()) continue;
            if (k.is("pPr")) continue;
            if (hasGraphic(k)) {
                // Keep pictures but strip their text.
                for (XNode t : k.findAll("t")) t.remove();
                continue;
            }
            k.remove();
        }
        if (!text.isEmpty()) p.add(makeRun(w, rPr, text));
    }

    public byte[] save() throws IOException {
        pkg.put(mainPart, XmlIO.write(root));
        return pkg.write();
    }

    /** Image bytes for the HTML view. */
    public byte[] resource(String path) {
        return pkg.get(path);
    }

    // ------------------------------------------------------------------ blank package

    private static final String W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    private static ZipPkg blankPackage() {
        ZipPkg p = new ZipPkg();
        p.put("[Content_Types].xml", XmlIO.toBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Default Extension=\"png\" ContentType=\"image/png\"/>"
                + "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"
                + "<Override PartName=\"/docProps/app.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>"
                + "</Types>"));
        p.put("_rels/.rels", XmlIO.toBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties\" Target=\"docProps/app.xml\"/>"
                + "</Relationships>"));
        p.put("docProps/app.xml", XmlIO.toBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\"><Application>MiniOffice</Application></Properties>"));
        p.put("word/_rels/document.xml.rels", XmlIO.toBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                + "</Relationships>"));
        p.put("word/styles.xml", XmlIO.toBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<w:styles xmlns:w=\"" + W_NS + "\">"
                + "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\" w:eastAsia=\"Arial\" w:cs=\"Arial\"/>"
                + "<w:sz w:val=\"24\"/><w:szCs w:val=\"24\"/><w:lang w:val=\"vi-VN\"/></w:rPr></w:rPrDefault>"
                + "<w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"276\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>"
                + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/></w:style>"
                + "</w:styles>"));
        p.put("word/document.xml", XmlIO.toBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<w:document xmlns:w=\"" + W_NS + "\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                + "<w:body><w:p/><w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>"
                + "<w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1701\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/>"
                + "</w:sectPr></w:body></w:document>"));
        return p;
    }
}
