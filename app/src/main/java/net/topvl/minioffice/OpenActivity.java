package net.topvl.minioffice;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.widget.Toast;

import net.topvl.minioffice.core.Util;

import java.io.InputStream;

/** Receives VIEW / SEND intents from other apps and routes them to the right viewer. */
public class OpenActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        Uri uri = in.getData();
        if (uri == null && Intent.ACTION_SEND.equals(in.getAction())) {
            Parcelable p = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (p instanceof Uri) uri = (Uri) p;
        }
        if (uri == null) {
            finish();
            return;
        }
        open(this, uri, in.getType(), in.getFlags());
        finish();
    }

    /** Open a URI in the matching viewer. The content decides; name and MIME type are fallbacks. */
    public static void open(Activity a, Uri uri, String mime, int grantFlags) {
        String name = BaseDocActivity.displayName(a, uri);
        if (mime == null || mime.equals("*/*")) {
            try {
                mime = a.getContentResolver().getType(uri);
            } catch (Exception ignored) {
            }
        }
        FileKind k = FileKind.decide(FileKind.fromName(name), FileKind.fromMime(mime), sniff(a, uri));
        if (k == FileKind.UNKNOWN) {
            Toast.makeText(a, R.string.unsupported, Toast.LENGTH_LONG).show();
            return;
        }
        Intent i = new Intent(a, k.activity());
        i.setData(uri);
        i.putExtra(BaseDocActivity.EXTRA_KIND, k.name());
        if (name != null) i.putExtra(BaseDocActivity.EXTRA_NAME, name);
        i.addFlags(grantFlags & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            a.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(a, Ui.message(e), Toast.LENGTH_LONG).show();
        }
    }

    /** Detect the kind from the content, reading only as much as needed. */
    static FileKind sniff(Activity a, Uri uri) {
        try (InputStream raw = a.getContentResolver().openInputStream(uri)) {
            if (raw == null) return FileKind.UNKNOWN;
            return sniffStream(raw);
        } catch (Throwable e) {
            return FileKind.UNKNOWN;
        }
    }

    static FileKind sniffStream(InputStream raw) throws java.io.IOException {
        java.io.BufferedInputStream in = new java.io.BufferedInputStream(raw, 65536);
        in.mark(65536);
        byte[] head = new byte[4096];
        int n = 0, r;
        while (n < head.length && (r = in.read(head, n, head.length - n)) > 0) n += r;
        in.reset();
        if (n < 8) return FileKind.UNKNOWN;
        if (head[0] == 'P' && head[1] == 'K') {
            try {
                java.util.zip.ZipInputStream zin = new java.util.zip.ZipInputStream(in);
                java.util.zip.ZipEntry e;
                int count = 0;
                while ((e = zin.getNextEntry()) != null && count++ < 5000) {
                    String en = e.getName().toLowerCase(java.util.Locale.ROOT);
                    if (en.startsWith("/")) en = en.substring(1);
                    if (en.equals("word/document.xml")) return FileKind.DOCX;
                    if (en.equals("xl/workbook.xml")) return FileKind.XLSX;
                    if (en.equals("ppt/presentation.xml")) return FileKind.PPTX;
                    if (en.equals("meta-inf/container.xml") || en.endsWith(".opf")) return FileKind.EPUB;
                    if (en.equals("mimetype")) {
                        byte[] m = new byte[64];
                        int k = zin.read(m);
                        if (k > 0 && new String(m, 0, k, "US-ASCII").trim().equals("application/epub+zip"))
                            return FileKind.EPUB;
                    }
                    if (en.endsWith(".fb2")) return FileKind.FB2;
                }
            } catch (Exception ignored) {
            }
            return FileKind.UNKNOWN;
        }
        if ((head[0] & 0xFF) == 0xD0 && (head[1] & 0xFF) == 0xCF && (head[2] & 0xFF) == 0x11 && (head[3] & 0xFF) == 0xE0) {
            return FileKind.sniff(Util.readAll(new LimitedStream(in, 64L * 1024 * 1024)));
        }
        return FileKind.sniff(java.util.Arrays.copyOf(head, n));
    }

    private static final class LimitedStream extends java.io.FilterInputStream {
        long left;

        LimitedStream(InputStream in, long max) {
            super(in);
            left = max;
        }

        @Override
        public int read(byte[] b, int off, int len) throws java.io.IOException {
            if (left <= 0) return -1;
            int n = super.read(b, off, (int) Math.min(len, left));
            if (n > 0) left -= n;
            return n;
        }
    }
}
