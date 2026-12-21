package net.topvl.minioffice;

import android.app.AlertDialog;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import net.topvl.minioffice.book.Fb2Converter;
import net.topvl.minioffice.book.MobiReader;
import net.topvl.minioffice.core.Util;
import net.topvl.minioffice.core.ZipPkg;
import net.topvl.minioffice.slide.PptReader;
import net.topvl.minioffice.slide.PptxConverter;
import net.topvl.minioffice.word.DocReader;
import net.topvl.minioffice.word.DocxDocument;
import net.topvl.minioffice.word.RtfReader;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** Viewer for Word, PowerPoint, FB2, MOBI, text and HTML; editor for .docx text. */
public class DocViewerActivity extends BaseDocActivity {
    private static final int M_EDIT = 1, M_DONE = 2, M_CANCEL_EDIT = 3, M_FIND = 4, M_SAVE = 5, M_SAVE_AS = 6,
            M_TEXT = 7, M_NIGHT = 8, M_SHARE = 9, M_PRINT = 10;

    private WebView web;
    private EditText editor;
    private LinearLayout findBar;
    private EditText findInput;
    private TextView findCount;
    private String html;
    private String docTitle;
    private boolean js;
    private boolean fixedLayout;
    private boolean editing;
    private boolean converted;
    private DocxDocument docx;
    private List<String> legacyParas;
    private WebHelper.Provider provider;
    private String originalEditText;

    private static final class Parsed {
        String html;
        boolean js, fixed;
        DocxDocument docx;
        List<String> paras;
        WebHelper.Provider provider;
        String note;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
    }

    @Override
    protected void onCreateContent(FrameLayout frame) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        findBar = buildFindBar();
        findBar.setVisibility(View.GONE);
        col.addView(findBar);
        FrameLayout content = new FrameLayout(this);
        web = WebHelper.create(this, path -> {
            if ("__doc.html".equals(path)) return html == null ? null : WebHelper.withNight(html, Ui.readerNight(this)).getBytes(StandardCharsets.UTF_8);
            return provider == null ? null : provider.get(path);
        }, true, null);
        web.setFindListener((active, count, done) -> {
            if (done) findCount.setText(count == 0 ? "0/0" : (active + 1) + "/" + count);
        });
        content.addView(web);
        editor = new EditText(this);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        editor.setHorizontallyScrolling(false);
        editor.setVerticalScrollBarEnabled(true);
        editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        editor.setLineSpacing(0, 1.25f);
        int p = Ui.dp(this, 12);
        editor.setPadding(p, p, p, p);
        editor.setBackgroundColor(getResources().getColor(R.color.card));
        editor.setTextColor(getResources().getColor(R.color.text));
        editor.setVisibility(View.GONE);
        content.addView(editor, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        col.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        frame.addView(col);
    }

    private LinearLayout buildFindBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(getResources().getColor(R.color.card));
        bar.setElevation(Ui.dp(this, 3));
        int p = Ui.dp(this, 6);
        bar.setPadding(p, 0, p, 0);
        findInput = new EditText(this);
        findInput.setHint(R.string.find_hint);
        findInput.setSingleLine(true);
        findInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        findInput.setOnEditorActionListener((v, id, ev) -> {
            web.findAllAsync(findInput.getText().toString());
            hideKeyboard(findInput);
            return true;
        });
        bar.addView(findInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        findCount = new TextView(this);
        findCount.setTextColor(getResources().getColor(R.color.text2));
        findCount.setPadding(p, 0, p, 0);
        bar.addView(findCount);
        bar.addView(textButton("\u25B2", v -> web.findNext(false)));
        bar.addView(textButton("\u25BC", v -> web.findNext(true)));
        bar.addView(textButton("\u2715", v -> {
            web.clearMatches();
            findBar.setVisibility(View.GONE);
            hideKeyboard(findInput);
        }));
        return bar;
    }

    private TextView textButton(String label, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        t.setTextColor(getResources().getColor(R.color.brand_blue));
        int p = Ui.dp(this, 10);
        t.setPadding(p, p, p, p);
        t.setOnClickListener(l);
        return t;
    }

    private void hideKeyboard(View v) {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    // ------------------------------------------------------------------ loading

    @Override
    protected Object parse(byte[] data) throws Exception {
        Parsed r = new Parsed();
        FileKind k = kind;
        // Content-based corrections (e.g. a ".doc" that is really .docx or RTF).
        if ((k == FileKind.DOC || k == FileKind.DOCX) && ZipPkg.isZip(data)) k = FileKind.DOCX;
        if (k == FileKind.PPT && ZipPkg.isZip(data)) k = FileKind.PPTX;
        if (k == FileKind.UNKNOWN || k == FileKind.TEXT) {
            FileKind s = FileKind.sniff(data);
            if (s != FileKind.UNKNOWN && s != FileKind.PDF && s.activity() == DocViewerActivity.class) k = s;
        }
        kind = k;
        String title = name;
        switch (k) {
            case DOCX: {
                DocxDocument d = DocxDocument.load(data);
                r.docx = d;
                r.html = d.toHtml(title);
                r.provider = d::resource;
                r.js = true;
                break;
            }
            case DOC: {
                List<String> paras;
                if (RtfReader.isRtf(data)) paras = RtfReader.paragraphs(data);
                else if (net.topvl.minioffice.core.Cfb.isCfb(data)) paras = DocReader.paragraphs(data);
                else {
                    String t = Util.decodeText(data);
                    if (t.toLowerCase().contains("<html")) {
                        r.html = t;
                        break;
                    }
                    paras = java.util.Arrays.asList(t.split("\r?\n", -1));
                }
                r.paras = paras;
                r.html = DocReader.toHtml(paras, title);
                r.js = true;
                break;
            }
            case PPTX: {
                PptxConverter pc = PptxConverter.open(data);
                r.html = pc.render(title);
                r.provider = pc::resource;
                r.js = true;
                r.fixed = true;
                break;
            }
            case PPT: {
                r.html = PptReader.toHtml(PptReader.slides(data), title);
                r.js = true;
                r.note = getString(R.string.ppt_text_only);
                break;
            }
            case FB2:
                r.html = Fb2Converter.toHtml(data, title);
                r.js = false;
                break;
            case MOBI: {
                final MobiReader m = MobiReader.open(data);
                r.html = m.toHtml(title);
                r.provider = path -> {
                    if (!path.startsWith("mobi/")) return null;
                    try {
                        return m.image(Integer.parseInt(path.substring(5)));
                    } catch (NumberFormatException e) {
                        return null;
                    }
                };
                r.js = false;
                break;
            }
            case HTML:
                r.html = Util.decodeText(data);
                if (Ui.readerNight(this))
                    r.html = net.topvl.minioffice.book.EpubBook.injectCssString(r.html,
                            "html,body{background:#121212 !important;color:#ddd !important}a{color:#8ab4f8 !important}");
                r.js = false;
                break;
            default: {
                String t = Util.decodeText(data);
                r.html = Util.htmlHead(title, "pre{white-space:pre-wrap;word-wrap:break-word;font-family:monospace;font-size:14px;margin:0}")
                        + "<body><pre>" + Util.esc(t) + "</pre></body></html>";
                r.js = false;
            }
        }
        return r;
    }

    @Override
    protected void show(Object o) {
        Parsed r = (Parsed) o;
        docx = r.docx;
        legacyParas = r.paras;
        provider = r.provider;
        js = r.js;
        fixedLayout = r.fixed;
        load(r.html);
        if (r.note != null) Ui.toast(this, r.note);
        invalidateOptionsMenu();
    }

    @Override
    protected void onNewDocument() {
        try {
            docx = DocxDocument.blank();
            kind = FileKind.DOCX;
            provider = docx::resource;
            js = true;
            load(docx.toHtml(name));
            enterEdit();
        } catch (Exception e) {
            Ui.error(this, Ui.message(e), true);
        }
    }

    private void load(String h) {
        html = h;
        web.getSettings().setJavaScriptEnabled(js);
        web.getSettings().setTextZoom(fixedLayout ? 100 : Ui.prefs(this).getInt("textZoom", 100));
        web.setBackgroundColor(Ui.readerNight(this) ? 0xFF121212 : (fixedLayout ? 0xFFE8EAED : Color.WHITE));
        web.loadUrl(WebHelper.BASE + "__doc.html");
    }

    // ------------------------------------------------------------------ editing

    private void enterEdit() {
        if (docx == null) return;
        editing = true;
        originalEditText = docx.editText();
        editor.setText(originalEditText);
        editor.setVisibility(View.VISIBLE);
        web.setVisibility(View.GONE);
        findBar.setVisibility(View.GONE);
        editor.requestFocus();
        Ui.toast(this, getString(R.string.edit_hint));
        invalidateOptionsMenu();
    }

    private void finishEdit(boolean apply) {
        if (!editing) return;
        editing = false;
        hideKeyboard(editor);
        editor.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        invalidateOptionsMenu();
        final String text = editor.getText().toString();
        if (!apply || text.equals(originalEditText)) return;
        showProgress(true);
        Ui.bg(this, () -> {
            boolean changed = docx.applyEdit(text);
            return changed ? docx.toHtml(name) : null;
        }, h -> {
            showProgress(false);
            if (h != null) {
                dirty = true;
                load(h);
                invalidateOptionsMenu();
            }
        }, e -> {
            showProgress(false);
            Ui.error(this, Ui.message(e), false);
        });
    }

    private void startEditFlow() {
        if (docx != null) {
            enterEdit();
            return;
        }
        if (legacyParas != null) {
            new AlertDialog.Builder(this)
                    .setMessage(R.string.doc_convert)
                    .setPositiveButton(R.string.convert, (d, w) -> {
                        try {
                            docx = DocxDocument.fromParagraphs(legacyParas);
                            provider = docx::resource;
                            kind = FileKind.DOCX;
                            converted = true;
                            String base = name;
                            int dot = base.lastIndexOf('.');
                            if (dot > 0) base = base.substring(0, dot);
                            name = base + ".docx";
                            setTitle(name);
                            dirty = true;
                            load(docx.toHtml(name));
                            enterEdit();
                        } catch (Exception e) {
                            Ui.error(this, Ui.message(e), false);
                        }
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }
    }

    // ------------------------------------------------------------------ saving

    @Override
    protected byte[] produce() throws Exception {
        if (docx == null) throw new IllegalStateException("Nothing to save");
        return docx.save();
    }

    @Override
    protected String saveMime() {
        return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    }

    @Override
    protected String suggestedName() {
        String n = name;
        if (!n.toLowerCase().endsWith(".docx")) {
            int dot = n.lastIndexOf('.');
            n = (dot > 0 ? n.substring(0, dot) : n) + ".docx";
        }
        return n;
    }

    @Override
    protected boolean canSaveInPlace() {
        return super.canSaveInPlace() && !converted && name.toLowerCase().endsWith(".docx");
    }

    @Override
    protected void onSaved() {
        converted = false;
    }

    private void doSave(boolean as) {
        if (editing) {
            // Apply pending text first, synchronously.
            String text = editor.getText().toString();
            editing = false;
            hideKeyboard(editor);
            editor.setVisibility(View.GONE);
            web.setVisibility(View.VISIBLE);
            if (!text.equals(originalEditText) && docx.applyEdit(text)) {
                dirty = true;
                load(docx.toHtml(name));
            }
            invalidateOptionsMenu();
        }
        if (as) saveAs(null);
        else save(null);
    }

    // ------------------------------------------------------------------ menu

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (editing) {
            menu.add(0, M_DONE, 0, R.string.done).setIcon(R.drawable.ic_check).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            menu.add(0, M_SAVE, 1, R.string.save).setIcon(R.drawable.ic_save).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            menu.add(0, M_CANCEL_EDIT, 2, R.string.cancel_edit).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
            return true;
        }
        if (docx != null || legacyParas != null)
            menu.add(0, M_EDIT, 0, R.string.edit).setIcon(R.drawable.ic_edit).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, M_FIND, 1, R.string.find).setIcon(R.drawable.ic_search).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        if (docx != null) {
            menu.add(0, M_SAVE, 2, R.string.save).setIcon(R.drawable.ic_save)
                    .setShowAsAction(dirty ? MenuItem.SHOW_AS_ACTION_IF_ROOM : MenuItem.SHOW_AS_ACTION_NEVER);
            menu.add(0, M_SAVE_AS, 3, R.string.save_as).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        }
        if (!fixedLayout) menu.add(0, M_TEXT, 4, R.string.text_size).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(0, M_NIGHT, 5, R.string.night_mode).setCheckable(true).setChecked(Ui.readerNight(this))
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        if (!editing) menu.add(0, M_PRINT, 6, R.string.print).setIcon(R.drawable.ic_print).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        if (uri != null) menu.add(0, M_SHARE, 7, R.string.share).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case M_EDIT:
                startEditFlow();
                return true;
            case M_DONE:
                finishEdit(true);
                return true;
            case M_CANCEL_EDIT:
                finishEdit(false);
                return true;
            case M_FIND:
                findBar.setVisibility(View.VISIBLE);
                findInput.requestFocus();
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(findInput, InputMethodManager.SHOW_IMPLICIT);
                return true;
            case M_SAVE:
                doSave(false);
                return true;
            case M_SAVE_AS:
                doSave(true);
                return true;
            case M_TEXT:
                textSizeDialog();
                return true;
            case M_NIGHT: {
                boolean n = !Ui.readerNight(this);
                Ui.setReaderNight(this, n);
                web.setBackgroundColor(n ? 0xFF121212 : (fixedLayout ? 0xFFE8EAED : Color.WHITE));
                if (js) web.evaluateJavascript("document.body.classList.toggle('night'," + n + ")", null);
                else if (kind == FileKind.HTML) recreateFromScratch();
                else web.reload();
                invalidateOptionsMenu();
                return true;
            }
            case M_PRINT:
                Printer.web(this, web, name);
                return true;
            case M_SHARE:
                share();
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void recreateFromScratch() {
        startLoad();
    }

    private void textSizeDialog() {
        final int[] zoom = {Ui.prefs(this).getInt("textZoom", 100)};
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 20);
        v.setPadding(p, p, p, 0);
        final TextView label = new TextView(this);
        label.setText(zoom[0] + "%");
        label.setGravity(Gravity.CENTER);
        label.setTextColor(getResources().getColor(R.color.text));
        SeekBar sb = new SeekBar(this);
        sb.setMax(30); // 50%..350% step 10
        sb.setProgress((zoom[0] - 50) / 10);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int prog, boolean user) {
                zoom[0] = 50 + prog * 10;
                label.setText(zoom[0] + "%");
                web.getSettings().setTextZoom(zoom[0]);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
        v.addView(label);
        v.addView(sb);
        new AlertDialog.Builder(this).setTitle(R.string.text_size).setView(v)
                .setPositiveButton(R.string.ok, (d, w) -> Ui.prefs(this).edit().putInt("textZoom", zoom[0]).apply())
                .setOnDismissListener(d -> Ui.prefs(this).edit().putInt("textZoom", zoom[0]).apply())
                .show();
    }

    @Override
    public void onBackPressed() {
        if (findBar.getVisibility() == View.VISIBLE) {
            web.clearMatches();
            findBar.setVisibility(View.GONE);
            return;
        }
        if (editing) {
            finishEdit(true);
            return;
        }
        super.onBackPressed();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.stopLoading();
            web.destroy();
        }
        super.onDestroy();
    }
}
