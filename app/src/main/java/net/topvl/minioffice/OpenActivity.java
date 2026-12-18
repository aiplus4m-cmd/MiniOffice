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

    /** Open a URI in the matching viewer. Unknown kinds are detected from the content. */
    public static void open(Activity a, Uri uri, String mime, int grantFlags) {
        String name = BaseDocActivity.displayName(a, uri);
        FileKind k = FileKind.fromName(name);
        if (k == FileKind.UNKNOWN) {
            if (mime == null) {
                try {
                    mime = a.getContentResolver().getType(uri);
                } catch (Exception ignored) {
                }
            }
            k = FileKind.fromMime(mime);
        }
        if (k == FileKind.UNKNOWN || k == FileKind.TEXT && !"txt".equals(Util.ext(name))) {
            FileKind s = sniff(a, uri);
            if (s != FileKind.UNKNOWN) k = s;
        }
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

    private static FileKind sniff(Activity a, Uri uri) {
        try (InputStream is = a.getContentResolver().openInputStream(uri)) {
            if (is == null) return FileKind.UNKNOWN;
            // Read up to 64 MB to inspect containers (zip / OLE2).
            byte[] data = Util.readAll(new LimitedStream(is, 64L * 1024 * 1024));
            return FileKind.sniff(data);
        } catch (Throwable e) {
            return FileKind.UNKNOWN;
        }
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
