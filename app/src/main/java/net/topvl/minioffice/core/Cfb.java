package net.topvl.minioffice.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Minimal reader for OLE2 Compound File Binary (legacy .doc/.xls/.ppt). */
public final class Cfb {
    private static final int END = -2;
    private final byte[] d;
    private final int secSize;
    private final int miniSecSize;
    private final int miniCutoff;
    private int[] fat;
    private int[] miniFat;
    private byte[] miniStream;
    private final List<Entry> dir = new ArrayList<>();

    public static final class Entry {
        public String name;
        public int type, start;
        public long size;
    }

    public static boolean isCfb(byte[] b) {
        return b != null && b.length > 512 && (b[0] & 0xFF) == 0xD0 && (b[1] & 0xFF) == 0xCF
                && (b[2] & 0xFF) == 0x11 && (b[3] & 0xFF) == 0xE0;
    }

    public Cfb(byte[] data) throws IOException {
        if (!isCfb(data)) throw new IOException("Not an OLE2 compound file");
        d = data;
        secSize = 1 << Util.u16(d, 0x1E);
        miniSecSize = 1 << Util.u16(d, 0x20);
        int numFat = Util.i32(d, 0x2C);
        int firstDir = Util.i32(d, 0x30);
        miniCutoff = Util.i32(d, 0x38);
        int firstMiniFat = Util.i32(d, 0x3C);
        int firstDifat = Util.i32(d, 0x44);
        if (secSize < 512 || secSize > 65536) throw new IOException("Bad sector size");

        List<Integer> fatSecs = new ArrayList<>();
        for (int i = 0; i < 109 && fatSecs.size() < numFat; i++) {
            int s = Util.i32(d, 0x4C + i * 4);
            if (s >= 0) fatSecs.add(s);
        }
        int difat = firstDifat;
        int guard = 0;
        while (difat >= 0 && fatSecs.size() < numFat && guard++ < 100000) {
            int off = offset(difat);
            if (off + secSize > d.length) break;
            int per = secSize / 4 - 1;
            for (int i = 0; i < per && fatSecs.size() < numFat; i++) {
                int s = Util.i32(d, off + i * 4);
                if (s >= 0) fatSecs.add(s);
            }
            difat = Util.i32(d, off + per * 4);
        }
        int per = secSize / 4;
        fat = new int[fatSecs.size() * per];
        for (int i = 0; i < fatSecs.size(); i++) {
            int off = offset(fatSecs.get(i));
            for (int j = 0; j < per; j++) {
                fat[i * per + j] = off + j * 4 + 4 <= d.length ? Util.i32(d, off + j * 4) : END;
            }
        }
        byte[] dirBytes = readChain(firstDir, -1);
        for (int o = 0; o + 128 <= dirBytes.length; o += 128) {
            Entry e = new Entry();
            int nl = Util.u16(dirBytes, o + 0x40);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i + 1 < nl - 1 && i < 64; i += 2) sb.append((char) Util.u16(dirBytes, o + i));
            e.name = sb.toString();
            e.type = dirBytes[o + 0x42] & 0xFF;
            e.start = Util.i32(dirBytes, o + 0x74);
            e.size = Util.i32(dirBytes, o + 0x78) & 0xFFFFFFFFL;
            dir.add(e);
        }
        if (!dir.isEmpty() && dir.get(0).type == 5) {
            Entry root = dir.get(0);
            miniStream = readChain(root.start, root.size);
        }
        byte[] mf = firstMiniFat >= 0 ? readChain(firstMiniFat, -1) : new byte[0];
        miniFat = new int[mf.length / 4];
        for (int i = 0; i < miniFat.length; i++) miniFat[i] = Util.i32(mf, i * 4);
    }

    private int offset(int sec) {
        return (sec + 1) * secSize;
    }

    private byte[] readChain(int start, long size) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int s = start;
        int guard = 0;
        while (s >= 0 && s < fat.length && guard++ < fat.length + 1) {
            int off = offset(s);
            if (off >= d.length) break;
            int len = Math.min(secSize, d.length - off);
            bos.write(d, off, len);
            if (size >= 0 && bos.size() >= size) break;
            s = fat[s];
        }
        byte[] r = bos.toByteArray();
        if (size >= 0 && r.length > size) {
            byte[] t = new byte[(int) size];
            System.arraycopy(r, 0, t, 0, (int) size);
            return t;
        }
        return r;
    }

    private byte[] readMini(int start, long size) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int s = start;
        int guard = 0;
        while (s >= 0 && s < miniFat.length + 1 && guard++ < miniFat.length + 1 && bos.size() < size) {
            int off = s * miniSecSize;
            if (miniStream == null || off >= miniStream.length) break;
            bos.write(miniStream, off, Math.min(miniSecSize, miniStream.length - off));
            if (s >= miniFat.length) break;
            s = miniFat[s];
        }
        byte[] r = bos.toByteArray();
        if (r.length > size) {
            byte[] t = new byte[(int) size];
            System.arraycopy(r, 0, t, 0, (int) size);
            return t;
        }
        return r;
    }

    public List<Entry> entries() {
        return dir;
    }

    public byte[] stream(String name) {
        for (Entry e : dir) {
            if (e.type == 2 && e.name.equalsIgnoreCase(name)) {
                if (e.size < miniCutoff) return readMini(e.start, e.size);
                return readChain(e.start, e.size);
            }
        }
        return null;
    }
}
