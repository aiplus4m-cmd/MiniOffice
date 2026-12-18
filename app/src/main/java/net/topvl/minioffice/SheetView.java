package net.topvl.minioffice;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;

import net.topvl.minioffice.sheet.Model;
import net.topvl.minioffice.sheet.Model.Cell;
import net.topvl.minioffice.sheet.Model.CellStyle;
import net.topvl.minioffice.sheet.Model.ErrVal;
import net.topvl.minioffice.sheet.Model.Sheet;
import net.topvl.minioffice.sheet.Model.Workbook;

/** Canvas-drawn spreadsheet grid with headers, selection, scrolling and pinch zoom. */
public class SheetView extends View {
    public interface Listener {
        void onCellTap(int row, int col);

        void onCellDoubleTap(int row, int col);
    }

    private Workbook wb;
    private Sheet sheet;
    private Listener listener;
    private int selR, selC;
    private float scale = 1f;
    private float sx, sy;
    private final float density;
    private final float baseRowH, baseHeaderW, baseHeaderH, charW;
    private float[] colStart = new float[1];
    private int cols, rows;

    private final Paint grid = new Paint();
    private final Paint headerBg = new Paint();
    private final Paint headerText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint();
    private final Paint sel = new Paint();
    private final Paint selFill = new Paint();
    private final Paint headerSel = new Paint();
    private final int bgColor, textColor, gridColor, headerColor, headerTextColor;
    private final boolean night;
    private final OverScroller scroller;
    private final GestureDetector gestures;
    private final ScaleGestureDetector scaler;

    public SheetView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        baseRowH = 26 * density;
        baseHeaderW = 44 * density;
        baseHeaderH = 24 * density;
        charW = 7.2f * density;
        night = Ui.systemNight(c);
        bgColor = night ? 0xFF1E1F22 : 0xFFFFFFFF;
        textColor = night ? 0xFFE8EAED : 0xFF202124;
        gridColor = night ? 0xFF3C4043 : 0xFFE1E3E6;
        headerColor = night ? 0xFF2D2E31 : 0xFFF1F3F4;
        headerTextColor = night ? 0xFFB0B4BA : 0xFF5F6368;
        grid.setColor(gridColor);
        grid.setStrokeWidth(1);
        headerBg.setColor(headerColor);
        headerText.setColor(headerTextColor);
        headerText.setTextAlign(Paint.Align.CENTER);
        text.setColor(textColor);
        sel.setColor(0xFF1F6FB5);
        sel.setStyle(Paint.Style.STROKE);
        sel.setStrokeWidth(2 * density);
        selFill.setColor(0x221F6FB5);
        headerSel.setColor(night ? 0xFF35537A : 0xFFD2E3FC);
        scroller = new OverScroller(c);
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                scroller.forceFinished(true);
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                sx += dx;
                sy += dy;
                clamp();
                invalidate();
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                scroller.fling((int) sx, (int) sy, (int) -vx, (int) -vy, 0, (int) maxSx(), 0, (int) maxSy());
                postInvalidateOnAnimation();
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                int[] rc = hit(e.getX(), e.getY());
                if (rc != null && listener != null) listener.onCellTap(rc[0], rc[1]);
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                int[] rc = hit(e.getX(), e.getY());
                if (rc != null && listener != null) listener.onCellDoubleTap(rc[0], rc[1]);
                return true;
            }
        });
        scaler = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float ns = Math.max(0.4f, Math.min(3f, scale * d.getScaleFactor()));
                float fx = d.getFocusX() - hw(), fy = d.getFocusY() - hh();
                float cx = (fx + sx) / scale, cy = (fy + sy) / scale;
                scale = ns;
                sx = cx * scale - fx;
                sy = cy * scale - fy;
                clamp();
                invalidate();
                return true;
            }
        });
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setSheet(Workbook wb, Sheet s) {
        this.wb = wb;
        this.sheet = s;
        sx = sy = 0;
        selR = selC = 0;
        refreshLayout();
    }

    /** Recompute column positions (after edits that extend the used range). */
    public void refreshLayout() {
        if (sheet == null) return;
        cols = Math.min(Model.MAX_COL + 1, Math.max(sheet.maxCol + 12, 26));
        rows = Math.min(Model.MAX_ROW + 1, Math.max(sheet.maxRow + 60, 120));
        colStart = new float[cols + 1];
        for (int c = 0; c < cols; c++) colStart[c + 1] = colStart[c] + colWidthPx(c);
        clamp();
        invalidate();
    }

    private float colWidthPx(int c) {
        float w = sheet.colWidth(c);
        if (w <= 0) return 0;
        return Math.max(12 * density, w * charW + 5 * density);
    }

    public void select(int r, int c) {
        selR = Math.max(0, r);
        selC = Math.max(0, c);
        if (selR >= rows - 20 || selC >= cols - 4) {
            rows = Math.min(Model.MAX_ROW + 1, Math.max(rows, selR + 60));
            if (selC >= cols - 4) {
                sheet.maxCol = Math.max(sheet.maxCol, -1);
                int old = cols;
                cols = Math.min(Model.MAX_COL + 1, selC + 12);
                if (cols > old) {
                    float[] n = new float[cols + 1];
                    System.arraycopy(colStart, 0, n, 0, old + 1);
                    for (int i = old; i < cols; i++) n[i + 1] = n[i] + colWidthPx(i);
                    colStart = n;
                }
            }
        }
        ensureVisible(selR, selC);
        invalidate();
    }

    public int selRow() {
        return selR;
    }

    public int selCol() {
        return selC;
    }

    private float hw() {
        return baseHeaderW * Math.min(1.4f, Math.max(0.8f, scale));
    }

    private float hh() {
        return baseHeaderH * Math.min(1.4f, Math.max(0.8f, scale));
    }

    private float rowH() {
        return baseRowH * scale;
    }

    private float maxSx() {
        return Math.max(0, colStart[cols] * scale - (getWidth() - hw()));
    }

    private float maxSy() {
        return Math.max(0, rows * rowH() - (getHeight() - hh()));
    }

    private void clamp() {
        sx = Math.max(0, Math.min(sx, maxSx()));
        sy = Math.max(0, Math.min(sy, maxSy()));
    }

    private void ensureVisible(int r, int c) {
        float x0 = colStart[Math.min(c, cols)] * scale, x1 = colStart[Math.min(c + 1, cols)] * scale;
        float y0 = r * rowH(), y1 = y0 + rowH();
        float vw = getWidth() - hw(), vh = getHeight() - hh();
        if (x0 < sx) sx = x0;
        else if (x1 > sx + vw) sx = x1 - vw;
        if (y0 < sy) sy = y0;
        else if (y1 > sy + vh) sy = y1 - vh;
        clamp();
    }

    private int colAt(float x) {
        int lo = 0, hi = cols - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (colStart[mid] <= x) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }

    private int[] hit(float x, float y) {
        if (x < hw() || y < hh()) return null;
        float dx = (x - hw() + sx) / scale, dy = (y - hh() + sy) / scale;
        int r = (int) (dy / baseRowH);
        int c = colAt(dx);
        if (r >= rows || c >= cols) return null;
        return new int[]{r, c};
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            sx = scroller.getCurrX();
            sy = scroller.getCurrY();
            clamp();
            postInvalidateOnAnimation();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        boolean a = scaler.onTouchEvent(e);
        boolean b = scaler.isInProgress() || gestures.onTouchEvent(e);
        return a || b || super.onTouchEvent(e);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        clamp();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(bgColor);
        if (sheet == null) return;
        final float hw = hw(), hh = hh(), rh = rowH();
        final int W = getWidth(), H = getHeight();
        float fontPx = 13 * density * scale;
        text.setTextSize(fontPx);
        headerText.setTextSize(11 * density * Math.min(1.4f, Math.max(0.8f, scale)));
        int r0 = (int) (sy / rh), r1 = Math.min(rows - 1, (int) ((sy + H - hh) / rh) + 1);
        int c0 = colAt(sx / scale), c1 = Math.min(cols - 1, colAt((sx + W - hw) / scale));
        float pad = 4 * density * scale;
        Paint.FontMetrics fm = text.getFontMetrics();

        canvas.save();
        canvas.clipRect(hw, hh, W, H);
        // Cells
        for (int r = r0; r <= r1; r++) {
            float y = hh + r * rh - sy;
            for (int c = c0; c <= c1; c++) {
                float x = hw + colStart[c] * scale - sx;
                float w = (colStart[c + 1] - colStart[c]) * scale;
                if (w <= 0) continue;
                Cell cell = sheet.get(r, c);
                if (cell == null) continue;
                CellStyle st = wb.style(cell.style);
                if (st.fill != 0) {
                    fill.setColor(night ? blend(st.fill) : st.fill);
                    canvas.drawRect(x, y, x + w, y + rh, fill);
                }
            }
        }
        // Grid lines
        for (int r = r0; r <= r1 + 1; r++) {
            float y = hh + r * rh - sy;
            canvas.drawLine(hw, y, W, y, grid);
        }
        for (int c = c0; c <= c1 + 1 && c <= cols; c++) {
            float x = hw + colStart[c] * scale - sx;
            canvas.drawLine(x, hh, x, H, grid);
        }
        // Text
        for (int r = r0; r <= r1; r++) {
            float y = hh + r * rh - sy;
            float baseline = y + (rh - (fm.descent - fm.ascent)) / 2 - fm.ascent;
            for (int c = c0; c <= c1; c++) {
                Cell cell = sheet.get(r, c);
                if (cell == null || cell.value == null) continue;
                String s = wb.display(cell);
                if (s.isEmpty()) continue;
                float x = hw + colStart[c] * scale - sx;
                float w = (colStart[c + 1] - colStart[c]) * scale;
                if (w <= 0) continue;
                CellStyle st = wb.style(cell.style);
                text.setFakeBoldText(st.bold);
                text.setTextSkewX(st.italic ? -0.2f : 0);
                text.setUnderlineText(st.underline);
                int color = cell.value instanceof ErrVal ? 0xFFD93025 : st.fontColor != 0 ? st.fontColor : textColor;
                if (night && st.fontColor != 0 && isDark(st.fontColor)) color = textColor;
                text.setColor(color);
                boolean number = cell.value instanceof Double;
                String align = st.hAlign;
                float tw = text.measureText(s);
                float avail = w;
                // Let left-aligned text overflow into empty neighbours.
                if (!number && (align == null || align.equals("left") || align.equals("general")) && tw + pad * 2 > w) {
                    int n = c + 1;
                    while (n < cols && avail < tw + pad * 2 && n <= c + 12) {
                        Cell nb = sheet.get(r, n);
                        if (nb != null && nb.value != null && !"".equals(nb.value)) break;
                        avail += (colStart[n + 1] - colStart[n]) * scale;
                        n++;
                    }
                }
                float tx;
                if ("center".equals(align) || (align == null && (cell.value instanceof Boolean || cell.value instanceof ErrVal)))
                    tx = x + (w - tw) / 2;
                else if ("right".equals(align) || (align == null || "general".equals(align)) && number)
                    tx = x + w - pad - tw;
                else tx = x + pad;
                canvas.save();
                canvas.clipRect(x, y, x + Math.max(w, avail), y + rh);
                if (number && tw + pad * 2 > w) {
                    // Numbers that do not fit show as ### like spreadsheets do.
                    String hashes = "###";
                    canvas.drawText(hashes, x + pad, baseline, text);
                } else canvas.drawText(s, tx, baseline, text);
                canvas.restore();
            }
        }
        // Selection
        if (selR >= r0 - 1 && selR <= r1 + 1) {
            float x = hw + colStart[Math.min(selC, cols)] * scale - sx;
            float w = (colStart[Math.min(selC + 1, cols)] - colStart[Math.min(selC, cols)]) * scale;
            float y = hh + selR * rh - sy;
            canvas.drawRect(x, y, x + w, y + rh, selFill);
            canvas.drawRect(x, y, x + w, y + rh, sel);
        }
        canvas.restore();

        text.setFakeBoldText(false);
        text.setTextSkewX(0);
        text.setUnderlineText(false);
        // Column headers
        canvas.drawRect(hw, 0, W, hh, headerBg);
        Paint.FontMetrics hfm = headerText.getFontMetrics();
        float hBase = (hh - (hfm.descent - hfm.ascent)) / 2 - hfm.ascent;
        canvas.save();
        canvas.clipRect(hw, 0, W, hh);
        for (int c = c0; c <= c1; c++) {
            float x = hw + colStart[c] * scale - sx;
            float w = (colStart[c + 1] - colStart[c]) * scale;
            if (c == selC) canvas.drawRect(x, 0, x + w, hh, headerSel);
            canvas.drawLine(x, 0, x, hh, grid);
            if (w > 8) canvas.drawText(Model.colName(c), x + w / 2, hBase, headerText);
        }
        canvas.restore();
        // Row headers
        canvas.drawRect(0, hh, hw, H, headerBg);
        canvas.save();
        canvas.clipRect(0, hh, hw, H);
        for (int r = r0; r <= r1; r++) {
            float y = hh + r * rh - sy;
            if (r == selR) canvas.drawRect(0, y, hw, y + rh, headerSel);
            canvas.drawLine(0, y, hw, y, grid);
            float b = y + (rh - (hfm.descent - hfm.ascent)) / 2 - hfm.ascent;
            canvas.drawText(String.valueOf(r + 1), hw / 2, b, headerText);
        }
        canvas.restore();
        // Corner
        canvas.drawRect(0, 0, hw, hh, headerBg);
        canvas.drawLine(hw, 0, hw, H, grid);
        canvas.drawLine(0, hh, W, hh, grid);
    }

    private static boolean isDark(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return r * 0.299 + g * 0.587 + b * 0.114 < 90;
    }

    private static int blend(int c) {
        // Darken fills for night mode.
        int r = ((c >> 16) & 255) / 3, g = ((c >> 8) & 255) / 3, b = (c & 255) / 3;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    @SuppressWarnings("unused")
    private static Typeface bold() {
        return Typeface.DEFAULT_BOLD;
    }
}
