package net.topvl.minioffice;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;
import android.widget.Toast;

/** Small UI helpers shared by the activities. */
public final class Ui {
    private Ui() {
    }

    public interface Work<T> {
        T run() throws Exception;
    }

    public interface Done<T> {
        void done(T result);
    }

    public interface Fail {
        void fail(Throwable error);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Run work on a background thread and deliver the result on the UI thread. */
    public static <T> void bg(final Activity a, final Work<T> work, final Done<T> ok, final Fail err) {
        Thread t = new Thread(null, () -> {
            try {
                final T r = work.run();
                MAIN.post(() -> {
                    if (!a.isFinishing() && !a.isDestroyed()) ok.done(r);
                });
            } catch (final Throwable e) {
                MAIN.post(() -> {
                    if (!a.isFinishing() && !a.isDestroyed()) err.fail(e);
                });
            }
        }, "mo-bg", 16L * 1024 * 1024);
        t.start();
    }

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    public static boolean systemNight(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("minioffice", Context.MODE_PRIVATE);
    }

    /** Reading night mode: explicit user choice, defaulting to the system setting. */
    public static boolean readerNight(Context c) {
        return prefs(c).getBoolean("night", systemNight(c));
    }

    public static void setReaderNight(Context c, boolean v) {
        prefs(c).edit().putBoolean("night", v).apply();
    }

    public static TextView badge(Context c, FileKind k) {
        TextView t = new TextView(c);
        t.setText(k.label);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, k.label.length() > 3 ? 10 : 12);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(k.color);
        g.setCornerRadius(dp(c, 6));
        t.setBackground(g);
        return t;
    }

    public static GradientDrawable rounded(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    public static void toast(Context c, String s) {
        Toast.makeText(c, s, Toast.LENGTH_SHORT).show();
    }

    public static String message(Throwable e) {
        if (e instanceof OutOfMemoryError) return "Out of memory (file too large)";
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    public static void error(final Activity a, String msg, final boolean finish) {
        if (a.isFinishing()) return;
        new AlertDialog.Builder(a)
                .setTitle(R.string.error)
                .setMessage(msg)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    if (finish) a.finish();
                })
                .setOnCancelListener(d -> {
                    if (finish) a.finish();
                })
                .show();
    }
}
