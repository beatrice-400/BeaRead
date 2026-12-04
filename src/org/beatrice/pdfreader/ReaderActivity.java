package org.beatrice.pdfreader;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.*;
import android.widget.Toast;
import java.io.*;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

public final class ReaderActivity extends Activity {
    private static final String HOST = "reader.invalid";
    private static final String ORIGIN = "https://" + HOST;
    private static final int PICK = 42;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private WebView view;
    private File papers;
    private String current;
    private boolean loading;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(Color.rgb(22, 30, 45));
        getWindow().setNavigationBarColor(Color.rgb(22, 30, 45));
        papers = new File(getFilesDir(), "papers");
        papers.mkdirs();
        current = getPreferences(0).getString("document", null);
        if (current != null && !new File(papers, current).isFile()) current = null;
        view = new WebView(this);
        view.setBackgroundColor(Color.rgb(22, 30, 45));
        view.getSettings().setJavaScriptEnabled(true);
        view.getSettings().setDomStorageEnabled(true);
        view.getSettings().setAllowFileAccess(false);
        view.getSettings().setAllowContentAccess(false);
        view.getSettings().setSupportZoom(false);
        view.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) { return serve(r); }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (r.isForMainFrame() && isLocal(u)) action(u.getPath());
                return true;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
                Uri u = Uri.parse(url);
                if (isLocal(u)) action(u.getPath());
                return true;
            }
        });
        setContentView(view);
        showDocument();
        if (saved == null && getIntent().getData() != null) importDocument(getIntent().getData());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i.getData() != null) importDocument(i.getData());
    }

    private void showDocument() {
        view.loadUrl(ORIGIN + "/web/viewer.html" + (current == null ? "" : "?document=/doc/" + current));
    }

    private void action(String path) {
        if ("/action/open".equals(path)) {
            if (loading) return;
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf").addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(i, PICK);
        } else if ("/action/orientation".equals(path)) {
            boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
            setRequestedOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        } else if ("/action/basic".equals(path) && current != null) {
            startActivity(new Intent(this, ColumnActivity.class).putExtra("document", current).putExtra("columns", false));
        } else if (path != null && path.matches("/action/columns/[1-9][0-9]{0,8}") && current != null) {
            startActivity(new Intent(this, ColumnActivity.class).putExtra("document", current)
                .putExtra("page", Integer.parseInt(path.substring(path.lastIndexOf('/') + 1))));
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK && result == RESULT_OK && data != null && data.getData() != null) importDocument(data.getData());
    }

    private void importDocument(Uri uri) {
        if (!"content".equals(uri.getScheme()) || loading) return;
        loading = true;
        final String name = UUID.randomUUID().toString() + ".pdf";
        worker.execute(() -> {
            File file = new File(papers, name);
            boolean ok = false;
            try (InputStream in = getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(file)) {
                if (in == null) throw new IOException();
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) != -1;) out.write(buffer, 0, n);
                ok = file.length() > 0;
            } catch (Exception e) { ok = false; }
            final boolean success = ok;
            if (!success) file.delete();
            runOnUiThread(() -> {
                loading = false;
                if (isDestroyed() || isFinishing()) { file.delete(); return; }
                if (!success) { Toast.makeText(this, "Не удалось открыть PDF", Toast.LENGTH_LONG).show(); return; }
                String previous = current;
                current = name;
                getPreferences(0).edit().putString("document", name).apply();
                showDocument();
                if (previous != null) new File(papers, previous).delete();
            });
        });
    }

    private boolean isLocal(Uri uri) { return "https".equals(uri.getScheme()) && HOST.equals(uri.getHost()) && uri.getPort() == -1; }

    private WebResourceResponse serve(WebResourceRequest request) {
        Uri url = request.getUrl();
        String path = url.getPath();
        if (!isLocal(url) || path == null || path.contains("..") || !"GET".equals(request.getMethod())) return missing();
        try {
            if (path.matches("/doc/[a-f0-9-]{36}\\.pdf")) {
                File file = new File(papers, path.substring(5));
                if (!file.isFile()) return missing();
                // Reading as ArrayBuffer needs memory proportional to the file size.
                if (file.length() > 64L * 1024 * 1024)
                    return new WebResourceResponse("text/plain", "UTF-8", 413, "Content Too Large", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
                Map<String,String> headers = new HashMap<>();
                headers.put("Content-Length", Long.toString(file.length()));
                headers.put("Cache-Control", "no-store");
                return new WebResourceResponse("application/pdf", null, 200, "OK", headers, new FileInputStream(file));
            }
            if (path.startsWith("/web/") || path.startsWith("/build/")) {
                String ext = path.substring(path.lastIndexOf('.') + 1);
                String type;
                switch (ext) {
                    case "html": type = "text/html"; break;
                    case "mjs": case "js": type = "text/javascript"; break;
                    case "css": type = "text/css"; break;
                    case "svg": type = "image/svg+xml"; break;
                    case "wasm": type = "application/wasm"; break;
                    case "json": type = "application/json"; break;
                    case "ftl": type = "text/plain"; break;
                    default: type = "application/octet-stream";
                }
                return new WebResourceResponse(type, type.startsWith("text/") ? "UTF-8" : null,
                    getAssets().open("pdfjs" + path, android.content.res.AssetManager.ACCESS_STREAMING));
            }
        } catch (IOException | IllegalArgumentException ignored) { }
        return missing();
    }

    private static WebResourceResponse missing() {
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    @Override protected void onDestroy() { worker.shutdown(); view.destroy(); super.onDestroy(); }
}
