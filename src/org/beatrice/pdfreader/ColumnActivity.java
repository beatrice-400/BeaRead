package org.beatrice.pdfreader;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.view.Gravity;
import android.widget.*;

public final class ColumnActivity extends Activity {
    private static final int PICK = 42;
    private ImageView image;
    private ScrollView vertical;
    private HorizontalScrollView horizontal;
    private TextView label;
    private Button column, prev, next;
    private PdfRenderer renderer;
    private Bitmap bitmap;
    private Uri uri;
    private int page, half;
    private boolean columns;
    private float zoom = 1;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = row(root);
        button(bar, "Открыть PDF", this::pick);
        column = button(bar, "Колонки: выкл.", () -> {
            columns = !columns; half = 0; render(true);
        });
        button(bar, "−", () -> changeZoom(1 / 1.25f));
        button(bar, "+", () -> changeZoom(1.25f));
        vertical = new ScrollView(this);
        vertical.setBackgroundColor(0xffe1e4e8);
        horizontal = new HorizontalScrollView(this);
        image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        horizontal.addView(image, new android.widget.FrameLayout.LayoutParams(1, 1));
        vertical.addView(horizontal);
        root.addView(vertical, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout nav = row(root);
        prev = button(nav, "‹", () -> step(-1));
        label = new TextView(this);
        label.setGravity(Gravity.CENTER);
        label.setTextSize(16);
        label.setTextColor(Color.BLACK);
        nav.addView(label, new LinearLayout.LayoutParams(0, -1, 1));
        label.setOnClickListener(v -> jump());
        next = button(nav, "›", () -> step(1));
        setContentView(root);
        updateLabel();
        String document = getIntent().getStringExtra("document");
        if (document != null && document.matches("[a-f0-9-]{36}\\.pdf")) {
            java.io.File local = new java.io.File(new java.io.File(getFilesDir(), "papers"), document);
            open(Uri.fromFile(local), true);
            if (renderer != null) {
                page = Math.max(0, Math.min(renderer.getPageCount() - 1, getIntent().getIntExtra("page", 1) - 1));
                columns = getIntent().getBooleanExtra("columns", true);
                half = 0;
                updateLabel();
            }
            return;
        }
        Uri incoming = getIntent().getData();
        String recent = getPreferences(0).getString("uri", null);
        if (incoming != null) open(incoming, true);
        else if (recent != null) open(Uri.parse(recent), false);
    }

    private LinearLayout row(LinearLayout root) {
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(line, new LinearLayout.LayoutParams(-1, -2));
        return line;
    }
    private Button button(LinearLayout row, String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text); b.setAllCaps(false); b.setMinWidth(0); b.setMinimumWidth(0);
        int padding = Math.round(8 * getResources().getDisplayMetrics().density);
        b.setPadding(padding, 0, padding, 0);
        row.addView(b, new LinearLayout.LayoutParams(0, -2, text.length() > 1 ? 2.4f : 1f));
        b.setOnClickListener(v -> action.run());
        return b;
    }
    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/pdf");
        startActivityForResult(i, PICK);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null || data.getData() == null) return;
        open(data.getData(), true);
    }
    private void open(Uri source, boolean notify) {
        ParcelFileDescriptor fd = null;
        try {
            fd = getContentResolver().openFileDescriptor(source, "r");
            if (fd == null) throw new java.io.IOException();
            PdfRenderer opened = new PdfRenderer(fd);
            fd = null;
            if (opened.getPageCount() == 0) { opened.close(); throw new java.io.IOException(); }
            if (renderer != null) renderer.close();
            renderer = opened;
            uri = source;
            android.content.SharedPreferences prefs = getPreferences(0);
            boolean same = source.toString().equals(prefs.getString("uri", ""));
            page = same ? Math.max(0, Math.min(opened.getPageCount()-1, prefs.getInt("page", 0))) : 0;
            columns = same && prefs.getBoolean("columns", false);
            half = columns && prefs.getInt("half", 0) == 1 ? 1 : 0;
            zoom = 1;
            try { getContentResolver().takePersistableUriPermission(source, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException ignored) { }
            updateLabel();
            vertical.post(() -> render(true));
        } catch (Exception e) {
            if (fd != null) try { fd.close(); } catch (java.io.IOException ignored) { }
            if (notify) Toast.makeText(this, "Не удалось открыть PDF. Попробуй локальный файл без пароля.", Toast.LENGTH_LONG).show();
        }
    }
    private void changeZoom(float factor) {
        if (renderer == null) return;
        zoom = Math.max(1, Math.min(3, zoom * factor));
        render(false);
    }
    private void step(int direction) {
        if (renderer == null) return;
        int index = columns ? page * 2 + half : page;
        int count = renderer.getPageCount() * (columns ? 2 : 1);
        index = Math.max(0, Math.min(count - 1, index + direction));
        page = columns ? index / 2 : index;
        half = columns ? index % 2 : 0;
        render(true);
    }
    private void jump() {
        if (renderer == null) return;
        EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setHint("1–" + renderer.getPageCount());
        new android.app.AlertDialog.Builder(this).setTitle("Перейти на страницу")
            .setView(input).setNegativeButton("Отмена", null).setPositiveButton("Перейти", (d,w) -> {
                try {
                    int target = Integer.parseInt(input.getText().toString());
                    if (target >= 1 && target <= renderer.getPageCount()) {
                        page = target - 1; half = 0; render(true);
                    } else Toast.makeText(this, "Страницы нет", Toast.LENGTH_SHORT).show();
                } catch (NumberFormatException ignored) { }
            }).show();
    }
    private void updateLabel() {
        column.setText(columns ? "Колонки: вкл." : "Колонки: выкл.");
        boolean ready = renderer != null;
        label.setText(ready ? (page+1) + " / " + renderer.getPageCount() + (columns ? (half == 0 ? " · левая" : " · правая") : "") : "Выбери PDF");
        prev.setEnabled(ready && (page > 0 || columns && half == 1));
        next.setEnabled(ready && (page+1 < renderer.getPageCount() || columns && half == 0));
    }
    private void render(boolean resetScroll) {
        if (renderer == null) { updateLabel(); return; }
        Bitmap rendered = null;
        try (PdfRenderer.Page p = renderer.openPage(page)) {
            float x = columns && half == 1 ? p.getWidth() * .49f : 0;
            float width = columns ? p.getWidth() * .51f : p.getWidth();
            int available = vertical.getWidth();
            if (available <= 0) available = getResources().getDisplayMetrics().widthPixels;
            float displayScale = available * zoom / width;
            // Bound memory even for tall pages or high zoom levels.
            float scale = Math.min(displayScale, Math.min((float) Math.sqrt(4_000_000d / (width * p.getHeight())), 4096f / Math.max(width, p.getHeight())));
            rendered = Bitmap.createBitmap(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(p.getHeight() * scale)), Bitmap.Config.ARGB_8888);
            rendered.eraseColor(Color.WHITE);
            Matrix transform = new Matrix();
            transform.setScale(scale, scale);
            transform.postTranslate(-x * scale, 0);
            p.render(rendered, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            image.setImageBitmap(rendered);
            bitmap = rendered;
            rendered = null;
            image.setLayoutParams(new android.widget.FrameLayout.LayoutParams(Math.max(1, Math.round(width * displayScale)), Math.max(1, Math.round(p.getHeight() * displayScale))));
            if (resetScroll) { vertical.scrollTo(0, 0); horizontal.scrollTo(0, 0); }
            getPreferences(0).edit().putString("uri", uri.toString()).putInt("page", page).putBoolean("columns", columns).putInt("half", half).apply();
        } catch (RuntimeException err) {
            if (rendered != null) rendered.recycle();
            Toast.makeText(this, "Не удалось отрисовать страницу", Toast.LENGTH_SHORT).show();
        }
        updateLabel();
    }
    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c); vertical.post(() -> render(false));
    }
    @Override protected void onDestroy() {
        image.setImageDrawable(null);
        bitmap = null;
        if (renderer != null) renderer.close();
        super.onDestroy();
    }
}
