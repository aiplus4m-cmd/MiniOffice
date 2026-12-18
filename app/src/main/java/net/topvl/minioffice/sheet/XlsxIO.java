package net.topvl.minioffice.sheet;

import net.topvl.minioffice.core.XNode;
import net.topvl.minioffice.core.XmlIO;
import net.topvl.minioffice.core.ZipPkg;
import net.topvl.minioffice.sheet.Model.Cell;
import net.topvl.minioffice.sheet.Model.CellStyle;
import net.topvl.minioffice.sheet.Model.ErrVal;
import net.topvl.minioffice.sheet.Model.Sheet;
import net.topvl.minioffice.sheet.Model.Workbook;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Read and write .xlsx workbooks, preserving the original package when saving edits. */
public final class XlsxIO {
    private XlsxIO() {
    }

    private static final String NS_MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String NS_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String CT_SHEET = "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml";
    private static final String REL_SHEET = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet";

    // ------------------------------------------------------------------ read

    public static Workbook read(byte[] data) throws IOException {
        ZipPkg pkg = ZipPkg.read(data);
        Workbook wb = new Workbook();
        wb.pkg = pkg;
        ZipPkg.Rel off = ZipPkg.firstOfType(pkg.rels(""), "officeDocument");
        if (off != null && pkg.has(off.target)) wb.workbookPart = off.target;
        XNode book = pkg.xml(wb.workbookPart);
        if (book == null) throw new IOException("Not a spreadsheet (workbook.xml missing)");
        Map<String, ZipPkg.Rel> rels = pkg.rels(wb.workbookPart);

        List<String> sst = new ArrayList<>();
        ZipPkg.Rel sr = ZipPkg.firstOfType(rels, "sharedStrings");
        if (sr != null) readSst(pkg.get(sr.target), sst);
        ZipPkg.Rel st = ZipPkg.firstOfType(rels, "styles");
        if (st != null) readStyles(pkg.xml(st.target), wb);

        XNode sheets = book.child("sheets");
        if (sheets != null) {
            for (XNode s : sheets.children("sheet")) {
                Sheet sh = new Sheet(s.a("name") == null ? "Sheet" : s.a("name"));
                ZipPkg.Rel r = rels.get(s.aPfx("id"));
                if (r == null || !pkg.has(r.target)) continue; // chart sheets etc.
                if (!"worksheet".equals(r.shortType())) continue;
                sh.part = r.target;
                readSheet(pkg.get(r.target), sh, sst);
                wb.sheets.add(sh);
            }
        }
        if (wb.sheets.isEmpty()) wb.sheets.add(new Sheet("Sheet1"));
        wb.markLoaded();
        return wb;
    }

    private static String local(String n) {
        int i = n.indexOf(':');
        return i < 0 ? n : n.substring(i + 1);
    }

    private static String attr(XmlPullParser p, String local) {
        for (int i = 0; i < p.getAttributeCount(); i++) {
            String n = p.getAttributeName(i);
            if (n.equals(local) || (local(n).equals(local) && !n.startsWith("xmlns"))) return p.getAttributeValue(i);
        }
        return null;
    }

    private static void readSst(byte[] data, List<String> out) throws IOException {
        if (data == null) return;
        XmlPullParser p = XmlIO.newParser(new ByteArrayInputStream(data));
        try {
            StringBuilder cur = null;
            boolean inT = false;
            int skipDepth = 0; // inside rPh (phonetic)
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    String l = local(p.getName());
                    if (l.equals("si")) cur = new StringBuilder();
                    else if (l.equals("rPh")) skipDepth++;
                    else if (l.equals("t") && skipDepth == 0) inT = true;
                } else if (ev == XmlPullParser.END_TAG) {
                    String l = local(p.getName());
                    if (l.equals("si")) {
                        out.add(cur == null ? "" : cur.toString());
                        cur = null;
                    } else if (l.equals("rPh")) skipDepth--;
                    else if (l.equals("t")) inT = false;
                } else if (ev == XmlPullParser.TEXT && inT && cur != null) {
                    cur.append(p.getText());
                }
                ev = p.next();
            }
        } catch (XmlPullParserException e) {
            throw new IOException(e);
        }
    }

    private static int argb(XNode color) {
        if (color == null) return 0;
        String rgb = color.a("rgb");
        if (rgb != null) {
            try {
                long v = Long.parseLong(rgb, 16);
                if (rgb.length() == 6) v |= 0xFF000000L;
                if ((v & 0xFF000000L) == 0) v |= 0xFF000000L;
                return (int) v;
            } catch (NumberFormatException ignored) {
            }
        }
        String idx = color.a("indexed");
        if (idx != null) {
            int[] pal = {0xFF000000, 0xFFFFFFFF, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFF00, 0xFFFF00FF, 0xFF00FFFF};
            try {
                int i = Integer.parseInt(idx);
                if (i >= 8 && i < 16) return pal[i - 8];
                if (i < 8) return pal[i];
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    private static void readStyles(XNode s, Workbook wb) {
        if (s == null) return;
        Map<Integer, String> fmts = new HashMap<>();
        XNode nf = s.child("numFmts");
        if (nf != null) for (XNode f : nf.children("numFmt")) fmts.put(f.aInt("numFmtId", -1), f.a("formatCode"));
        List<XNode> fonts = s.child("fonts") == null ? new ArrayList<>() : s.child("fonts").children("font");
        List<XNode> fills = s.child("fills") == null ? new ArrayList<>() : s.child("fills").children("fill");
        XNode xfs = s.child("cellXfs");
        if (xfs == null) return;
        wb.styles.clear();
        for (XNode xf : xfs.children("xf")) {
            CellStyle cs = new CellStyle();
            cs.numFmtId = xf.aInt("numFmtId", 0);
            cs.numFmt = fmts.get(cs.numFmtId);
            cs.isDate = cs.numFmt != null ? NumFmt.isDateCode(cs.numFmt) : NumFmt.isBuiltinDate(cs.numFmtId);
            int fi = xf.aInt("fontId", 0);
            if (fi >= 0 && fi < fonts.size()) {
                XNode f = fonts.get(fi);
                XNode b = f.child("b");
                cs.bold = b != null && !"0".equals(b.a("val")) && !"false".equals(b.a("val"));
                XNode i = f.child("i");
                cs.italic = i != null && !"0".equals(i.a("val")) && !"false".equals(i.a("val"));
                cs.underline = f.child("u") != null;
                cs.fontColor = argb(f.child("color"));
                XNode sz = f.child("sz");
                if (sz != null) {
                    try {
                        cs.fontSize = Float.parseFloat(sz.a("val"));
                    } catch (Exception ignored) {
                    }
                }
            }
            int fl = xf.aInt("fillId", 0);
            if (fl >= 2 && fl < fills.size()) {
                XNode pf = fills.get(fl).child("patternFill");
                if (pf != null && "solid".equals(pf.a("patternType"))) cs.fill = argb(pf.child("fgColor"));
            }
            XNode al = xf.child("alignment");
            if (al != null) {
                cs.hAlign = al.a("horizontal");
                cs.wrap = "1".equals(al.a("wrapText")) || "true".equals(al.a("wrapText"));
            }
            wb.styles.add(cs);
        }
        if (wb.styles.isEmpty()) wb.styles.add(new CellStyle());
    }

    private static final class Shared {
        int r, c;
        String f;
    }

    private static void readSheet(byte[] data, Sheet sh, List<String> sst) throws IOException {
        XmlPullParser p = XmlIO.newParser(new ByteArrayInputStream(data));
        Map<String, Shared> shared = new HashMap<>();
        List<Object[]> pendingShared = new ArrayList<>();
        try {
            int row = -1, col = -1;
            Cell cell = null;
            String type = null;
            String fType = null, fSi = null;
            StringBuilder v = null, f = null, is = null;
            boolean inV = false, inF = false, inIsT = false, inIs = false;
            int rph = 0;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    String l = local(p.getName());
                    switch (l) {
                        case "sheetFormatPr": {
                            String w = attr(p, "defaultColWidth");
                            if (w != null) try {
                                sh.defaultColWidth = Float.parseFloat(w);
                            } catch (Exception ignored) {
                            }
                            break;
                        }
                        case "col": {
                            try {
                                int min = Integer.parseInt(attr(p, "min")), max = Integer.parseInt(attr(p, "max"));
                                String w = attr(p, "width");
                                String hidden = attr(p, "hidden");
                                float wf = w == null ? sh.defaultColWidth : Float.parseFloat(w);
                                if ("1".equals(hidden) || "true".equals(hidden)) wf = 0;
                                max = Math.min(max, min + 300);
                                for (int c = min; c <= max; c++) sh.colWidths.put(c - 1, wf);
                            } catch (Exception ignored) {
                            }
                            break;
                        }
                        case "row": {
                            String r = attr(p, "r");
                            row = r != null ? Integer.parseInt(r) - 1 : row + 1;
                            col = -1;
                            break;
                        }
                        case "c": {
                            String r = attr(p, "r");
                            int[] rc = r == null ? null : Model.parseRef(r);
                            if (rc != null) {
                                row = rc[0];
                                col = rc[1];
                            } else col++;
                            if (row < 0) row = 0;
                            cell = new Cell();
                            String s = attr(p, "s");
                            if (s != null) try {
                                cell.style = Integer.parseInt(s);
                            } catch (NumberFormatException ignored) {
                            }
                            type = attr(p, "t");
                            v = null;
                            f = null;
                            is = null;
                            fType = null;
                            fSi = null;
                            break;
                        }
                        case "v":
                            inV = true;
                            v = new StringBuilder();
                            break;
                        case "f":
                            inF = true;
                            f = new StringBuilder();
                            fType = attr(p, "t");
                            fSi = attr(p, "si");
                            break;
                        case "is":
                            inIs = true;
                            is = new StringBuilder();
                            break;
                        case "rPh":
                            rph++;
                            break;
                        case "t":
                            if (inIs && rph == 0) inIsT = true;
                            break;
                    }
                } else if (ev == XmlPullParser.TEXT) {
                    if (inV) v.append(p.getText());
                    else if (inF) f.append(p.getText());
                    else if (inIsT) is.append(p.getText());
                } else if (ev == XmlPullParser.END_TAG) {
                    String l = local(p.getName());
                    switch (l) {
                        case "v":
                            inV = false;
                            break;
                        case "f":
                            inF = false;
                            break;
                        case "t":
                            inIsT = false;
                            break;
                        case "rPh":
                            rph--;
                            break;
                        case "is":
                            inIs = false;
                            break;
                        case "c": {
                            if (cell == null) break;
                            Object val = null;
                            String vs = v == null ? null : v.toString();
                            if ("s".equals(type)) {
                                try {
                                    int idx = Integer.parseInt(vs.trim());
                                    val = idx >= 0 && idx < sst.size() ? sst.get(idx) : "";
                                } catch (Exception e) {
                                    val = "";
                                }
                            } else if ("inlineStr".equals(type)) {
                                val = is == null ? (vs == null ? "" : vs) : is.toString();
                            } else if ("str".equals(type)) {
                                val = vs == null ? "" : vs;
                            } else if ("b".equals(type)) {
                                val = vs != null && (vs.trim().equals("1") || vs.trim().equalsIgnoreCase("true"));
                            } else if ("e".equals(type)) {
                                val = ErrVal.of(vs);
                            } else if (vs != null && !vs.isEmpty()) {
                                try {
                                    val = Double.parseDouble(vs.trim());
                                } catch (NumberFormatException e) {
                                    val = vs;
                                }
                            }
                            cell.value = val;
                            String formula = f == null ? null : f.toString();
                            if ("shared".equals(fType) && fSi != null) {
                                if (formula != null && !formula.trim().isEmpty()) {
                                    Shared s = new Shared();
                                    s.r = row;
                                    s.c = col;
                                    s.f = formula;
                                    shared.put(fSi, s);
                                } else {
                                    Shared s = shared.get(fSi);
                                    if (s != null) formula = Formula.shift(s.f, row - s.r, col - s.c);
                                    else {
                                        pendingShared.add(new Object[]{cell, fSi, row, col});
                                        formula = null;
                                    }
                                }
                            }
                            if (formula != null && !formula.trim().isEmpty()) cell.input = "=" + formula;
                            else if (val != null) cell.input = inputFor(val);
                            if (cell.input != null || cell.style != 0) {
                                sh.cells.put(Sheet.key(row, col), cell);
                                if (cell.input != null) {
                                    if (row > sh.maxRow) sh.maxRow = row;
                                    if (col > sh.maxCol) sh.maxCol = col;
                                }
                            }
                            cell = null;
                            break;
                        }
                    }
                }
                ev = p.next();
            }
        } catch (XmlPullParserException | NumberFormatException e) {
            throw new IOException("Sheet parse error: " + e.getMessage(), e);
        }
        for (Object[] ps : pendingShared) {
            Shared s = shared.get((String) ps[1]);
            if (s != null) {
                Cell c = (Cell) ps[0];
                c.input = "=" + Formula.shift(s.f, (Integer) ps[2] - s.r, (Integer) ps[3] - s.c);
            }
        }
    }

    static String inputFor(Object val) {
        if (val == null) return null;
        if (val instanceof Double) return NumFmt.general((Double) val);
        if (val instanceof Boolean) return ((Boolean) val) ? "TRUE" : "FALSE";
        if (val instanceof ErrVal) return ((ErrVal) val).code;
        String s = val.toString();
        if (s.isEmpty()) return null;
        // Text that would be read back as a number/formula keeps a leading apostrophe.
        Object lit = Model.parseLiteral(s);
        if (!(lit instanceof String) || s.startsWith("=") || s.startsWith("'")) return "'" + s;
        return s;
    }

    // ------------------------------------------------------------------ write

    public static byte[] write(Workbook wb) throws IOException {
        boolean fresh = wb.pkg == null;
        if (fresh) {
            wb.pkg = templatePackage();
            wb.workbookPart = "xl/workbook.xml";
            wb.foreignStyles = true;
            for (Sheet s : wb.sheets) {
                s.part = null;
                s.dirty.clear();
                s.dirty.addAll(s.cells.keySet());
            }
        }
        ZipPkg pkg = wb.pkg;
        XNode book = pkg.xml(wb.workbookPart);
        XNode ct = pkg.xml("[Content_Types].xml");
        String relsPath = ZipPkg.relsPath(wb.workbookPart);
        XNode rels = pkg.xml(relsPath);
        if (rels == null) {
            rels = XNode.elem("Relationships");
            rels.set("xmlns", "http://schemas.openxmlformats.org/package/2006/relationships");
        }
        boolean structureChanged = false;

        // New sheets: create parts.
        for (Sheet s : wb.sheets) {
            if (s.part != null) continue;
            int n = 1;
            while (pkg.has("xl/worksheets/sheet" + n + ".xml")) n++;
            String part = ZipPkg.dir(wb.workbookPart) + "worksheets/sheet" + n + ".xml";
            pkg.put(part, XmlIO.toBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<worksheet xmlns=\"" + NS_MAIN + "\" xmlns:r=\"" + NS_R + "\"><sheetData/></worksheet>"));
            s.part = part;
            int rid = 1;
            while (hasRelId(rels, "rId" + rid)) rid++;
            XNode rel = XNode.elem("Relationship");
            rel.set("Id", "rId" + rid);
            rel.set("Type", REL_SHEET);
            rel.set("Target", part.substring(ZipPkg.dir(wb.workbookPart).length()));
            rels.add(rel);
            XNode sheets = book.child("sheets");
            if (sheets == null) {
                sheets = XNode.elem(book.pfx() + "sheets");
                book.insert(0, sheets);
            }
            int maxId = 0;
            for (XNode sn : sheets.children("sheet")) maxId = Math.max(maxId, sn.aInt("sheetId", 0));
            String rp = rPrefix(book);
            XNode sn = XNode.elem(book.pfx() + "sheet");
            sn.set("name", s.name);
            sn.set("sheetId", String.valueOf(maxId + 1));
            sn.set(rp + "id", "rId" + rid);
            sheets.add(sn);
            if (ct != null) {
                XNode o = XNode.elem("Override");
                o.set("PartName", "/" + part);
                o.set("ContentType", CT_SHEET);
                ct.add(o);
            }
            s.dirty.addAll(s.cells.keySet());
            structureChanged = true;
        }

        boolean anyDirty = structureChanged;
        for (Sheet s : wb.sheets) {
            if (s.dirty.isEmpty()) continue;
            anyDirty = true;
            XNode root = pkg.xml(s.part);
            updateSheet(wb, s, root);
            pkg.put(s.part, XmlIO.write(root));
            s.dirty.clear();
        }

        if (anyDirty) {
            // Force Excel to recalculate and drop the (now stale) calculation chain.
            XNode calc = book.child("calcPr");
            if (calc == null) {
                calc = XNode.elem(book.pfx() + "calcPr");
                int pos = -1;
                for (String after : new String[]{"sheets", "functionGroups", "externalReferences", "definedNames"}) {
                    XNode a = book.child(after);
                    if (a != null) pos = Math.max(pos, a.indexInParent());
                }
                book.insert(pos + 1, calc);
            }
            calc.set("fullCalcOnLoad", "1");
            for (XNode r : new ArrayList<>(rels.children("Relationship"))) {
                String t = r.a("Type");
                if (t != null && t.endsWith("/calcChain")) {
                    pkg.remove(ZipPkg.resolve(ZipPkg.dir(wb.workbookPart), r.a("Target")));
                    r.remove();
                }
            }
            if (ct != null) {
                for (XNode o : new ArrayList<>(ct.children("Override"))) {
                    String pn = o.a("PartName");
                    if (pn != null && pn.toLowerCase().contains("calcchain")) o.remove();
                }
            }
            pkg.put(wb.workbookPart, XmlIO.write(book));
            pkg.put(relsPath, XmlIO.write(rels));
            if (ct != null) pkg.put("[Content_Types].xml", XmlIO.write(ct));
        }
        wb.modified = false;
        return pkg.write();
    }

    private static boolean hasRelId(XNode rels, String id) {
        for (XNode r : rels.children("Relationship")) if (id.equals(r.a("Id"))) return true;
        return false;
    }

    private static String rPrefix(XNode book) {
        for (Map.Entry<String, String> e : book.attrs.entrySet()) {
            if (e.getKey().startsWith("xmlns:") && NS_R.equals(e.getValue())) return e.getKey().substring(6) + ":";
        }
        book.set("xmlns:r", NS_R);
        return "r:";
    }

    private static void updateSheet(Workbook wb, Sheet s, XNode root) {
        String x = root.pfx();
        XNode data = root.child("sheetData");
        if (data == null) {
            data = XNode.elem(x + "sheetData");
            int pos = -1;
            for (String after : new String[]{"sheetPr", "dimension", "sheetViews", "sheetFormatPr", "cols"}) {
                XNode a = root.child(after);
                if (a != null) pos = Math.max(pos, a.indexInParent());
            }
            root.insert(pos + 1, data);
        }
        // Index rows and cells.
        TreeMap<Integer, XNode> rows = new TreeMap<>();
        Map<Long, XNode> cells = new HashMap<>();
        int implicitRow = -1;
        for (XNode row : data.children("row")) {
            String r = row.a("r");
            int ri = r != null ? Integer.parseInt(r.trim()) - 1 : implicitRow + 1;
            implicitRow = ri;
            rows.put(ri, row);
            int implicitCol = -1;
            for (XNode c : row.children("c")) {
                String ref = c.a("r");
                int[] rc = ref == null ? null : Model.parseRef(ref);
                int ci = rc != null ? rc[1] : implicitCol + 1;
                implicitCol = ci;
                if (ref == null) c.set("r", Model.ref(ri, ci));
                cells.put(Sheet.key(ri, ci), c);
            }
            if (r == null) row.set("r", String.valueOf(ri + 1));
        }
        for (long k : s.dirty) {
            int r = Sheet.keyRow(k), c = Sheet.keyCol(k);
            Cell cell = s.cells.get(k);
            XNode cn = cells.get(k);
            boolean empty = cell == null || cell.input == null || cell.input.isEmpty();
            if (empty) {
                if (cn != null) {
                    cn.removeChildren("f");
                    cn.removeChildren("v");
                    cn.removeChildren("is");
                    cn.removeA("t");
                    if (cn.a("s") == null) cn.remove();
                }
                continue;
            }
            if (cn == null) {
                XNode rowN = rows.get(r);
                if (rowN == null) {
                    rowN = XNode.elem(x + "row");
                    rowN.set("r", String.valueOf(r + 1));
                    Map.Entry<Integer, XNode> next = rows.higherEntry(r);
                    if (next != null) data.insert(next.getValue().indexInParent(), rowN);
                    else data.add(rowN);
                    rows.put(r, rowN);
                }
                rowN.removeA("spans");
                cn = XNode.elem(x + "c");
                cn.set("r", Model.ref(r, c));
                int insertAt = -1;
                for (XNode other : rowN.children("c")) {
                    int[] rc = Model.parseRef(other.a("r"));
                    if (rc != null && rc[1] > c) {
                        insertAt = other.indexInParent();
                        break;
                    }
                }
                if (insertAt >= 0) rowN.insert(insertAt, cn);
                else rowN.add(cn);
                cells.put(k, cn);
            }
            if (wb.foreignStyles) {
                if (wb.style(cell.style).isDate) cn.set("s", "1");
                else cn.removeA("s");
            }
            cn.removeChildren("f");
            cn.removeChildren("v");
            cn.removeChildren("is");
            cn.removeA("t");
            writeCell(x, cn, cell);
        }
        // Expand shared formulas and refresh cached values of all formulas in this sheet.
        for (Map.Entry<Long, XNode> e : cells.entrySet()) {
            XNode cn = e.getValue();
            XNode fn = cn.child("f");
            if (fn == null || cn.parent == null) continue;
            if ("array".equals(fn.a("t")) || "dataTable".equals(fn.a("t"))) continue;
            Cell cell = s.cells.get(e.getKey());
            if (cell == null || !cell.isFormula()) continue;
            cn.removeChildren("f");
            cn.removeChildren("v");
            cn.removeChildren("is");
            cn.removeA("t");
            writeCell(x, cn, cell);
        }
        // Dimension
        XNode dim = root.child("dimension");
        if (dim != null) {
            int maxR = 0, maxC = 0;
            for (Map.Entry<Long, Cell> e : s.cells.entrySet()) {
                if (e.getValue().input == null) continue;
                maxR = Math.max(maxR, Sheet.keyRow(e.getKey()));
                maxC = Math.max(maxC, Sheet.keyCol(e.getKey()));
            }
            dim.set("ref", "A1:" + Model.ref(maxR, maxC));
        }
    }

    private static void writeCell(String x, XNode cn, Cell cell) {
        if (cell.isFormula()) {
            XNode f = XNode.elem(x + "f");
            f.add(XNode.textNode(cell.input.substring(1)));
            cn.add(f);
            Object v = cell.value;
            if (v instanceof Double) {
                double d = (Double) v;
                if (!Double.isNaN(d) && !Double.isInfinite(d)) cn.add(vNode(x, num(d)));
            } else if (v instanceof String) {
                cn.set("t", "str");
                cn.add(vNode(x, (String) v));
            } else if (v instanceof Boolean) {
                cn.set("t", "b");
                cn.add(vNode(x, ((Boolean) v) ? "1" : "0"));
            } else if (v instanceof ErrVal) {
                cn.set("t", "e");
                cn.add(vNode(x, ((ErrVal) v).code));
            }
            return;
        }
        Object v = cell.value;
        if (v instanceof Double) {
            cn.add(vNode(x, num((Double) v)));
        } else if (v instanceof Boolean) {
            cn.set("t", "b");
            cn.add(vNode(x, ((Boolean) v) ? "1" : "0"));
        } else if (v instanceof ErrVal) {
            cn.set("t", "e");
            cn.add(vNode(x, ((ErrVal) v).code));
        } else if (v != null) {
            cn.set("t", "inlineStr");
            XNode is = XNode.elem(x + "is");
            XNode t = XNode.elem(x + "t");
            t.set("xml:space", "preserve");
            t.add(XNode.textNode(v.toString()));
            is.add(t);
            cn.add(is);
        }
    }

    private static XNode vNode(String x, String text) {
        XNode v = XNode.elem(x + "v");
        v.add(XNode.textNode(text));
        return v;
    }

    private static String num(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        return Double.toString(d);
    }

    private static ZipPkg templatePackage() {
        ZipPkg p = new ZipPkg();
        p.put("[Content_Types].xml", XmlIO.toBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                + "</Types>"));
        p.put("_rels/.rels", XmlIO.toBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>"));
        p.put("xl/workbook.xml", XmlIO.toBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<workbook xmlns=\"" + NS_MAIN + "\" xmlns:r=\"" + NS_R + "\"><sheets/></workbook>"));
        p.put("xl/_rels/workbook.xml.rels", XmlIO.toBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                + "</Relationships>"));
        p.put("xl/styles.xml", XmlIO.toBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<styleSheet xmlns=\"" + NS_MAIN + "\">"
                + "<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Calibri\"/><family val=\"2\"/></font></fonts>"
                + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
                + "<xf numFmtId=\"14\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/></cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "</styleSheet>"));
        return p;
    }

    /** A new, empty workbook. */
    public static Workbook blank(String sheetName) {
        Workbook wb = new Workbook();
        CellStyle date = new CellStyle();
        date.numFmtId = 14;
        date.isDate = true;
        wb.styles.add(date);
        wb.foreignStyles = true;
        wb.sheets.add(new Sheet(sheetName));
        return wb;
    }
}
