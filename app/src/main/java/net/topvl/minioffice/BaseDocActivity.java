package net.topvl.minioffice;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.MenuItem;
import android.widget.FrameLayout;
import android.widget.ProgressBar;

import net.topvl.minioffice.core.Util;

import java.io.InputStream;
import java.io.OutputStream;

/** Common plumbing: open the document in the background, save / save-as, unsaved-changes prompt. */
public abstract class BaseDocActivity extends Activity {
    public static final String EXTRA_KIND = "kind";
    public static final String EXTRA_NAME = "name";
    public static final String EXTRA_NEW = "new";
    private static final int REQ_SAVE_AS = 7001;

    protected Uri uri;
    protected String name;
    protected FileKind kind;
    protected boolean isNew;
    protected boolean dirty;
    protected FrameLayout frame;
    private ProgressBar progress;
    private byte[] pendingSave;
    private Runnable afterSave;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        uri = in.getData();
        isNew = in.getBooleanExtra(EXTRA_NEW, false);
        String k = in.getStringExtra(EXTRA_KIND);
        kind = k == null ? FileKind.UNKNOWN : FileKind.valueOf(k);
        name = in.getStringExtra(EXTRA_NAME);
        if (name == null && uri != null) name = displayName(this, uri);
        if (name == null) name = getString(R.string.app_name);
        frame = new FrameLayout(this);
        setContentView(frame);
        setTitle(name);
        ActionBar ab = getActionBar();
        if (ab != null) ab.setDisplayHomeAsUpEnabled(true);
        onCreateContent(frame);
        progress = new ProgressBar(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48), Gravity.CENTER);
        frame.addView(progress, lp);
        if (isNew) {
            showProgress(false);
            onNewDocument();
        } else if (uri == null) {
            Ui.error(this, getString(R.string.unsupported), true);
        } else {
            startLoad();
        }
    }

    protected abstract void onCreateContent(FrameLayout frame);

    /** Parse the file (background thread). */
    protected abstract Object parse(byte[] data) throws Exception;

    /** Show the parsed document (UI thread). */
    protected abstract void show(Object parsed);

    protected void onNewDocument() {
    }

    protected void startLoad() {
        showProgress(true);
        Ui.bg(this, () -> {
            byte[] d = readBytes();
            FileKind s = FileKind.sniff(d);
            if (s.isStrong() && s.activity() != getClass()) return s;
            return parse(d);
        }, r -> {
            showProgress(false);
            if (r instanceof FileKind) {
                forwardTo((FileKind) r);
                return;
            }
            try {
                show(r);
                Recents.add(this, uri, name, kind);
            } catch (Throwable e) {
                Ui.error(this, getString(R.string.cannot_open, Ui.message(e)), true);
            }
        }, e -> {
            showProgress(false);
            Ui.error(this, getString(R.string.cannot_open, Ui.message(e)), true);
        });
    }

    /** The file turned out to be another kind: hand it to the right viewer. */
    protected void forwardTo(FileKind k) {
        Intent i = new Intent(this, k.activity());
        i.setData(uri);
        i.putExtra(EXTRA_KIND, k.name());
        i.putExtra(EXTRA_NAME, name);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | (getIntent().getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION));
        try {
            startActivity(i);
        } catch (Exception e) {
            Ui.toast(this, Ui.message(e));
        }
        finish();
    }

    protected byte[] readBytes() throws Exception {
        ContentResolver cr = getContentResolver();
        try (InputStream is = cr.openInputStream(uri)) {
            if (is == null) throw new java.io.FileNotFoundException(String.valueOf(uri));
            return Util.readAll(is);
        }
    }

    protected void showProgress(boolean on) {
        if (progress != null) {
            progress.setVisibility(on ? android.view.View.VISIBLE : android.view.View.GONE);
            progress.bringToFront();
        }
    }

    public static String displayName(Context c, Uri u) {
        String n = null;
        if ("content".equals(u.getScheme())) {
            try (Cursor cur = c.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cur != null && cur.moveToFirst()) n = cur.getString(0);
            } catch (Exception ignored) {
            }
        }
        if (n == null) {
            n = u.getLastPathSegment();
            if (n != null && n.contains("/")) n = n.substring(n.lastIndexOf('/') + 1);
        }
        return n;
    }

    // ------------------------------------------------------------------ saving

    /** Bytes of the document in its save format (background thread). */
    protected byte[] produce() throws Exception {
        throw new UnsupportedOperationException();
    }

    protected String saveMime() {
        return "application/octet-stream";
    }

    protected String suggestedName() {
        return name;
    }

    /** Whether the current URI can receive the save (same format as opened). */
    protected boolean canSaveInPlace() {
        return uri != null && !isNew;
    }

    protected void onSaved() {
    }

    protected void save(final Runnable after) {
        if (!canSaveInPlace()) {
            saveAs(after);
            return;
        }
        showProgress(true);
        final Uri target = uri;
        Ui.bg(this, () -> {
            byte[] data = produce();
            write(target, data);
            return data;
        }, d -> {
            showProgress(false);
            dirty = false;
            Ui.toast(this, getString(R.string.saved));
            onSaved();
            if (after != null) after.run();
        }, e -> {
            showProgress(false);
            // Read-only source (e.g. opened from another app): ask where to save instead.
            saveAs(after);
        });
    }

    protected void saveAs(final Runnable after) {
        showProgress(true);
        Ui.bg(this, this::produce, data -> {
            showProgress(false);
            pendingSave = data;
            afterSave = after;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType(saveMime());
            i.putExtra(Intent.EXTRA_TITLE, suggestedName());
            try {
                startActivityForResult(i, REQ_SAVE_AS);
            } catch (Exception e) {
                Ui.error(this, getString(R.string.save_failed, Ui.message(e)), false);
            }
        }, e -> {
            showProgress(false);
            Ui.error(this, getString(R.string.save_failed, Ui.message(e)), false);
        });
    }

    private void write(Uri target, byte[] data) throws Exception {
        OutputStream os;
        try {
            os = getContentResolver().openOutputStream(target, "wt");
        } catch (Exception e) {
            os = getContentResolver().openOutputStream(target, "w");
        }
        if (os == null) throw new java.io.IOException("Cannot write");
        try {
            os.write(data);
            os.flush();
        } finally {
            os.close();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_SAVE_AS) return;
        final byte[] bytes = pendingSave;
        pendingSave = null;
        final Runnable after = afterSave;
        afterSave = null;
        if (res != RESULT_OK || data == null || data.getData() == null || bytes == null) return;
        final Uri target = data.getData();
        showProgress(true);
        Ui.bg(this, () -> {
            write(target, bytes);
            return target;
        }, t -> {
            showProgress(false);
            try {
                getContentResolver().takePersistableUriPermission(t,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            uri = t;
            isNew = false;
            String n = displayName(this, t);
            if (n != null) name = n;
            FileKind k = FileKind.fromName(name);
            if (k != FileKind.UNKNOWN) kind = k;
            setTitle(name);
            dirty = false;
            Recents.add(this, uri, name, kind);
            Ui.toast(this, getString(R.string.saved));
            onSaved();
            invalidateOptionsMenu();
            if (after != null) after.run();
        }, e -> {
            showProgress(false);
            Ui.error(this, getString(R.string.save_failed, Ui.message(e)), false);
        });
    }

    @Override
    public void onBackPressed() {
        if (dirty) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.unsaved_title)
                    .setMessage(R.string.unsaved_msg)
                    .setPositiveButton(R.string.save, (d, w) -> save(this::finish))
                    .setNegativeButton(R.string.discard, (d, w) -> finish())
                    .setNeutralButton(R.string.cancel, null)
                    .show();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    protected void share() {
        if (uri == null) return;
        Intent i = new Intent(Intent.ACTION_SEND);
        String type = getContentResolver().getType(uri);
        i.setType(type == null ? "application/octet-stream" : type);
        i.putExtra(Intent.EXTRA_STREAM, uri);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(i, getString(R.string.share)));
        } catch (Exception e) {
            Ui.toast(this, Ui.message(e));
        }
    }
}
