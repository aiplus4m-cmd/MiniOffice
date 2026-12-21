package net.topvl.minioffice;

import android.app.AlertDialog;
import android.graphics.Typeface;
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
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import net.topvl.minioffice.core.Util;
import net.topvl.minioffice.sheet.CsvIO;
import net.topvl.minioffice.sheet.Formula;
import net.topvl.minioffice.sheet.Model;
import net.topvl.minioffice.sheet.Model.Cell;
import net.topvl.minioffice.sheet.Model.Sheet;
import net.topvl.minioffice.sheet.Model.Workbook;
import net.topvl.minioffice.sheet.XlsReader;
import net.topvl.minioffice.sheet.XlsxIO;

/** Spreadsheet viewer/editor: formula bar, grid, sheet tabs. */
public class SheetActivity extends BaseDocActivity implements SheetView.Listener {
    private static final int M_SAVE = 1, M_SAVE_XLSX = 2, M_CSV = 3, M_CLEAR = 4, M_GOTO = 5, M_FX = 6, M_SHARE = 7, M_PRINT = 8, M_PRINT_ALL = 9;
    private Workbook wb;
    private Sheet sheet;
    private SheetView grid;
    private TextView cellRef;
    private EditText input;
    private LinearLayout tabs;
    private int editR = -1, editC = -1;
    private boolean exportCsv;
    private char csvDelim = ',';

    @Override
    protected void onCreateContent(FrameLayout frame) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(getResources().getColor(R.color.card));
        bar.setElevation(Ui.dp(this, 2));
        int p = Ui.dp(this, 6);
        bar.setPadding(p, 0, 0, 0);
        cellRef = new TextView(this);
        cellRef.setTypeface(Typeface.DEFAULT_BOLD);
        cellRef.setTextColor(getResources().getColor(R.color.brand_blue));
        cellRef.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        cellRef.setMinWidth(Ui.dp(this, 52));
        cellRef.setGravity(Gravity.CENTER);
        cellRef.setOnClickListener(v -> goToCell());
        bar.addView(cellRef);
        TextView fx = new TextView(this);
        fx.setText("fx");
        fx.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC));
        fx.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        fx.setTextColor(getResources().getColor(R.color.brand_orange));
        fx.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        fx.setOnClickListener(v -> functionDialog());
        bar.addView(fx);
        input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.formula_hint);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_DONE || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                commit(true);
                return true;
            }
            return false;
        });
        input.setOnFocusChangeListener((v, has) -> {
            if (has && editR < 0) {
                editR = grid.selRow();
                editC = grid.selCol();
            }
        });
        bar.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageButton ok = new ImageButton(this);
        ok.setImageResource(R.drawable.ic_check);
        ok.setColorFilter(getResources().getColor(R.color.brand_blue));
        ok.setBackground(null);
        ok.setContentDescription(getString(R.string.done));
        ok.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        ok.setOnClickListener(v -> commit(true));
        bar.addView(ok);
        col.addView(bar);

        grid = new SheetView(this);
        grid.setListener(this);
        col.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setBackgroundColor(getResources().getColor(R.color.card));
        hs.setHorizontalScrollBarEnabled(false);
        tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(tabs);
        col.addView(hs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 42)));
        frame.addView(col);
        input.setEnabled(false);
    }

    @Override
    protected Object parse(byte[] data) throws Exception {
        String base = name;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        if (kind == FileKind.CSV || (!net.topvl.minioffice.core.ZipPkg.isZip(data) && !net.topvl.minioffice.core.Cfb.isCfb(data))) {
            kind = FileKind.CSV;
            String t = Util.decodeText(data);
            csvDelim = Util.ext(name).equals("tsv") ? '\t' : CsvIO.detect(t);
            return CsvIO.read(data, base.length() > 31 ? base.substring(0, 31) : base, csvDelim);
        }
        if (net.topvl.minioffice.core.Cfb.isCfb(data)) {
            kind = FileKind.XLS;
            return XlsReader.read(data);
        }
        kind = FileKind.XLSX;
        return XlsxIO.read(data);
    }

    @Override
    protected void show(Object parsed) {
        wb = (Workbook) parsed;
        showSheet(0);
        if (kind == FileKind.XLS) Ui.toast(this, getString(R.string.xls_readonly));
        invalidateOptionsMenu();
    }

    @Override
    protected void onNewDocument() {
        wb = XlsxIO.blank(getString(R.string.sheet_name) + "1");
        kind = FileKind.XLSX;
        showSheet(0);
        invalidateOptionsMenu();
    }

    private void showSheet(int i) {
        sheet = wb.sheets.get(i);
        grid.setSheet(wb, sheet);
        input.setEnabled(true);
        buildTabs(i);
        updateBar();
    }

    private void buildTabs(int active) {
        tabs.removeAllViews();
        for (int i = 0; i < wb.sheets.size(); i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setText(wb.sheets.get(i).name);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            int p = Ui.dp(this, 16);
            t.setPadding(p, 0, p, 0);
            if (i == active) {
                t.setTypeface(Typeface.DEFAULT_BOLD);
                t.setTextColor(getResources().getColor(R.color.brand_blue));
                t.setBackground(Ui.rounded(0x221F6FB5, 0));
            } else t.setTextColor(getResources().getColor(R.color.text2));
            t.setOnClickListener(v -> {
                commit(false);
                showSheet(idx);
            });
            tabs.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        if (kind != FileKind.CSV) {
            TextView add = new TextView(this);
            add.setText("+");
            add.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            add.setGravity(Gravity.CENTER);
            add.setTextColor(getResources().getColor(R.color.brand_blue));
            add.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
            add.setContentDescription(getString(R.string.add_sheet));
            add.setOnClickListener(v -> {
                commit(false);
                wb.addSheet(getString(R.string.sheet_name) + (wb.sheets.size() + 1));
                dirty = true;
                showSheet(wb.sheets.size() - 1);
                invalidateOptionsMenu();
            });
            tabs.addView(add, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    private void updateBar() {
        int r = grid.selRow(), c = grid.selCol();
        cellRef.setText(Model.ref(r, c));
        Cell cell = sheet.get(r, c);
        input.setText(cell == null || cell.input == null ? "" : cell.input);
        editR = -1;
        editC = -1;
    }

    /** Write the formula bar into the cell being edited. */
    private void commit(boolean moveDown) {
        if (wb == null) return;
        int r = editR >= 0 ? editR : grid.selRow(), c = editR >= 0 ? editC : grid.selCol();
        String text = input.getText().toString();
        Cell cell = sheet.get(r, c);
        String old = cell == null || cell.input == null ? "" : cell.input;
        if (!text.equals(old)) {
            if (text.startsWith("=") && text.length() > 1) {
                String err = Formula.check(text.substring(1));
                if (err != null) {
                    Ui.toast(this, getString(R.string.formula_error, err));
                    return;
                }
            }
            wb.setInput(sheet, r, c, text);
            dirty = true;
            grid.refreshLayout();
            invalidateOptionsMenu();
        }
        editR = -1;
        editC = -1;
        if (moveDown) grid.select(r + 1, c);
        else grid.select(r, c);
        updateBar();
        input.clearFocus();
        if (moveDown) {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
    }

    @Override
    public void onCellTap(int row, int col) {
        String t = input.getText().toString();
        if (input.hasFocus() && t.startsWith("=") && editR >= 0 && !(row == editR && col == editC)) {
            // Formula mode: tapping a cell inserts its reference.
            int s = Math.max(0, input.getSelectionStart()), e = Math.max(0, input.getSelectionEnd());
            String ref = Model.ref(row, col);
            input.getText().replace(Math.min(s, e), Math.max(s, e), ref);
            return;
        }
        if (input.hasFocus()) commit(false);
        grid.select(row, col);
        updateBar();
    }

    @Override
    public void onCellDoubleTap(int row, int col) {
        grid.select(row, col);
        updateBar();
        input.requestFocus();
        input.setSelection(input.getText().length());
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
    }

    private void functionDialog() {
        final String[] fns = Formula.FUNCTIONS.clone();
        java.util.Arrays.sort(fns);
        new AlertDialog.Builder(this).setTitle(R.string.insert_function)
                .setItems(fns, (d, w) -> {
                    if (editR < 0) {
                        editR = grid.selRow();
                        editC = grid.selCol();
                    }
                    String t = input.getText().toString();
                    if (!t.startsWith("=")) {
                        input.setText("=");
                    }
                    int s = Math.max(1, input.getSelectionStart());
                    if (s > input.getText().length()) s = input.getText().length();
                    input.getText().insert(s, fns[w] + "(");
                    input.requestFocus();
                    input.setSelection(Math.min(input.getText().length(), s + fns[w].length() + 1));
                    InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void goToCell() {
        final EditText e = new EditText(this);
        e.setHint(R.string.cell_hint);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        FrameLayout f = new FrameLayout(this);
        int p = Ui.dp(this, 20);
        f.setPadding(p, p / 2, p, 0);
        f.addView(e);
        new AlertDialog.Builder(this).setTitle(R.string.go_to_cell).setView(f)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    int[] rc = Model.parseRef(e.getText().toString().trim());
                    if (rc != null) {
                        commit(false);
                        grid.select(rc[0], rc[1]);
                        updateBar();
                    }
                }).setNegativeButton(R.string.cancel, null).show();
    }

    // ------------------------------------------------------------------ saving

    @Override
    protected byte[] produce() throws Exception {
        if (exportCsv || kind == FileKind.CSV) return CsvIO.write(wb, sheet, exportCsv ? ',' : csvDelim);
        return XlsxIO.write(wb);
    }

    @Override
    protected String saveMime() {
        if (exportCsv || kind == FileKind.CSV) return "text/csv";
        return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    }

    @Override
    protected String suggestedName() {
        String base = name;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        if (exportCsv) return base + ".csv";
        if (kind == FileKind.CSV) return name;
        return base + ".xlsx";
    }

    @Override
    protected boolean canSaveInPlace() {
        return super.canSaveInPlace() && !exportCsv && (kind == FileKind.CSV || Util.ext(name).startsWith("xlsx") || Util.ext(name).equals("xlsm"));
    }

    @Override
    protected void onSaved() {
        exportCsv = false;
        if (kind == FileKind.XLS || Util.ext(name).equals("xlsx")) {
            if (kind == FileKind.XLS) kind = FileKind.XLSX;
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (wb == null) return true;
        menu.add(0, M_SAVE, 0, R.string.save).setIcon(R.drawable.ic_save)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        menu.add(0, M_FX, 1, R.string.insert_function).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(0, M_GOTO, 2, R.string.go_to_cell).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(0, M_CLEAR, 3, R.string.clear_cell).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(0, M_SAVE_XLSX, 4, R.string.save_xlsx).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(0, M_CSV, 5, R.string.export_csv).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(0, M_PRINT, 6, R.string.print_sheet).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        if (wb != null && wb.sheets.size() > 1)
            menu.add(0, M_PRINT_ALL, 7, R.string.print_all_sheets).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        if (uri != null) menu.add(0, M_SHARE, 8, R.string.share).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case M_SAVE:
                commit(false);
                exportCsv = false;
                save(null);
                return true;
            case M_SAVE_XLSX:
                commit(false);
                exportCsv = false;
                if (kind == FileKind.CSV) {
                    kind = FileKind.XLSX;
                    saveAs(null);
                } else saveAs(null);
                return true;
            case M_CSV:
                commit(false);
                Ui.toast(this, getString(R.string.csv_note));
                exportCsv = true;
                saveAs(null);
                return true;
            case M_CLEAR:
                input.setText("");
                editR = grid.selRow();
                editC = grid.selCol();
                commit(false);
                return true;
            case M_GOTO:
                goToCell();
                return true;
            case M_FX:
                functionDialog();
                return true;
            case M_PRINT:
            case M_PRINT_ALL:
                if (wb != null) {
                    Printer.html(this, Printer.sheetHtml(wb, name, item.getItemId() == M_PRINT ? wb.sheets.indexOf(sheet) : -1), name);
                }
                return true;
            case M_SHARE:
                share();
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onBackPressed() {
        if (input.hasFocus()) {
            input.clearFocus();
            updateBar();
            return;
        }
        super.onBackPressed();
    }

    @SuppressWarnings("unused")
    private void hide(View v) {
    }
}
