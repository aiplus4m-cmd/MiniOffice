package net.topvl.minioffice;

import android.app.AlertDialog;
import android.os.ParcelFileDescriptor;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import net.topvl.minioffice.pdf.PdfView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** PDF reader. */
public class PdfActivity extends BaseDocActivity implements PdfView.Listener {
    private static final int M_PAGE = 1, M_NIGHT = 2, M_SHARE = 3, M_PRINT = 4;
    private PdfView pdf;
    private TextView indicator;
    private File tempCopy;
    private final Runnable hideIndicator = () -> indicator.animate().alpha(0f).setDuration(400).start();

    @Override
    protected void onCreateContent(FrameLayout frame) {
        pdf = new PdfView(this);
        pdf.setListener(this);
        pdf.setNight(Ui.readerNight(this));
        frame.addView(pdf);
        indicator = new TextView(this);
        indicator.setTextColor(0xFFFFFFFF);
        indicator.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        int p = Ui.dp(this, 6);
        indicator.setPadding(p * 2, p, p * 2, p);
        indicator.setBackground(Ui.rounded(0xAA202124, Ui.dp(this, 14)));
        indicator.setAlpha(0f);
        indicator.setOnClickListener(v -> goToPageDialog());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Ui.dp(this, 20);
        frame.addView(indicator, lp);
    }

    @Override
    protected void startLoad() {
        showProgress(true);
        Ui.bg(this, () -> {
            ParcelFileDescriptor fd = null;
            try {
                fd = getContentResolver().openFileDescriptor(uri, "r");
                // PdfRenderer needs a seekable descriptor; probe it.
                if (fd != null) android.system.Os.lseek(fd.getFileDescriptor(), 0, android.system.OsConstants.SEEK_SET);
            } catch (Throwable e) {
                if (fd != null) try {
                    fd.close();
                } catch (Exception ignored) {
                }
                fd = null;
            }
            if (fd == null) {
                // Copy to a temporary file (non-seekable streams, e.g. some cloud providers).
                tempCopy = new File(getCacheDir(), "view.pdf");
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(tempCopy)) {
                    if (in == null) throw new java.io.FileNotFoundException();
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                fd = ParcelFileDescriptor.open(tempCopy, ParcelFileDescriptor.MODE_READ_ONLY);
            }
            return fd;
        }, fd -> pdf.open(fd), e -> {
            showProgress(false);
            Ui.error(this, getString(R.string.cannot_open, Ui.message(e)), true);
        });
    }

    @Override
    protected Object parse(byte[] data) {
        return null;
    }

    @Override
    protected void show(Object parsed) {
    }

    private String pageKey() {
        return "pdf:" + uri;
    }

    @Override
    public void onReady(int count) {
        showProgress(false);
        Recents.add(this, uri, name, kind);
        int last = Ui.prefs(this).getInt(pageKey(), 0);
        if (last > 0 && last < count) pdf.goToPage(last);
        onPageChanged(pdf.currentPage(), count);
        invalidateOptionsMenu();
    }

    @Override
    public void onError(Throwable e) {
        showProgress(false);
        String msg = e instanceof SecurityException ? getString(R.string.pdf_password) : getString(R.string.cannot_open, Ui.message(e));
        Ui.error(this, msg, true);
    }

    @Override
    public void onPageChanged(int page, int count) {
        indicator.setText((page + 1) + " / " + count);
        indicator.animate().cancel();
        indicator.setAlpha(1f);
        indicator.removeCallbacks(hideIndicator);
        indicator.postDelayed(hideIndicator, 1500);
    }

    @Override
    protected void onPause() {
        if (pdf.getPageCount() > 0) Ui.prefs(this).edit().putInt(pageKey(), pdf.currentPage()).apply();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        pdf.release();
        if (tempCopy != null) //noinspection ResultOfMethodCallIgnored
            tempCopy.delete();
        super.onDestroy();
    }

    private void goToPageDialog() {
        final int n = pdf.getPageCount();
        if (n == 0) return;
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setHint(getString(R.string.page_number, n));
        e.setText(String.valueOf(pdf.currentPage() + 1));
        e.selectAll();
        FrameLayout f = new FrameLayout(this);
        int p = Ui.dp(this, 20);
        f.setPadding(p, p / 2, p, 0);
        f.addView(e);
        new AlertDialog.Builder(this).setTitle(R.string.go_to_page).setView(f)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    try {
                        pdf.goToPage(Integer.parseInt(e.getText().toString().trim()) - 1);
                    } catch (NumberFormatException ignored) {
                    }
                }).setNegativeButton(R.string.cancel, null).show();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, M_PAGE, 0, R.string.go_to_page).setIcon(R.drawable.ic_page).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        menu.add(0, M_NIGHT, 1, R.string.night_mode).setIcon(R.drawable.ic_night).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        menu.add(0, M_PRINT, 2, R.string.print).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(0, M_SHARE, 3, R.string.share).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case M_PAGE:
                goToPageDialog();
                return true;
            case M_NIGHT: {
                boolean n = !Ui.readerNight(this);
                Ui.setReaderNight(this, n);
                pdf.setNight(n);
                return true;
            }
            case M_PRINT:
                Printer.pdf(this, tempCopy != null ? android.net.Uri.fromFile(tempCopy) : uri, name);
                return true;
            case M_SHARE:
                share();
                return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
