package org.beatrice.pdfreader;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.view.WindowInsets;
import android.webkit.*;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;
import java.io.*;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

public final class ReaderActivity extends Activity {
    private static final String HOST = "reader.invalid";
    private static final String ORIGIN = "https://" + HOST;
    private static final int PICK = 42;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private WebView view;
    private ProgressBar progress;
    private File papers;
    private volatile String current;
    private volatile String title;
    private boolean loading;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(Color.rgb(22, 30, 45));
        getWindow().setNavigationBarColor(Color.rgb(22, 30, 45));
        papers = new File(getFilesDir(), "papers");
        papers.mkdirs();
        current = getPreferences(0).getString("document", null);
        title = getPreferences(0).getString("title", "");
        if (current != null && !new File(papers, current).isFile()) current = null;
        view = new WebView(this);
        view.setBackgroundColor(Color.rgb(22, 30, 45));
        view.getSettings().setJavaScriptEnabled(true);
        view.getSettings().setDomStorageEnabled(true);
        view.getSettings().setAllowFileAccess(false);
        view.getSettings().setAllowContentAccess(false);
        view.getSettings().setSupportZoom(false);
        view.addJavascriptInterface(new DocumentSource(), "ReaderDocument");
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
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(22, 30, 45));
        root.addView(view, new FrameLayout.LayoutParams(-1, -1));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setContentDescription("Открываю PDF");
        progress.setVisibility(android.view.View.GONE);
        root.addView(progress, new FrameLayout.LayoutParams(-1, Math.max(3, Math.round(3 * getResources().getDisplayMetrics().density))));
        if (Build.VERSION.SDK_INT >= 35) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        setContentView(root);
        showDocument();
        if (saved == null && getIntent().getData() != null) importDocument(getIntent().getData());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i.getData() != null) importDocument(i.getData());
    }

    private void showDocument() {
        view.loadUrl(ORIGIN + "/web/viewer.html" + (current == null ? "" : "?document=" + current));
    }

    private void action(String path) {
        if ("/action/open".equals(path)) {
            if (loading) return;
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf").addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(i, PICK);
        } else if ("/action/orientation".equals(path)) {
            boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
            setRequestedOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK && result == RESULT_OK && data != null && data.getData() != null) importDocument(data.getData());
    }

    private void importDocument(Uri uri) {
        if (!"content".equals(uri.getScheme()) || loading) return;
        loading = true;
        progress.setVisibility(android.view.View.VISIBLE);
        final String name = UUID.randomUUID().toString() + ".pdf";
        worker.execute(() -> {
            File file = new File(papers, name);
            final String displayName = displayName(uri);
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
                progress.setVisibility(android.view.View.GONE);
                if (!success) { Toast.makeText(this, "Не удалось открыть PDF", Toast.LENGTH_LONG).show(); return; }
                String previous = current;
                title = displayName;
                current = name;
                getPreferences(0).edit().putString("document", name).putString("title", title).apply();
                showDocument();
                if (previous != null) new File(papers, previous).delete();
            });
        });
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.trim().isEmpty()) return name.substring(0, Math.min(200, name.length()));
            }
        } catch (RuntimeException ignored) { }
        return "Документ.pdf";
    }

    private boolean isLocal(Uri uri) { return "https".equals(uri.getScheme()) && HOST.equals(uri.getHost()) && uri.getPort() == -1; }

    private WebResourceResponse serve(WebResourceRequest request) {
        Uri url = request.getUrl();
        String path = url.getPath();
        if (!isLocal(url) || path == null || path.contains("..") || !"GET".equals(request.getMethod())) return missing();
        try {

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

    // Only the currently imported document is exposed to the bundled viewer.
    public final class DocumentSource {
        private File activeFile(String id) {
            return id != null && id.equals(current) && id.matches("[a-f0-9-]{36}\\.pdf") ? new File(papers, id) : null;
        }
        @JavascriptInterface public long size(String id) {
            File file = activeFile(id);
            return file == null ? 0 : file.length();
        }
        @JavascriptInterface public String title(String id) { return activeFile(id) == null ? "" : title; }
        @JavascriptInterface public String read(String id, long start, int count) {
            File file = activeFile(id);
            if (file == null || start < 0 || count <= 0 || count > 262144 || start > file.length() - count) return "";
            try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
                byte[] data = new byte[count];
                in.seek(start);
                in.readFully(data);
                return Base64.encodeToString(data, Base64.NO_WRAP);
            } catch (IOException err) { return ""; }
        }
    }

    @Override protected void onDestroy() { worker.shutdown(); view.destroy(); super.onDestroy(); }
}
