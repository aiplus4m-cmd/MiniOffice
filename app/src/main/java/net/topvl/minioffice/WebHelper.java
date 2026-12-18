package net.topvl.minioffice;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import net.topvl.minioffice.core.Util;

import java.io.ByteArrayInputStream;
import java.util.HashMap;

/** WebView setup with an in-memory resource provider served at https://res.local/. */
public final class WebHelper {
    public static final String HOST = "res.local";
    public static final String BASE = "https://" + HOST + "/";

    public interface Provider {
        /** Bytes for a package path, or null. */
        byte[] get(String path);
    }

    public interface PageListener {
        void onPage(String url);
    }

    private WebHelper() {
    }

    @SuppressLint("SetJavaScriptEnabled")
    public static WebView create(final Activity a, final Provider provider, boolean js, final PageListener listener) {
        WebView w = new WebView(a);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(js);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportZoom(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setDefaultTextEncodingName("utf-8");
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setGeolocationEnabled(false);
        s.setSaveFormData(false);
        w.setBackgroundColor(Ui.readerNight(a) ? 0xFF121212 : Color.WHITE);
        w.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                return intercept(req.getUrl(), provider);
            }

            @SuppressWarnings("deprecation")
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                return intercept(Uri.parse(url), provider);
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                Uri u = Uri.parse(url);
                if (HOST.equals(u.getHost())) return false;
                String sc = u.getScheme() == null ? "" : u.getScheme();
                if ("about".equals(sc) || "data".equals(sc)) return false;
                // Never hand local documents (content:, file:, intent:) to other apps.
                if (!sc.equals("http") && !sc.equals("https") && !sc.equals("mailto") && !sc.equals("tel"))
                    return true;
                try {
                    a.startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (!HOST.equals(u.getHost()) && !req.hasGesture() && !"about".equals(u.getScheme()) && !"data".equals(u.getScheme()))
                    return true; // automatic navigations never leave the app
                return shouldOverrideUrlLoading(view, u.toString());
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (listener != null) listener.onPage(url);
            }
        });
        return w;
    }

    static WebResourceResponse intercept(Uri u, Provider provider) {
        String scheme = u.getScheme();
        if (!"https".equals(scheme) && !"http".equals(scheme)) return null;
        if (!HOST.equals(u.getHost())) {
            // Never touch the network: documents are rendered offline.
            return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
        }
        String path = u.getPath();
        if (path == null) path = "";
        while (path.startsWith("/")) path = path.substring(1);
        byte[] b = provider == null ? null : provider.get(path);
        if (b == null) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<>(),
                    new ByteArrayInputStream(new byte[0]));
        }
        String mime = path.endsWith(".html") && path.startsWith("__") ? "text/html" : Util.mimeFor(path);
        if (mime.equals("application/octet-stream") && path.startsWith("mobi/")) mime = "image/jpeg";
        String enc = mime.startsWith("text/") || mime.contains("xml") ? "utf-8" : null;
        return new WebResourceResponse(mime, enc, new ByteArrayInputStream(b));
    }

    /** Add the night class to the body of generated HTML. */
    public static String withNight(String html, boolean night) {
        if (!night) return html;
        int i = html.indexOf("<body");
        if (i < 0) return html;
        int end = html.indexOf('>', i);
        String tag = html.substring(i, end);
        if (tag.contains("class=\"")) return html.substring(0, i) + tag.replace("class=\"", "class=\"night ") + html.substring(end);
        return html.substring(0, i) + "<body class=\"night\"" + html.substring(i + 5);
    }
}
