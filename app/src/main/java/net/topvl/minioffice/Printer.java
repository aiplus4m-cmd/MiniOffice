package net.topvl.minioffice;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.webkit.WebView;

import net.topvl.minioffice.core.Util;
import net.topvl.minioffice.sheet.Model.Cell;
import net.topvl.minioffice.sheet.Model.CellStyle;
import net.topvl.minioffice.sheet.Model.Sheet;
import net.topvl.minioffice.sheet.Model.Workbook;

import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Printing through the Android print framework (any installed printer, or "Save as PDF"). */
public final class Printer {
    /** Keeps an off-screen WebView alive until its print job has been laid out. */
    private static WebView pending;

    private Printer() {
    }

    private static String jobName(Activity a, String name) {
        String n = name == null || name.isEmpty() ? a.getString(R.string.app_name) : name;
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    private static void start(Activity a, String name, PrintDocumentAdapter adapter) {
        PrintManager pm = (PrintManager) a.getSystemService(Context.PRINT_SERVICE);
        if (pm == null) {
            Ui.toast(a, a.getString(R.string.print_unavailable));
            return;
        }
        try {
            pm.print(jobName(a, name), adapter, new PrintAttributes.Builder().build());
        } catch (Exception e) {
            Ui.toast(a, Ui.message(e));
        }
    }

    /** Print what a WebView shows. */
    public static void web(Activity a, WebView w, String name) {
        start(a, name, w.createPrintDocumentAdapter(jobName(a, name)));
    }

    /** Lay out generated HTML in an off-screen WebView, then print it. */
    public static void html(final Activity a, final String html, final String name) {
        final byte[] page = html.getBytes(StandardCharsets.UTF_8);
        final WebView[] holder = new WebView[1];
        final boolean[] started = {false};
        holder[0] = WebHelper.create(a, path -> "__print.html".equals(path) ? page : null, false, url -> {
            WebView w = holder[0];
            if (w == null || started[0]) return;
            started[0] = true;
            start(a, name, w.createPrintDocumentAdapter(jobName(a, name)));
        });
        pending = holder[0];
        holder[0].loadUrl(WebHelper.BASE + "__print.html");
    }

    /** Print a PDF file as it is: its pages go to the printer unchanged. */
    public static void pdf(final Activity a, final Uri source, String name) {
        final String job = jobName(a, name);
        start(a, name, new PrintDocumentAdapter() {
            @Override
            public void onLayout(PrintAttributes oldAttr, PrintAttributes newAttr, CancellationSignal cancel,
                                 LayoutResultCallback cb, Bundle extras) {
                if (cancel.isCanceled()) {
                    cb.onLayoutCancelled();
                    return;
                }
                PrintDocumentInfo info = new PrintDocumentInfo.Builder(job + ".pdf")
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                        .build();
                cb.onLayoutFinished(info, !newAttr.equals(oldAttr));
            }

            @Override
            public void onWrite(PageRange[] pages, ParcelFileDescriptor dest, CancellationSignal cancel,
                                WriteResultCallback cb) {
                try (InputStream in = a.getContentResolver().openInputStream(source);
                     OutputStream out = new FileOutputStream(dest.getFileDescriptor())) {
                    if (in == null) throw new java.io.FileNotFoundException(String.valueOf(source));
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancel.isCanceled()) {
                            cb.onWriteCancelled();
                            return;
                        }
                        out.write(buf, 0, n);
                    }
                    cb.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES});
                } catch (Exception e) {
                    cb.onWriteFailed(Ui.message(e));
                }
            }
        });
    }

    /** HTML for printing a workbook: every non-empty sheet as a table, each sheet on new pages. */
    public static String sheetHtml(Workbook wb, String title, int onlySheet) {
        StringBuilder sb = new StringBuilder(64 * 1024);
        sb.append(Util.htmlHead(title,
                "body{padding:0;font-size:10pt}"
                        + "h2{font-size:12pt;margin:0 0 6px 0}"
                        + "table{border-collapse:collapse;margin:0 0 12px 0}"
                        + "td,th{border:1px solid #999;padding:2px 5px;white-space:nowrap;font-size:9pt}"
                        + "th{background:#eee;color:#555;font-weight:normal}"
                        + "td.n{text-align:right}td.c{text-align:center}"
                        + ".pb{page-break-before:always;break-before:page}"));
        sb.append("<body>");
        boolean first = true;
        for (int i = 0; i < wb.sheets.size(); i++) {
            if (onlySheet >= 0 && i != onlySheet) continue;
            Sheet s = wb.sheets.get(i);
            // Used range: only rows/columns that hold something.
            int maxR = -1, maxC = -1;
            for (int r = 0; r <= s.maxRow; r++)
                for (int c = 0; c <= s.maxCol; c++) {
                    Cell cell = s.get(r, c);
                    if (cell != null && cell.value != null && !wb.display(cell).isEmpty()) {
                        if (r > maxR) maxR = r;
                        if (c > maxC) maxC = c;
                    }
                }
            if (maxR < 0) continue;
            sb.append("<div").append(first ? "" : " class=\"pb\"").append(">");
            first = false;
            if (wb.sheets.size() > 1) sb.append("<h2>").append(Util.esc(s.name)).append("</h2>");
            sb.append("<table><tr><th></th>");
            for (int c = 0; c <= maxC; c++) sb.append("<th>").append(net.topvl.minioffice.sheet.Model.colName(c)).append("</th>");
            sb.append("</tr>");
            for (int r = 0; r <= maxR; r++) {
                sb.append("<tr><th>").append(r + 1).append("</th>");
                for (int c = 0; c <= maxC; c++) {
                    Cell cell = s.get(r, c);
                    if (cell == null || cell.value == null) {
                        sb.append("<td></td>");
                        continue;
                    }
                    CellStyle st = wb.style(cell.style);
                    String align = st.hAlign;
                    String cls = "center".equals(align) ? "c" : "right".equals(align) ? "n"
                            : "left".equals(align) ? null : cell.value instanceof Double ? "n" : null;
                    sb.append("<td");
                    if (cls != null) sb.append(" class=\"").append(cls).append('"');
                    StringBuilder css = new StringBuilder();
                    if (st.bold) css.append("font-weight:bold;");
                    if (st.italic) css.append("font-style:italic;");
                    if (st.underline) css.append("text-decoration:underline;");
                    if (st.fontColor != 0) css.append("color:").append(hex(st.fontColor)).append(';');
                    if (st.fill != 0) css.append("background:").append(hex(st.fill)).append(';');
                    if (st.wrap) css.append("white-space:normal;");
                    if (css.length() > 0) sb.append(" style=\"").append(css).append('"');
                    sb.append('>').append(Util.esc(wb.display(cell))).append("</td>");
                }
                sb.append("</tr>");
            }
            sb.append("</table></div>");
        }
        if (first) sb.append("<p></p>");
        sb.append("</body></html>");
        return sb.toString();
    }

    private static String hex(int argb) {
        return String.format("#%06X", argb & 0xFFFFFF);
    }
}
