package net.topvl.minioffice.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** An in-memory zip package (OOXML / EPUB). */
public final class ZipPkg {
    public final LinkedHashMap<String, byte[]> entries = new LinkedHashMap<>();

    public static final class Rel {
        public String id, type, target, mode;

        /** Short relationship type, e.g. "image", "slideLayout". */
        public String shortType() {
            if (type == null) return "";
            int i = type.lastIndexOf('/');
            return i < 0 ? type : type.substring(i + 1);
        }

        public boolean external() {
            return "External".equalsIgnoreCase(mode);
        }
    }

    public static boolean isZip(byte[] d) {
        return d != null && d.length > 4 && d[0] == 'P' && d[1] == 'K';
    }

    public static ZipPkg read(byte[] data) throws IOException {
        ZipPkg p = new ZipPkg();
        try {
            ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(data));
            ZipEntry e;
            byte[] buf = new byte[16384];
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                int n;
                while ((n = zin.read(buf)) > 0) bos.write(buf, 0, n);
                p.entries.put(norm(e.getName()), bos.toByteArray());
            }
            zin.close();
            if (p.entries.isEmpty()) throw new IOException("empty zip");
        } catch (Exception ex) {
            // Fallback for zips ZipInputStream cannot stream (e.g. STORED + data descriptor).
            p.entries.clear();
            File tmp = File.createTempFile("mo", ".zip");
            try {
                FileOutputStream fo = new FileOutputStream(tmp);
                fo.write(data);
                fo.close();
                ZipFile zf = new ZipFile(tmp);
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (e.isDirectory()) continue;
                    InputStream in = zf.getInputStream(e);
                    p.entries.put(norm(e.getName()), Util.readAll(in));
                    in.close();
                }
                zf.close();
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            if (p.entries.isEmpty()) throw new IOException("Not a valid package");
        }
        return p;
    }

    private static String norm(String n) {
        n = n.replace('\\', '/');
        while (n.startsWith("/")) n = n.substring(1);
        return n;
    }

    public byte[] get(String path) {
        if (path == null) return null;
        path = norm(path);
        byte[] b = entries.get(path);
        if (b != null) return b;
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            if (e.getKey().equalsIgnoreCase(path)) return e.getValue();
        }
        return null;
    }

    public boolean has(String path) {
        return get(path) != null;
    }

    public void put(String path, byte[] data) {
        path = norm(path);
        for (String k : entries.keySet()) {
            if (k.equalsIgnoreCase(path)) {
                entries.put(k, data);
                return;
            }
        }
        entries.put(path, data);
    }

    public void remove(String path) {
        path = norm(path);
        String found = null;
        for (String k : entries.keySet()) if (k.equalsIgnoreCase(path)) found = k;
        if (found != null) entries.remove(found);
    }

    public XNode xml(String path) throws IOException {
        byte[] b = get(path);
        return b == null ? null : XmlIO.parse(b);
    }

    public byte[] write() throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ZipOutputStream zos = new ZipOutputStream(bos);
        // [Content_Types].xml and mimetype (EPUB) should come first.
        List<String> order = new ArrayList<>();
        for (String k : entries.keySet()) if (k.equals("[Content_Types].xml") || k.equals("mimetype")) order.add(k);
        for (String k : entries.keySet()) if (!order.contains(k)) order.add(k);
        for (String k : order) {
            ZipEntry ze = new ZipEntry(k);
            zos.putNextEntry(ze);
            zos.write(entries.get(k));
            zos.closeEntry();
        }
        zos.close();
        return bos.toByteArray();
    }

    public static String dir(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? "" : path.substring(0, i + 1);
    }

    /** Resolve a relative target against a base directory ("word/"). */
    public static String resolve(String baseDir, String target) {
        if (target == null) return null;
        target = decode(target);
        int hash = target.indexOf('#');
        if (hash >= 0) target = target.substring(0, hash);
        String full;
        if (target.startsWith("/")) full = target.substring(1);
        else full = baseDir + target;
        String[] parts = full.split("/");
        ArrayList<String> st = new ArrayList<>();
        for (String s : parts) {
            if (s.isEmpty() || s.equals(".")) continue;
            if (s.equals("..")) {
                if (!st.isEmpty()) st.remove(st.size() - 1);
            } else st.add(s);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < st.size(); i++) {
            if (i > 0) sb.append('/');
            sb.append(st.get(i));
        }
        return sb.toString();
    }

    public static String decode(String s) {
        if (s.indexOf('%') < 0) return s;
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    public static String relsPath(String part) {
        return dir(part) + "_rels/" + part.substring(dir(part).length()) + ".rels";
    }

    /** Relationships of a part, keyed by id. Targets are resolved to package paths (unless external). */
    public LinkedHashMap<String, Rel> rels(String part) {
        LinkedHashMap<String, Rel> out = new LinkedHashMap<>();
        String rp = part == null || part.isEmpty() ? "_rels/.rels" : relsPath(part);
        try {
            XNode root = xml(rp);
            if (root == null) return out;
            String base = part == null ? "" : dir(part);
            for (XNode r : root.children("Relationship")) {
                Rel rel = new Rel();
                rel.id = r.a("Id");
                rel.type = r.a("Type");
                rel.mode = r.a("TargetMode");
                String t = r.a("Target");
                rel.target = rel.external() ? t : resolve(base, t);
                if (rel.id != null) out.put(rel.id, rel);
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    public static Rel firstOfType(Map<String, Rel> rels, String shortType) {
        for (Rel r : rels.values()) if (shortType.equals(r.shortType())) return r;
        return null;
    }
}
