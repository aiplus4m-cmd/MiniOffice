package net.topvl.minioffice.pdf;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Continuous vertical PDF view on top of {@link PdfRenderer}: fit-to-width pages, pinch zoom,
 * fling, double-tap zoom, sharp re-rendering of the visible area when zoomed, night mode.
 */
public class PdfView extends View {
    public interface Listener {
        void onPageChanged(int page, int count);

        void onError(Throwable e);

        void onReady(int count);
    }

    private final HandlerThread thread = new HandlerThread("pdf-render");
    private final Handler bg;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private PdfRenderer renderer;
    private ParcelFileDescriptor pfd;
    private int count;
    private float[] pw, ph; // page sizes in points
    private float[] top, hgt; // layout at zoom 1 (px)
    private float docH;
    private int layoutW;
    private final float gap;
    private float zoom = 1f, sx, sy;
    private static final float MAX_ZOOM = 6f;

    private final LruCache<Integer, Bitmap> base;
    private final Set<Integer> pending = new HashSet<>();
    private int baseGen = 0;

    private static final class Tile {
        int page;
        RectF doc; // in zoom-1 document coordinates
        Bitmap bmp;
    }

    private final List<Tile> tiles = new ArrayList<>();
    private int tileGen = 0;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint paper = new Paint();
    private final Paint shadow = new Paint();
    private boolean night;
    private final OverScroller scroller;
    private final GestureDetector gestures;
    private final ScaleGestureDetector scaler;
    private Listener listener;
    private int lastPage = -1;
    private int pendingGoto = -1;

    public PdfView(Context c) {
        super(c);
        thread.start();
        bg = new Handler(thread.getLooper());
        gap = 8 * c.getResources().getDisplayMetrics().density;
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024 / 4);
        base = new LruCache<Integer, Bitmap>(maxKb) {
            @Override
            protected int sizeOf(Integer key, Bitmap b) {
                return b.getByteCount() / 1024;
            }
        };
        scroller = new OverScroller(c);
        paper.setColor(Color.WHITE);
        shadow.setColor(0x33000000);
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                scroller.forceFinished(true);
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                scrollByPx(dx, dy);
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                scroller.fling((int) sx, (int) sy, (int) -vx, (int) -vy, 0, (int) maxSx(), 0, (int) maxSy());
                postInvalidateOnAnimation();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                float target = zoom > 1.2f ? 1f : 2.5f;
                zoomAround(target, e.getX(), e.getY());
                return true;
            }
        });
        scaler = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoomAround(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
        updatePaint();
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /** Open a document; takes ownership of the descriptor. */
    public void open(final ParcelFileDescriptor fd) {
        bg.post(() -> {
            try {
                PdfRenderer r = new PdfRenderer(fd);
                int n = r.getPageCount();
                final float[] w = new float[n], h = new float[n];
                for (int i = 0; i < n; i++) {
                    PdfRenderer.Page p = r.openPage(i);
                    w[i] = p.getWidth();
                    h[i] = p.getHeight();
                    p.close();
                }
                renderer = r;
                pfd = fd;
                ui.post(() -> {
                    pw = w;
                    ph = h;
                    count = n;
                    relayout();
                    if (pendingGoto >= 0) {
                        goToPage(pendingGoto);
                        pendingGoto = -1;
                    }
                    if (listener != null) listener.onReady(n);
                    invalidate();
                });
            } catch (final Throwable e) {
                try {
                    fd.close();
                } catch (Exception ignored) {
                }
                ui.post(() -> {
                    if (listener != null) listener.onError(e);
                });
            }
        });
    }

    public int getPageCount() {
        return count;
    }

    public int currentPage() {
        return pageAt((sy + getHeight() / 3f) / zoom);
    }

    public void setNight(boolean n) {
        night = n;
        updatePaint();
        invalidate();
    }

    private void updatePaint() {
        if (night) {
            ColorMatrix m = new ColorMatrix(new float[]{
                    -1, 0, 0, 0, 255,
                    0, -1, 0, 0, 255,
                    0, 0, -1, 0, 255,
                    0, 0, 0, 1, 0});
            paint.setColorFilter(new ColorMatrixColorFilter(m));
            paper.setColor(0xFF000000);
        } else {
            paint.setColorFilter(null);
            paper.setColor(Color.WHITE);
        }
    }

    public void goToPage(int page) {
        if (count == 0) {
            pendingGoto = page;
            return;
        }
        page = Math.max(0, Math.min(count - 1, page));
        sy = top[page] * zoom;
        clamp();
        afterMove();
    }

    // ------------------------------------------------------------------ layout & scrolling

    private void relayout() {
        if (count == 0 || getWidth() == 0) return;
        int page = layoutW > 0 ? currentPage() : 0;
        float frac = 0;
        if (layoutW > 0 && top != null && page < count) frac = ((sy / zoom) - top[page]) / Math.max(1, hgt[page]);
        layoutW = getWidth();
        top = new float[count];
        hgt = new float[count];
        float y = gap;
        for (int i = 0; i < count; i++) {
            top[i] = y;
            hgt[i] = layoutW * ph[i] / pw[i];
            y += hgt[i] + gap;
        }
        docH = y;
        base.evictAll();
        baseGen++;
        tiles.clear();
        tileGen++;
        sy = (top[page] + frac * hgt[page]) * zoom;
        clamp();
        afterMove();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w != layoutW) relayout();
    }

    private float maxSx() {
        return Math.max(0, layoutW * zoom - getWidth());
    }

    private float maxSy() {
        return Math.max(0, docH * zoom - getHeight());
    }

    private void clamp() {
        sx = Math.max(0, Math.min(sx, maxSx()));
        sy = Math.max(0, Math.min(sy, maxSy()));
    }

    private void scrollByPx(float dx, float dy) {
        sx += dx;
        sy += dy;
        clamp();
        afterMove();
    }

    private void zoomAround(float z, float fx, float fy) {
        z = Math.max(1f, Math.min(MAX_ZOOM, z));
        float docX = (fx + sx) / zoom, docY = (fy + sy) / zoom;
        zoom = z;
        sx = docX * zoom - fx;
        sy = docY * zoom - fy;
        clamp();
        afterMove();
    }

    private final Runnable detailJob = this::requestTiles;

    private void afterMove() {
        invalidate();
        removeCallbacks(detailJob);
        postDelayed(detailJob, 180);
        int p = currentPage();
        if (p != lastPage && count > 0) {
            lastPage = p;
            if (listener != null) listener.onPageChanged(p, count);
        }
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            sx = scroller.getCurrX();
            sy = scroller.getCurrY();
            clamp();
            afterMove();
            postInvalidateOnAnimation();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        boolean a = scaler.onTouchEvent(e);
        boolean b = scaler.isInProgress() || gestures.onTouchEvent(e);
        return a || b || super.onTouchEvent(e);
    }

    private int pageAt(float docY) {
        if (count == 0 || top == null) return 0;
        int lo = 0, hi = count - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (top[mid] <= docY) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }

    // ------------------------------------------------------------------ drawing

    private final RectF tmp = new RectF();

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(night ? 0xFF202124 : 0xFFE0E2E6);
        if (count == 0 || top == null) return;
        float y0 = sy / zoom, y1 = (sy + getHeight()) / zoom;
        int first = pageAt(y0);
        for (int i = first; i < count && top[i] <= y1; i++) {
            float l = -sx, t = top[i] * zoom - sy, r = layoutW * zoom - sx, b = (top[i] + hgt[i]) * zoom - sy;
            tmp.set(l + 2, t + 2, r + 2, b + 2);
            c.drawRect(tmp, shadow);
            tmp.set(l, t, r, b);
            c.drawRect(tmp, paper);
            Bitmap bm = base.get(i);
            if (bm != null && !bm.isRecycled()) c.drawBitmap(bm, null, tmp, paint);
            else requestBase(i);
            for (Tile tile : tiles) {
                if (tile.page != i || tile.bmp.isRecycled()) continue;
                tmp.set(tile.doc.left * zoom - sx, tile.doc.top * zoom - sy, tile.doc.right * zoom - sx, tile.doc.bottom * zoom - sy);
                c.drawBitmap(tile.bmp, null, tmp, paint);
            }
        }
        // Prefetch neighbours
        int last = pageAt(y1);
        if (last + 1 < count) requestBase(last + 1);
        if (first - 1 >= 0) requestBase(first - 1);
    }

    private void requestBase(final int page) {
        if (renderer == null || pending.contains(page) || base.get(page) != null) return;
        pending.add(page);
        final int gen = baseGen;
        final int w = layoutW;
        final float ratio = ph[page] / pw[page];
        bg.post(() -> {
            Bitmap b = null;
            try {
                if (gen == baseGen) {
                    int bw = Math.max(1, Math.min(w, 1600));
                    int bh = Math.max(1, (int) (bw * ratio));
                    b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                    b.eraseColor(Color.WHITE);
                    synchronized (this) {
                        if (renderer == null) return;
                        PdfRenderer.Page p = renderer.openPage(page);
                        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        p.close();
                    }
                }
            } catch (Throwable ignored) {
                b = null;
            }
            final Bitmap res = b;
            ui.post(() -> {
                pending.remove(page);
                if (res != null && gen == baseGen) {
                    base.put(page, res);
                    invalidate();
                }
            });
        });
    }

    /** Render sharp tiles for the visible part of each visible page at the current zoom. */
    private void requestTiles() {
        if (renderer == null || count == 0) return;
        final int gen = ++tileGen;
        if (zoom < 1.15f) {
            tiles.clear();
            invalidate();
            return;
        }
        final float z = zoom;
        final float vx0 = sx / z, vx1 = (sx + getWidth()) / z;
        final float vy0 = sy / z, vy1 = (sy + getHeight()) / z;
        final List<int[]> pages = new ArrayList<>();
        for (int i = pageAt(vy0); i < count && top[i] <= vy1; i++) pages.add(new int[]{i});
        final float[] topC = top.clone(), hC = hgt.clone();
        final int lw = layoutW;
        bg.post(() -> {
            final List<Tile> made = new ArrayList<>();
            for (int[] pi : pages) {
                if (gen != tileGen) break;
                int i = pi[0];
                RectF doc = new RectF(Math.max(0, vx0), Math.max(topC[i], vy0), Math.min(lw, vx1), Math.min(topC[i] + hC[i], vy1));
                if (doc.width() <= 1 || doc.height() <= 1) continue;
                int bw = (int) Math.ceil(doc.width() * z), bh = (int) Math.ceil(doc.height() * z);
                if (bw <= 0 || bh <= 0 || (long) bw * bh > 12_000_000L) continue;
                try {
                    Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                    b.eraseColor(Color.WHITE);
                    float pageScale = lw * z / pw[i];
                    Matrix m = new Matrix();
                    m.postScale(pageScale, pageScale);
                    m.postTranslate(-(doc.left * z), -((doc.top - topC[i]) * z));
                    synchronized (this) {
                        if (renderer == null) return;
                        PdfRenderer.Page p = renderer.openPage(i);
                        p.render(b, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        p.close();
                    }
                    Tile t = new Tile();
                    t.page = i;
                    t.doc = doc;
                    t.bmp = b;
                    made.add(t);
                } catch (Throwable ignored) {
                }
            }
            ui.post(() -> {
                if (gen != tileGen) return;
                tiles.clear();
                tiles.addAll(made);
                invalidate();
            });
        });
    }

    public void release() {
        removeCallbacks(detailJob);
        bg.post(() -> {
            synchronized (this) {
                try {
                    if (renderer != null) renderer.close();
                } catch (Exception ignored) {
                }
                renderer = null;
                try {
                    if (pfd != null) pfd.close();
                } catch (Exception ignored) {
                }
            }
            thread.quitSafely();
        });
    }
}
