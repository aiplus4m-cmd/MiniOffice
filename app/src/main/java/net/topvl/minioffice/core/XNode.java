package net.topvl.minioffice.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A tiny, lossless XML tree. Element names and attribute names are kept exactly as written
 * (including prefixes and xmlns declarations), so a document can be re-serialized faithfully.
 */
public final class XNode {
    /** Qualified element name, or null for a text node. */
    public String name;
    /** Text content for text nodes. */
    public String text;
    public LinkedHashMap<String, String> attrs;
    public ArrayList<XNode> kids;
    public XNode parent;

    public static XNode elem(String name) {
        XNode n = new XNode();
        n.name = name;
        n.attrs = new LinkedHashMap<>();
        n.kids = new ArrayList<>();
        return n;
    }

    public static XNode textNode(String s) {
        XNode n = new XNode();
        n.text = s;
        return n;
    }

    public boolean isText() {
        return name == null;
    }

    public String local() {
        if (name == null) return null;
        int i = name.indexOf(':');
        return i < 0 ? name : name.substring(i + 1);
    }

    /** Prefix including colon ("w:") or empty string. */
    public String pfx() {
        if (name == null) return "";
        int i = name.indexOf(':');
        return i < 0 ? "" : name.substring(0, i + 1);
    }

    public boolean is(String local) {
        return name != null && local.equals(local());
    }

    /** Attribute by exact qualified name. */
    public String attr(String qname) {
        return attrs == null ? null : attrs.get(qname);
    }

    /** Attribute by local name, ignoring any prefix. Unprefixed match is preferred. */
    public String a(String local) {
        if (attrs == null) return null;
        String v = attrs.get(local);
        if (v != null) return v;
        for (Map.Entry<String, String> e : attrs.entrySet()) {
            String k = e.getKey();
            int i = k.indexOf(':');
            if (i >= 0 && k.substring(i + 1).equals(local) && !k.startsWith("xmlns")) return e.getValue();
        }
        return null;
    }

    /** Prefixed attribute by local name (e.g. r:id), ignoring an unprefixed one. */
    public String aPfx(String local) {
        if (attrs == null) return null;
        for (Map.Entry<String, String> e : attrs.entrySet()) {
            String k = e.getKey();
            int i = k.indexOf(':');
            if (i >= 0 && !k.startsWith("xmlns") && k.substring(i + 1).equals(local)) return e.getValue();
        }
        return null;
    }

    public int aInt(String local, int def) {
        String v = a(local);
        if (v == null) return def;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            try {
                return (int) Double.parseDouble(v.trim());
            } catch (NumberFormatException e2) {
                return def;
            }
        }
    }

    public long aLong(String local, long def) {
        String v = a(local);
        if (v == null) return def;
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public void set(String qname, String value) {
        if (value == null) attrs.remove(qname);
        else attrs.put(qname, value);
    }

    /** Remove attribute matching local name (any prefix). */
    public void removeA(String local) {
        if (attrs == null) return;
        String found = null;
        for (String k : attrs.keySet()) {
            int i = k.indexOf(':');
            String l = i < 0 ? k : k.substring(i + 1);
            if (l.equals(local) && !k.startsWith("xmlns")) {
                found = k;
                break;
            }
        }
        if (found != null) attrs.remove(found);
    }

    public XNode child(String local) {
        if (kids == null) return null;
        for (XNode k : kids) if (k.is(local)) return k;
        return null;
    }

    public List<XNode> children(String local) {
        ArrayList<XNode> out = new ArrayList<>();
        if (kids == null) return out;
        for (XNode k : kids) if (k.is(local)) out.add(k);
        return out;
    }

    public List<XNode> elements() {
        ArrayList<XNode> out = new ArrayList<>();
        if (kids == null) return out;
        for (XNode k : kids) if (!k.isText()) out.add(k);
        return out;
    }

    /** Follow a path of local names: path("a","b","c"). */
    public XNode path(String... locals) {
        XNode cur = this;
        for (String l : locals) {
            if (cur == null) return null;
            cur = cur.child(l);
        }
        return cur;
    }

    /** First descendant (depth-first, excluding self) with the local name. */
    public XNode find(String local) {
        if (kids == null) return null;
        for (XNode k : kids) {
            if (k.isText()) continue;
            if (k.is(local)) return k;
            XNode r = k.find(local);
            if (r != null) return r;
        }
        return null;
    }

    public List<XNode> findAll(String local) {
        ArrayList<XNode> out = new ArrayList<>();
        collect(this, local, out);
        return out;
    }

    private static void collect(XNode n, String local, List<XNode> out) {
        if (n.kids == null) return;
        for (XNode k : n.kids) {
            if (k.isText()) continue;
            if (k.is(local)) out.add(k);
            collect(k, local, out);
        }
    }

    /** Concatenated text of all descendant text nodes. */
    public String text() {
        if (isText()) return text;
        StringBuilder sb = new StringBuilder();
        appendText(this, sb);
        return sb.toString();
    }

    private static void appendText(XNode n, StringBuilder sb) {
        if (n.kids == null) return;
        for (XNode k : n.kids) {
            if (k.isText()) sb.append(k.text);
            else appendText(k, sb);
        }
    }

    public XNode add(XNode k) {
        k.parent = this;
        kids.add(k);
        return k;
    }

    public XNode insert(int index, XNode k) {
        k.parent = this;
        kids.add(index, k);
        return k;
    }

    public int indexInParent() {
        return parent == null ? -1 : parent.kids.indexOf(this);
    }

    public void insertAfter(XNode newNode) {
        parent.insert(indexInParent() + 1, newNode);
    }

    public void insertBefore(XNode newNode) {
        parent.insert(indexInParent(), newNode);
    }

    public void remove() {
        if (parent != null) {
            parent.kids.remove(this);
            parent = null;
        }
    }

    public void removeChildren(String local) {
        if (kids == null) return;
        for (int i = kids.size() - 1; i >= 0; i--) {
            if (kids.get(i).is(local)) kids.remove(i).parent = null;
        }
    }

    public void setText(String s) {
        kids.clear();
        add(textNode(s));
    }

    public boolean hasAncestor(String local) {
        XNode p = parent;
        while (p != null) {
            if (p.is(local)) return true;
            p = p.parent;
        }
        return false;
    }

    public XNode deepCopy() {
        if (isText()) return textNode(text);
        XNode n = elem(name);
        n.attrs.putAll(attrs);
        for (XNode k : kids) n.add(k.deepCopy());
        return n;
    }
}
