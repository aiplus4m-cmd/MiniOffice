package net.topvl.minioffice.slide;

import net.topvl.minioffice.core.Util;
import net.topvl.minioffice.core.XNode;
import net.topvl.minioffice.core.ZipPkg;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Renders PowerPoint (.pptx) slides to positioned HTML (read-only). */
public final class PptxConverter {
    public static final String RES = "https://res.local/";
    private static final double EMU_PER_PX = 12700.0; // 1 px in our layout == 1 pt

    private final ZipPkg pkg;
    private long slideW = 9144000, slideH = 6858000;
    private int slideCount;

    private PptxConverter(ZipPkg pkg) {
        this.pkg = pkg;
    }

    public static PptxConverter open(byte[] data) throws IOException {
        return new PptxConverter(ZipPkg.read(data));
    }

    public byte[] resource(String path) {
        return pkg.get(path);
    }

    public int slideCount() {
        return slideCount;
    }

    /** Per-part rendering context. */
    private static final class Part {
        String path;
        XNode root;
        Map<String, ZipPkg.Rel> rels;
    }

    private static final class Theme {
        final Map<String, String> colors = new HashMap<>();
        String majorFont, minorFont;
    }

    private static final class Ctx {
        Part slide, layout, master;
        Theme theme;
    }

    private Part part(String path) throws IOException {
        if (path == null || !pkg.has(path)) return null;
        Part p = new Part();
        p.path = path;
        p.root = pkg.xml(path);
        p.rels = pkg.rels(path);
        return p;
    }

    private Part related(Part from, String type) throws IOException {
        if (from == null) return null;
        ZipPkg.Rel r = ZipPkg.firstOfType(from.rels, type);
        return r == null ? null : part(r.target);
    }

    private final Map<String, Theme> themeCache = new HashMap<>();

    private Theme theme(Part master) throws IOException {
        Theme t = new Theme();
        if (master == null) return t;
        ZipPkg.Rel r = ZipPkg.firstOfType(master.rels, "theme");
        if (r == null) return t;
        if (themeCache.containsKey(r.target)) return themeCache.get(r.target);
        XNode th = pkg.xml(r.target);
        if (th != null) {
            XNode cs = th.find("clrScheme");
            if (cs != null) {
                for (XNode c : cs.elements()) {
                    XNode srgb = c.child("srgbClr");
                    XNode sys = c.child("sysClr");
                    String v = srgb != null ? srgb.a("val") : sys != null ? sys.a("lastClr") : null;
                    if (v != null) t.colors.put(c.local(), v);
                }
            }
            XNode fs = th.find("fontScheme");
            if (fs != null) {
                XNode maj = fs.path("majorFont", "latin"), min = fs.path("minorFont", "latin");
                if (maj != null) t.majorFont = maj.a("typeface");
                if (min != null) t.minorFont = min.a("typeface");
            }
        }
        themeCache.put(r.target, t);
        return t;
    }

    public String render(String title) throws IOException {
        ZipPkg.Rel off = ZipPkg.firstOfType(pkg.rels(""), "officeDocument");
        String presPath = off != null ? off.target : "ppt/presentation.xml";
        Part pres = part(presPath);
        if (pres == null) throw new IOException("Not a presentation");
        XNode sz = pres.root.child("sldSz");
        if (sz != null) {
            slideW = sz.aLong("cx", slideW);
            slideH = sz.aLong("cy", slideH);
        }
        List<String> slides = new ArrayList<>();
        XNode lst = pres.root.child("sldIdLst");
        if (lst != null) {
            for (XNode id : lst.children("sldId")) {
                ZipPkg.Rel r = pres.rels.get(id.aPfx("id"));
                if (r != null) slides.add(r.target);
            }
        }
        double w = slideW / EMU_PER_PX, h = slideH / EMU_PER_PX;
        StringBuilder sb = new StringBuilder(64 * 1024);
        sb.append(Util.htmlHead(title,
                "body{background:#e8eaed;padding:8px}"
                        + "body.night{background:#202124}"
                        + ".sw{margin:0 auto 14px auto;position:relative;overflow:hidden;box-shadow:0 1px 4px rgba(0,0,0,.35);background:#fff}"
                        + ".s{position:absolute;left:0;top:0;transform-origin:0 0;overflow:hidden;font-family:sans-serif;color:#000}"
                        + ".s div,.s img{position:absolute;box-sizing:border-box}"
                        + ".s .tx{display:flex;flex-direction:column;overflow:visible;line-height:1.15}"
                        + ".s .tx p{margin:0;white-space:pre-wrap;word-wrap:break-word}"
                        + ".s table{position:absolute;border-collapse:collapse;table-layout:fixed}"
                        + ".s td{border:1px solid #999;padding:3px 5px;vertical-align:top;overflow:hidden}"
                        + ".num{text-align:center;color:#666;font-size:12px;margin:-10px 0 10px 0}"
                        + "body.night .num{color:#aaa}"
                        + "@media print{body{padding:0 !important}.sw{box-shadow:none !important;margin:0 auto !important;"
                        + "page-break-inside:avoid;break-inside:avoid;page-break-after:always;break-after:page}.num{display:none}}"));
        sb.append("<body>");
        int n = 0;
        for (String path : slides) {
            n++;
            Ctx ctx = new Ctx();
            ctx.slide = part(path);
            if (ctx.slide == null) continue;
            ctx.layout = related(ctx.slide, "slideLayout");
            ctx.master = related(ctx.layout, "slideMaster");
            ctx.theme = theme(ctx.master);
            sb.append("<div class=\"sw\" data-w=\"").append(fmt(w)).append("\" data-h=\"").append(fmt(h)).append("\">");
            sb.append("<div class=\"s\" style=\"width:").append(fmt(w)).append("px;height:").append(fmt(h)).append("px;")
                    .append(background(ctx)).append("\">");
            boolean showMaster = !"0".equals(ctx.slide.root.a("showMasterSp"));
            if (showMaster && ctx.layout != null && !"0".equals(ctx.layout.root.a("showMasterSp")) && ctx.master != null)
                renderTree(ctx, ctx.master, spTree(ctx.master), Xf.IDENT, sb, false);
            if (showMaster && ctx.layout != null) renderTree(ctx, ctx.layout, spTree(ctx.layout), Xf.IDENT, sb, false);
            renderTree(ctx, ctx.slide, spTree(ctx.slide), Xf.IDENT, sb, true);
            sb.append("</div></div><div class=\"num\">").append(n).append(" / ").append(slides.size()).append("</div>");
        }
        slideCount = n;
        if (slides.isEmpty()) sb.append("<p>(No slides)</p>");
        sb.append("<script>function fit(){var ws=document.querySelectorAll('.sw');var W=document.body.clientWidth-16;"
                + "for(var i=0;i<ws.length;i++){var e=ws[i];var w=+e.getAttribute('data-w'),h=+e.getAttribute('data-h');"
                + "var s=W/w;e.style.width=(w*s)+'px';e.style.height=(h*s)+'px';e.firstChild.style.transform='scale('+s+')';}}"
                + "window.addEventListener('resize',fit);fit();</script>");
        sb.append("</body></html>");
        return sb.toString();
    }

    private static XNode spTree(Part p) {
        if (p == null) return null;
        XNode cSld = p.root.child("cSld");
        return cSld == null ? null : cSld.child("spTree");
    }

    private String background(Ctx ctx) {
        for (Part p : new Part[]{ctx.slide, ctx.layout, ctx.master}) {
            if (p == null) continue;
            XNode cSld = p.root.child("cSld");
            XNode bg = cSld == null ? null : cSld.child("bg");
            if (bg == null) continue;
            XNode bgPr = bg.child("bgPr");
            if (bgPr != null) {
                XNode blip = bgPr.path("blipFill", "blip");
                if (blip != null) {
                    String src = imageSrc(p, blip.a("embed"));
                    if (src != null)
                        return "background:url('" + src + "') center/cover no-repeat;";
                }
                String c = fillColor(ctx, bgPr);
                if (c != null) return "background:" + c + ";";
            }
            XNode ref = bg.child("bgRef");
            if (ref != null) {
                String c = color(ctx, ref);
                if (c != null) return "background:" + c + ";";
            }
        }
        return "background:#fff;";
    }

    // ------------------------------------------------------------------ transforms

    private static final class Xf {
        static final Xf IDENT = new Xf(0, 0, 1, 1);
        final double ox, oy, sx, sy;

        Xf(double ox, double oy, double sx, double sy) {
            this.ox = ox;
            this.oy = oy;
            this.sx = sx;
            this.sy = sy;
        }

        double x(double v) {
            return ox + v * sx;
        }

        double y(double v) {
            return oy + v * sy;
        }
    }

    private static final class Box {
        double x, y, w, h, rot;
        boolean flipH, flipV;
    }

    private static Box box(XNode xfrm) {
        if (xfrm == null) return null;
        XNode off = xfrm.child("off"), ext = xfrm.child("ext");
        if (off == null || ext == null) return null;
        Box b = new Box();
        b.x = off.aLong("x", 0);
        b.y = off.aLong("y", 0);
        b.w = ext.aLong("cx", 0);
        b.h = ext.aLong("cy", 0);
        b.rot = xfrm.aLong("rot", 0) / 60000.0;
        b.flipH = "1".equals(xfrm.a("flipH"));
        b.flipV = "1".equals(xfrm.a("flipV"));
        return b;
    }

    private String boxCss(Box b, Xf xf) {
        double x = xf.x(b.x) / EMU_PER_PX, y = xf.y(b.y) / EMU_PER_PX;
        double w = b.w * xf.sx / EMU_PER_PX, h = b.h * xf.sy / EMU_PER_PX;
        StringBuilder s = new StringBuilder();
        s.append("left:").append(fmt(x)).append("px;top:").append(fmt(y)).append("px;width:").append(fmt(w))
                .append("px;height:").append(fmt(h)).append("px;");
        StringBuilder t = new StringBuilder();
        if (b.rot != 0) t.append("rotate(").append(fmt(b.rot)).append("deg) ");
        if (b.flipH) t.append("scaleX(-1) ");
        if (b.flipV) t.append("scaleY(-1) ");
        if (t.length() > 0) s.append("transform:").append(t).append(';');
        return s.toString();
    }

    // ------------------------------------------------------------------ placeholders

    private static XNode ph(XNode sp) {
        for (String nv : new String[]{"nvSpPr", "nvPicPr", "nvGraphicFramePr", "nvGrpSpPr"}) {
            XNode n = sp.child(nv);
            if (n != null) {
                XNode nvPr = n.child("nvPr");
                if (nvPr != null) return nvPr.child("ph");
            }
        }
        return null;
    }

    private static String phType(XNode ph) {
        String t = ph.a("type");
        return t == null ? "body" : t;
    }

    private static String phCategory(String type) {
        switch (type) {
            case "title":
            case "ctrTitle":
                return "title";
            case "body":
            case "subTitle":
            case "obj":
                return "body";
            default:
                return "other";
        }
    }

    /** Find the matching placeholder shape in a layout or master. */
    private static XNode findPh(Part p, XNode ph) {
        XNode tree = spTree(p);
        if (tree == null || ph == null) return null;
        String idx = ph.a("idx");
        String type = phType(ph);
        XNode byType = null;
        for (XNode sp : tree.findAll("sp")) {
            XNode o = ph(sp);
            if (o == null) continue;
            if (idx != null && idx.equals(o.a("idx")) && !"0".equals(idx)) return sp;
            String ot = phType(o);
            if (byType == null && (ot.equals(type) || phCategory(ot).equals(phCategory(type)) && !phCategory(type).equals("other")))
                byType = sp;
        }
        return byType;
    }

    // ------------------------------------------------------------------ shapes

    private void renderTree(Ctx ctx, Part p, XNode tree, Xf xf, StringBuilder sb, boolean isSlide) {
        if (tree == null) return;
        for (XNode k : tree.elements()) {
            try {
                switch (k.local()) {
                    case "sp":
                        if (!isSlide && ph(k) != null) break; // layout/master placeholders are prompts
                        renderShape(ctx, p, k, xf, sb);
                        break;
                    case "pic":
                        if (!isSlide && ph(k) != null) break;
                        renderPic(ctx, p, k, xf, sb);
                        break;
                    case "grpSp":
                        renderGroup(ctx, p, k, xf, sb, isSlide);
                        break;
                    case "graphicFrame":
                        renderFrame(ctx, p, k, xf, sb);
                        break;
                    case "AlternateContent": {
                        XNode ch = k.child("Choice");
                        XNode fb = k.child("Fallback");
                        XNode use = fb != null ? fb : ch;
                        if (use != null) renderTree(ctx, p, use, xf, sb, isSlide);
                        break;
                    }
                    default:
                        break;
                }
            } catch (RuntimeException ignored) {
                // Skip shapes we cannot render rather than failing the whole deck.
            }
        }
    }

    private void renderGroup(Ctx ctx, Part p, XNode g, Xf xf, StringBuilder sb, boolean isSlide) {
        XNode gp = g.child("grpSpPr");
        XNode xfrm = gp == null ? null : gp.child("xfrm");
        Xf inner = xf;
        if (xfrm != null) {
            XNode off = xfrm.child("off"), ext = xfrm.child("ext"), cOff = xfrm.child("chOff"), cExt = xfrm.child("chExt");
            if (off != null && ext != null && cOff != null && cExt != null) {
                double cx = cExt.aLong("cx", 1), cy = cExt.aLong("cy", 1);
                double sx = cx == 0 ? 1 : ext.aLong("cx", 0) / cx, sy = cy == 0 ? 1 : ext.aLong("cy", 0) / cy;
                double ox = off.aLong("x", 0) - cOff.aLong("x", 0) * sx;
                double oy = off.aLong("y", 0) - cOff.aLong("y", 0) * sy;
                inner = new Xf(xf.x(ox), xf.y(oy), xf.sx * sx, xf.sy * sy);
            }
        }
        renderTree(ctx, p, g, inner, sb, isSlide);
    }

    private Box shapeBox(Ctx ctx, XNode sp) {
        XNode spPr = sp.child("spPr");
        Box b = spPr == null ? null : box(spPr.child("xfrm"));
        if (b != null) return b;
        XNode ph = ph(sp);
        if (ph == null) return null;
        for (Part p : new Part[]{ctx.layout, ctx.master}) {
            XNode o = findPh(p, ph);
            if (o != null) {
                XNode op = o.child("spPr");
                Box ob = op == null ? null : box(op.child("xfrm"));
                if (ob != null) return ob;
            }
        }
        return null;
    }

    private void renderShape(Ctx ctx, Part p, XNode sp, Xf xf, StringBuilder sb) {
        Box b = shapeBox(ctx, sp);
        if (b == null) return;
        XNode spPr = sp.child("spPr");
        StringBuilder css = new StringBuilder(boxCss(b, xf));
        if (spPr != null) {
            XNode blip = spPr.path("blipFill", "blip");
            if (blip != null) {
                String src = imageSrc(p, blip.a("embed"));
                if (src != null) css.append("background:url('").append(src).append("') center/cover no-repeat;");
            } else {
                String fill = fillColor(ctx, spPr);
                if (fill != null) css.append("background:").append(fill).append(';');
            }
            XNode ln = spPr.child("ln");
            if (ln != null && ln.child("noFill") == null) {
                String lc = fillColor(ctx, ln);
                if (lc != null) {
                    double lw = Math.max(0.75, ln.aLong("w", 12700) / EMU_PER_PX);
                    css.append("border:").append(fmt(lw)).append("px solid ").append(lc).append(';');
                }
            }
            XNode geom = spPr.child("prstGeom");
            if (geom != null) {
                String prst = geom.a("prst");
                if ("ellipse".equals(prst)) css.append("border-radius:50%;");
                else if ("roundRect".equals(prst)) css.append("border-radius:8px;");
            }
        } else {
            // Shape style reference (e.g. SmartArt-like shapes)
            XNode style = sp.child("style");
            if (style != null && style.child("fillRef") != null) {
                String c = color(ctx, style.child("fillRef"));
                if (c != null && sp.child("txBody") == null) css.append("background:").append(c).append(';');
            }
        }
        XNode tx = sp.child("txBody");
        String inner = tx == null ? "" : textBody(ctx, sp, tx);
        if (tx != null) {
            XNode bodyPr = tx.child("bodyPr");
            String anchor = bodyPr == null ? null : bodyPr.a("anchor");
            if (anchor == null) {
                XNode ph = ph(sp);
                if (ph != null) {
                    String cat = phCategory(phType(ph));
                    if (cat.equals("title")) anchor = "ctr";
                    if ("ctrTitle".equals(phType(ph))) anchor = "b";
                    for (Part lp : new Part[]{ctx.layout, ctx.master}) {
                        XNode o = findPh(lp, ph);
                        XNode obp = o == null ? null : o.path("txBody", "bodyPr");
                        if (obp != null && obp.a("anchor") != null) {
                            anchor = obp.a("anchor");
                            break;
                        }
                    }
                }
            }
            String jc = "flex-start";
            if ("ctr".equals(anchor)) jc = "center";
            else if ("b".equals(anchor)) jc = "flex-end";
            double l = 91440, r = 91440, t = 45720, bt = 45720;
            if (bodyPr != null) {
                l = bodyPr.aLong("lIns", (long) l);
                r = bodyPr.aLong("rIns", (long) r);
                t = bodyPr.aLong("tIns", (long) t);
                bt = bodyPr.aLong("bIns", (long) bt);
            }
            css.append("padding:").append(fmt(t * xf.sy / EMU_PER_PX)).append("px ").append(fmt(r * xf.sx / EMU_PER_PX))
                    .append("px ").append(fmt(bt * xf.sy / EMU_PER_PX)).append("px ").append(fmt(l * xf.sx / EMU_PER_PX))
                    .append("px;justify-content:").append(jc).append(';');
            if (bodyPr != null && "vert".equals(bodyPr.a("vert"))) css.append("writing-mode:vertical-rl;");
            sb.append("<div class=\"tx\" style=\"").append(css).append("\">").append(inner).append("</div>");
        } else {
            sb.append("<div style=\"").append(css).append("\"></div>");
        }
    }

    private void renderPic(Ctx ctx, Part p, XNode pic, Xf xf, StringBuilder sb) {
        XNode spPr = pic.child("spPr");
        Box b = spPr == null ? null : box(spPr.child("xfrm"));
        if (b == null) b = shapeBox(ctx, pic);
        if (b == null) return;
        XNode blip = pic.path("blipFill", "blip");
        if (blip == null) return;
        String src = imageSrc(p, blip.a("embed"));
        if (src == null) return;
        sb.append("<img src=\"").append(src).append("\" style=\"").append(boxCss(b, xf)).append("object-fit:fill\">");
    }

    private void renderFrame(Ctx ctx, Part p, XNode gf, Xf xf, StringBuilder sb) {
        Box b = box(gf.child("xfrm"));
        if (b == null) return;
        XNode tbl = gf.find("tbl");
        if (tbl == null) {
            // Charts / diagrams: show a placeholder box with any embedded fallback image.
            XNode blip = gf.find("blip");
            if (blip != null) {
                String src = imageSrc(p, blip.a("embed"));
                if (src != null) {
                    sb.append("<img src=\"").append(src).append("\" style=\"").append(boxCss(b, xf)).append("\">");
                    return;
                }
            }
            sb.append("<div style=\"").append(boxCss(b, xf))
                    .append("border:1px dashed #aaa;display:flex;align-items:center;justify-content:center;color:#888;font-size:14px\">")
                    .append("[chart]").append("</div>");
            return;
        }
        double x = xf.x(b.x) / EMU_PER_PX, y = xf.y(b.y) / EMU_PER_PX;
        sb.append("<table style=\"left:").append(fmt(x)).append("px;top:").append(fmt(y)).append("px;width:")
                .append(fmt(b.w * xf.sx / EMU_PER_PX)).append("px\">");
        XNode grid = tbl.child("tblGrid");
        if (grid != null) {
            sb.append("<colgroup>");
            for (XNode gc : grid.children("gridCol"))
                sb.append("<col style=\"width:").append(fmt(gc.aLong("w", 0) * xf.sx / EMU_PER_PX)).append("px\">");
            sb.append("</colgroup>");
        }
        for (XNode tr : tbl.children("tr")) {
            sb.append("<tr style=\"height:").append(fmt(tr.aLong("h", 0) * xf.sy / EMU_PER_PX)).append("px\">");
            for (XNode tc : tr.children("tc")) {
                if ("1".equals(tc.a("hMerge")) || "1".equals(tc.a("vMerge"))) continue;
                sb.append("<td");
                int gs = tc.aInt("gridSpan", 1), rs = tc.aInt("rowSpan", 1);
                if (gs > 1) sb.append(" colspan=\"").append(gs).append('"');
                if (rs > 1) sb.append(" rowspan=\"").append(rs).append('"');
                XNode tcPr = tc.child("tcPr");
                String bg = tcPr == null ? null : fillColor(ctx, tcPr);
                if (bg != null) sb.append(" style=\"background:").append(bg).append('"');
                sb.append('>');
                XNode tx = tc.child("txBody");
                if (tx != null) sb.append(paragraphs(ctx, null, tx, 14, null, false, 1.0));
                sb.append("</td>");
            }
            sb.append("</tr>");
        }
        sb.append("</table>");
    }

    // ------------------------------------------------------------------ text

    /** Gather lstStyle-like level properties for a placeholder from layout/master/txStyles. */
    private List<XNode> levelSources(Ctx ctx, XNode sp, XNode txBody) {
        List<XNode> srcs = new ArrayList<>();
        XNode ls = txBody.child("lstStyle");
        if (ls != null) srcs.add(ls);
        XNode ph = sp == null ? null : ph(sp);
        if (ph != null) {
            for (Part p : new Part[]{ctx.layout, ctx.master}) {
                XNode o = findPh(p, ph);
                XNode ols = o == null ? null : o.path("txBody", "lstStyle");
                if (ols != null) srcs.add(ols);
            }
        }
        if (ctx.master != null) {
            XNode txs = ctx.master.root.child("txStyles");
            if (txs != null) {
                String cat = ph == null ? "other" : phCategory(phType(ph));
                XNode st = txs.child(cat.equals("title") ? "titleStyle" : cat.equals("body") ? "bodyStyle" : "otherStyle");
                if (st != null) srcs.add(st);
            }
        }
        return srcs;
    }

    private static XNode lvl(XNode src, int level) {
        return src.child("lvl" + (level + 1) + "pPr");
    }

    private String textBody(Ctx ctx, XNode sp, XNode tx) {
        XNode ph = ph(sp);
        double scale = 1.0;
        XNode bodyPr = tx.child("bodyPr");
        if (bodyPr != null) {
            XNode na = bodyPr.child("normAutofit");
            if (na != null && na.a("fontScale") != null) scale = na.aLong("fontScale", 100000) / 100000.0;
        }
        String cat = ph == null ? "other" : phCategory(phType(ph));
        boolean bullets = cat.equals("body") && !"subTitle".equals(ph == null ? "" : phType(ph));
        double defSize = cat.equals("title") ? 44 : cat.equals("body") ? 28 : 18;
        String font = ctx.theme == null ? null : cat.equals("title") ? ctx.theme.majorFont : ctx.theme.minorFont;
        return paragraphs(ctx, sp, tx, defSize, font, bullets, scale);
    }

    private String paragraphs(Ctx ctx, XNode sp, XNode tx, double defSize, String font, boolean bullets, double scale) {
        List<XNode> sources = levelSources(ctx, sp, tx);
        StringBuilder sb = new StringBuilder();
        int[] autoNum = new int[9];
        for (XNode p : tx.children("p")) {
            XNode pPr = p.child("pPr");
            int level = pPr == null ? 0 : Math.max(0, Math.min(8, pPr.aInt("lvl", 0)));
            String algn = pPr == null ? null : pPr.a("algn");
            double size = defSize;
            String color = null;
            boolean bold = false, italic = false;
            String bu = bullets ? "\u2022" : null;
            boolean buNone = false;
            String autoType = null;
            // Resolve from inherited sources (most specific first).
            boolean sizeSet = false, colorSet = false, algnSet = algn != null, boldSet = false, buSet = false;
            List<XNode> chain = new ArrayList<>();
            if (pPr != null) chain.add(pPr);
            for (XNode s : sources) {
                XNode l = lvl(s, level);
                if (l != null) chain.add(l);
            }
            for (XNode l : chain) {
                XNode d = l.child("defRPr");
                if (d != null) {
                    if (!sizeSet && d.a("sz") != null) {
                        size = d.aInt("sz", 1800) / 100.0;
                        sizeSet = true;
                    }
                    if (!colorSet) {
                        String c = fillColor(ctx, d);
                        if (c != null) {
                            color = c;
                            colorSet = true;
                        }
                    }
                    if (!boldSet && d.a("b") != null) {
                        bold = "1".equals(d.a("b"));
                        boldSet = true;
                    }
                }
                if (!algnSet && l.a("algn") != null) {
                    algn = l.a("algn");
                    algnSet = true;
                }
                if (!buSet) {
                    if (l.child("buNone") != null) {
                        buNone = true;
                        buSet = true;
                    } else if (l.child("buChar") != null) {
                        bu = l.child("buChar").a("char");
                        buSet = true;
                    } else if (l.child("buAutoNum") != null) {
                        autoType = l.child("buAutoNum").a("type");
                        buSet = true;
                    }
                }
            }
            StringBuilder runs = new StringBuilder();
            boolean hasText = false;
            for (XNode r : p.elements()) {
                if (r.is("r") || r.is("fld")) {
                    XNode t = r.child("t");
                    String text = t == null ? "" : t.text();
                    if (!text.isEmpty()) hasText = true;
                    runs.append(run(ctx, r.child("rPr"), text, size, color, bold, italic, scale));
                } else if (r.is("br")) {
                    runs.append("\n");
                }
            }
            if (!hasText && runs.indexOf("\n") < 0) {
                double s = size * scale;
                XNode end = p.child("endParaRPr");
                if (end != null && end.a("sz") != null) s = end.aInt("sz", 1800) / 100.0 * scale;
                sb.append("<p style=\"font-size:").append(fmt(s)).append("px\">&nbsp;</p>");
                continue;
            }
            StringBuilder css = new StringBuilder();
            if (algn != null) {
                switch (algn) {
                    case "ctr":
                        css.append("text-align:center;");
                        break;
                    case "r":
                        css.append("text-align:right;");
                        break;
                    case "just":
                        css.append("text-align:justify;");
                        break;
                }
            }
            css.append("font-size:").append(fmt(size * scale)).append("px;");
            if (font != null) css.append("font-family:'").append(Util.esc(font)).append("',sans-serif;");
            if (color != null) css.append("color:").append(color).append(';');
            String label = null;
            if (!buNone) {
                if (autoType != null) {
                    autoNum[level]++;
                    for (int i = level + 1; i < 9; i++) autoNum[i] = 0;
                    label = autoLabel(autoType, autoNum[level]);
                } else if (bu != null) label = bu;
            }
            if (label != null) {
                double ind = (level + 1) * 1.1;
                css.append("padding-left:").append(fmt(ind)).append("em;text-indent:-1.1em;");
                sb.append("<p style=\"").append(css).append("\">").append(Util.esc(label)).append("\u2002").append(runs).append("</p>");
            } else {
                if (level > 0) css.append("padding-left:").append(fmt(level * 1.1)).append("em;");
                sb.append("<p style=\"").append(css).append("\">").append(runs).append("</p>");
            }
        }
        return sb.toString();
    }

    private static String autoLabel(String type, int n) {
        if (type == null) return n + ".";
        if (type.startsWith("alphaLc")) return (char) ('a' + (n - 1) % 26) + (type.endsWith("ParenR") ? ")" : ".");
        if (type.startsWith("alphaUc")) return (char) ('A' + (n - 1) % 26) + (type.endsWith("ParenR") ? ")" : ".");
        if (type.startsWith("romanLc")) return roman(n).toLowerCase(Locale.ROOT) + ".";
        if (type.startsWith("romanUc")) return roman(n) + ".";
        return n + (type.endsWith("ParenR") ? ")" : ".");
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

    private String run(Ctx ctx, XNode rPr, String text, double size, String color, boolean bold, boolean italic, double scale) {
        StringBuilder css = new StringBuilder();
        if (rPr != null) {
            if (rPr.a("sz") != null) css.append("font-size:").append(fmt(rPr.aInt("sz", 1800) / 100.0 * scale)).append("px;");
            if (rPr.a("b") != null) bold = "1".equals(rPr.a("b"));
            if (rPr.a("i") != null) italic = "1".equals(rPr.a("i"));
            String c = fillColor(ctx, rPr);
            if (c != null) css.append("color:").append(c).append(';');
            String u = rPr.a("u");
            if (u != null && !"none".equals(u)) css.append("text-decoration:underline;");
            if ("sngStrike".equals(rPr.a("strike")) || "dblStrike".equals(rPr.a("strike")))
                css.append("text-decoration:line-through;");
            XNode latin = rPr.child("latin");
            if (latin != null && latin.a("typeface") != null && !latin.a("typeface").startsWith("+"))
                css.append("font-family:'").append(Util.esc(latin.a("typeface"))).append("',sans-serif;");
            String base = rPr.a("baseline");
            if (base != null) {
                int bl = rPr.aInt("baseline", 0);
                if (bl > 0) css.append("vertical-align:super;font-size:smaller;");
                else if (bl < 0) css.append("vertical-align:sub;font-size:smaller;");
            }
            XNode hl = rPr.child("highlight");
            if (hl != null) {
                String hc = color(ctx, hl);
                if (hc != null) css.append("background:").append(hc).append(';');
            }
        }
        if (bold) css.append("font-weight:bold;");
        if (italic) css.append("font-style:italic;");
        String t = Util.esc(text);
        if (css.length() == 0) return t;
        return "<span style=\"" + css + "\">" + t + "</span>";
    }

    // ------------------------------------------------------------------ colors

    private String imageSrc(Part p, String rid) {
        if (rid == null || p == null) return null;
        ZipPkg.Rel r = p.rels.get(rid);
        if (r == null || r.external()) return null;
        String e = Util.ext(r.target);
        if (e.equals("emf") || e.equals("wmf") || e.equals("tif") || e.equals("tiff")) return null;
        return RES + Util.esc(r.target);
    }

    /** Fill color from an element that may contain solidFill / gradFill / noFill. */
    private String fillColor(Ctx ctx, XNode el) {
        if (el == null) return null;
        if (el.child("noFill") != null) return null;
        XNode sf = el.child("solidFill");
        if (sf != null) return color(ctx, sf);
        XNode gf = el.child("gradFill");
        if (gf != null) {
            XNode gs = gf.find("gs");
            if (gs != null) return color(ctx, gs);
        }
        return null;
    }

    /** Resolve the color element inside a container (srgbClr, schemeClr, sysClr, prstClr). */
    private String color(Ctx ctx, XNode container) {
        if (container == null) return null;
        for (XNode c : container.elements()) {
            String hex = null;
            switch (c.local()) {
                case "srgbClr":
                    hex = c.a("val");
                    break;
                case "sysClr":
                    hex = c.a("lastClr");
                    if (hex == null) hex = "windowText".equals(c.a("val")) ? "000000" : "FFFFFF";
                    break;
                case "schemeClr": {
                    String v = c.a("val");
                    if (v == null) break;
                    switch (v) {
                        case "tx1":
                            v = "dk1";
                            break;
                        case "bg1":
                            v = "lt1";
                            break;
                        case "tx2":
                            v = "dk2";
                            break;
                        case "bg2":
                            v = "lt2";
                            break;
                        case "phClr":
                            v = "accent1";
                            break;
                    }
                    hex = ctx.theme == null ? null : ctx.theme.colors.get(v);
                    if (hex == null) hex = v.startsWith("dk") ? "000000" : v.startsWith("lt") ? "FFFFFF" : "4472C4";
                    break;
                }
                case "prstClr":
                    hex = preset(c.a("val"));
                    break;
                default:
                    continue;
            }
            if (hex == null || hex.length() != 6) return null;
            return applyMods(hex, c);
        }
        return null;
    }

    private static String preset(String v) {
        if (v == null) return null;
        switch (v) {
            case "black":
                return "000000";
            case "white":
                return "FFFFFF";
            case "red":
                return "FF0000";
            case "green":
                return "008000";
            case "blue":
                return "0000FF";
            case "yellow":
                return "FFFF00";
            case "gray":
                return "808080";
            default:
                return "000000";
        }
    }

    private static String applyMods(String hex, XNode c) {
        int rgb = Integer.parseInt(hex, 16);
        double r = ((rgb >> 16) & 255) / 255.0, g = ((rgb >> 8) & 255) / 255.0, b = (rgb & 255) / 255.0;
        double alpha = 1;
        double lumMod = 1, lumOff = 0;
        boolean hsl = false;
        for (XNode m : c.elements()) {
            double val = m.aLong("val", 100000) / 100000.0;
            switch (m.local()) {
                case "lumMod":
                    lumMod = val;
                    hsl = true;
                    break;
                case "lumOff":
                    lumOff = val;
                    hsl = true;
                    break;
                case "tint":
                    r = r + (1 - r) * (1 - val);
                    g = g + (1 - g) * (1 - val);
                    b = b + (1 - b) * (1 - val);
                    break;
                case "shade":
                    r *= val;
                    g *= val;
                    b *= val;
                    break;
                case "alpha":
                    alpha = val;
                    break;
            }
        }
        if (hsl) {
            double max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
            double l = (max + min) / 2, h = 0, s = 0;
            if (max != min) {
                double d = max - min;
                s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
                if (max == r) h = (g - b) / d + (g < b ? 6 : 0);
                else if (max == g) h = (b - r) / d + 2;
                else h = (r - g) / d + 4;
                h /= 6;
            }
            l = Math.max(0, Math.min(1, l * lumMod + lumOff));
            if (s == 0) r = g = b = l;
            else {
                double q = l < 0.5 ? l * (1 + s) : l + s - l * s;
                double p = 2 * l - q;
                r = hue(p, q, h + 1.0 / 3);
                g = hue(p, q, h);
                b = hue(p, q, h - 1.0 / 3);
            }
        }
        int R = (int) Math.round(Math.max(0, Math.min(1, r)) * 255), G = (int) Math.round(Math.max(0, Math.min(1, g)) * 255),
                B = (int) Math.round(Math.max(0, Math.min(1, b)) * 255);
        if (alpha < 0.999) return "rgba(" + R + "," + G + "," + B + "," + fmt(alpha) + ")";
        return String.format(Locale.ROOT, "#%02x%02x%02x", R, G, B);
    }

    private static double hue(double p, double q, double t) {
        if (t < 0) t += 1;
        if (t > 1) t -= 1;
        if (t < 1.0 / 6) return p + (q - p) * 6 * t;
        if (t < 0.5) return q;
        if (t < 2.0 / 3) return p + (q - p) * (2.0 / 3 - t) * 6;
        return p;
    }

    private static String fmt(double d) {
        if (d == Math.rint(d)) return String.valueOf((long) d);
        return String.format(Locale.ROOT, "%.2f", d);
    }
}
