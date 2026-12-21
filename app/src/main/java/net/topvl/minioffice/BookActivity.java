package net.topvl.minioffice;

import android.app.AlertDialog;
import android.graphics.Color;
import android.net.Uri;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import net.topvl.minioffice.book.EpubBook;
import net.topvl.minioffice.core.Util;

import java.util.Locale;

/** EPUB reader: one chapter at a time, table of contents, night mode, remembers position. */
public class BookActivity extends BaseDocActivity {
    private static final int M_TOC = 1, M_TEXT = 2, M_NIGHT = 3, M_SHARE = 4, M_PRINT = 5;
    private WebView web;
    private TextView label;
    private EpubBook book;
    private int chapter;
    private float pendingScroll = -1;

    @Override
    protected void onCreateContent(FrameLayout frame) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        web = WebHelper.create(this, this::resource, false, this::onPage);
        col.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(getResources().getColor(R.color.card));
        bar.setElevation(Ui.dp(this, 4));
        ImageButton prev = new ImageButton(this);
        prev.setImageResource(R.drawable.ic_prev);
        prev.setBackground(null);
        prev.setContentDescription(getString(R.string.prev));
        prev.setOnClickListener(v -> go(chapter - 1, 0));
        ImageButton next = new ImageButton(this);
        next.setImageResource(R.drawable.ic_next);
        next.setBackground(null);
        next.setContentDescription(getString(R.string.next));
        next.setOnClickListener(v -> go(chapter + 1, 0));
        int p = Ui.dp(this, 12);
        prev.setPadding(p, p, p, p);
        next.setPadding(p, p, p, p);
        label = new TextView(this);
        label.setGravity(Gravity.CENTER);
        label.setTextColor(getResources().getColor(R.color.text));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        label.setOnClickListener(v -> showToc());
        bar.addView(prev);
        bar.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        bar.addView(next);
        col.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48)));
        frame.addView(col);
    }

    private String readerCss() {
        String css = "html{-webkit-text-size-adjust:100%}"
                + "body{margin:0 auto !important;padding:14px 18px 40px 18px !important;line-height:1.6 !important;max-width:48em;word-wrap:break-word}"
                + "img,svg,video{max-width:100% !important;height:auto !important}"
                + "pre{white-space:pre-wrap}"
                + "@media print{html,body{background:#fff !important;color:#000 !important}body{max-width:none;padding:0 !important}}";
        if (Ui.readerNight(this))
            css += "html,body{background:#121212 !important;color:#ddd !important}"
                    + "*{color:inherit !important;background-color:transparent !important}a{color:#8ab4f8 !important}";
        return css;
    }

    private byte[] resource(String path) {
        if (book == null) return null;
        byte[] b = book.pkg.get(path);
        if (b == null) return null;
        String e = Util.ext(path);
        if (e.equals("xhtml") || e.equals("html") || e.equals("htm") || e.equals("xht"))
            return EpubBook.injectCss(b, readerCss());
        return b;
    }

    @Override
    protected Object parse(byte[] data) throws Exception {
        return EpubBook.load(data);
    }

    @Override
    protected void show(Object parsed) {
        book = (EpubBook) parsed;
        if (book.title != null && !book.title.isEmpty()) setTitle(book.title);
        String pos = Ui.prefs(this).getString(posKey(), null);
        int ch = 0;
        float frac = 0;
        if (pos != null) {
            try {
                String[] parts = pos.split(";");
                ch = Integer.parseInt(parts[0]);
                frac = Float.parseFloat(parts[1]);
            } catch (Exception ignored) {
            }
        }
        go(ch, frac);
        invalidateOptionsMenu();
    }

    private String posKey() {
        return "epub:" + uri;
    }

    private void go(int ch, float frac) {
        if (book == null) return;
        if (ch < 0 || ch >= book.spine.size()) return;
        chapter = ch;
        pendingScroll = frac;
        applyBackground();
        web.loadUrl(WebHelper.BASE + Uri.encode(book.spine.get(ch), "/"));
        updateLabel();
    }

    private void goHref(String href) {
        int idx = book.spineIndex(href);
        if (idx < 0) return;
        chapter = idx;
        pendingScroll = -1;
        String frag = "";
        int h = href.indexOf('#');
        if (h >= 0) frag = href.substring(h);
        web.loadUrl(WebHelper.BASE + Uri.encode(book.spine.get(idx), "/") + frag);
        updateLabel();
    }

    private void updateLabel() {
        label.setText(getString(R.string.chapter, chapter + 1, book.spine.size()));
    }

    private void onPage(String url) {
        if (book == null) return;
        Uri u = Uri.parse(url);
        String path = u.getPath();
        if (path != null) {
            while (path.startsWith("/")) path = path.substring(1);
            int idx = book.spineIndex(path);
            if (idx >= 0 && idx != chapter) {
                chapter = idx;
                updateLabel();
            }
        }
        if (pendingScroll > 0) {
            final float f = pendingScroll;
            pendingScroll = -1;
            web.postDelayed(() -> {
                float density = getResources().getDisplayMetrics().density;
                web.scrollTo(0, (int) (f * web.getContentHeight() * density));
            }, 300);
        }
    }

    private void savePosition() {
        if (book == null || uri == null) return;
        float density = getResources().getDisplayMetrics().density;
        float h = web.getContentHeight() * density;
        float frac = h > 0 ? web.getScrollY() / h : 0;
        Ui.prefs(this).edit().putString(posKey(), chapter + ";" + String.format(Locale.ROOT, "%.4f", frac)).apply();
    }

    @Override
    protected void onPause() {
        savePosition();
        super.onPause();
    }

    private void applyBackground() {
        web.setBackgroundColor(Ui.readerNight(this) ? 0xFF121212 : Color.WHITE);
    }

    private void showToc() {
        if (book == null || book.toc.isEmpty()) return;
        String[] labels = new String[book.toc.size()];
        for (int i = 0; i < labels.length; i++) {
            EpubBook.TocEntry e = book.toc.get(i);
            StringBuilder sb = new StringBuilder();
            for (int d = 0; d < Math.min(e.depth, 4); d++) sb.append("    ");
            labels[i] = sb + e.label;
        }
        new AlertDialog.Builder(this).setTitle(R.string.toc)
                .setItems(labels, (d, w) -> goHref(book.toc.get(w).href))
                .setNegativeButton(R.string.cancel, null).show();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, M_TOC, 0, R.string.toc).setIcon(R.drawable.ic_toc).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, M_NIGHT, 1, R.string.night_mode).setIcon(R.drawable.ic_night).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        menu.add(0, M_TEXT, 2, R.string.text_size).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(0, M_PRINT, 3, R.string.print_chapter).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(0, M_SHARE, 4, R.string.share).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case M_TOC:
                showToc();
                return true;
            case M_NIGHT: {
                savePosition();
                Ui.setReaderNight(this, !Ui.readerNight(this));
                String pos = Ui.prefs(this).getString(posKey(), "0;0");
                float f = 0;
                try {
                    f = Float.parseFloat(pos.split(";")[1]);
                } catch (Exception ignored) {
                }
                go(chapter, f);
                return true;
            }
            case M_TEXT:
                textSize();
                return true;
            case M_PRINT:
                if (book != null) Printer.web(this, web, name);
                return true;
            case M_SHARE:
                share();
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void textSize() {
        final int[] zoom = {Ui.prefs(this).getInt("bookZoom", 100)};
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 20);
        v.setPadding(p, p, p, 0);
        final TextView t = new TextView(this);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(getResources().getColor(R.color.text));
        t.setText(zoom[0] + "%");
        SeekBar sb = new SeekBar(this);
        sb.setMax(30);
        sb.setProgress((zoom[0] - 50) / 10);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int prog, boolean user) {
                zoom[0] = 50 + prog * 10;
                t.setText(zoom[0] + "%");
                web.getSettings().setTextZoom(zoom[0]);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
        v.addView(t);
        v.addView(sb);
        new AlertDialog.Builder(this).setTitle(R.string.text_size).setView(v)
                .setOnDismissListener(d -> Ui.prefs(this).edit().putInt("bookZoom", zoom[0]).apply())
                .setPositiveButton(R.string.ok, null).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.getSettings().setTextZoom(Ui.prefs(this).getInt("bookZoom", 100));
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        super.onBackPressed();
    }

    @SuppressWarnings("unused")
    private void hide(View v) {
    }
}
