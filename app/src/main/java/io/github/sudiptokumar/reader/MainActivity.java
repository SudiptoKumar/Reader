package io.github.sudiptokumar.reader;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.print.PrintManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import android.graphics.Color;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int PICK_FILE = 42;
    private static final long MAX_BYTES = 25L * 1024 * 1024;
    private WebView web;
    private File currentFile;
    private String currentName = "";

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportZoom(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                String url = req.getUrl().toString();
                try {
                    if (url.endsWith("/current-file") && currentFile != null) {
                        return new WebResourceResponse("application/octet-stream", null,
                                new FileInputStream(currentFile));
                    }
                    String path = req.getUrl().getPath();
                    if (path != null && path.startsWith("/viewer/")) {
                        String asset = "viewer/" + path.substring("/viewer/".length());
                        String mime = asset.endsWith(".html") ? "text/html"
                                : asset.endsWith(".css") ? "text/css" : "text/javascript";
                        return new WebResourceResponse(mime, "UTF-8", getAssets().open(asset));
                    }
                } catch (Exception ignored) { }
                return new WebResourceResponse("text/plain", "UTF-8",
                        new ByteArrayInputStream("Not found".getBytes(StandardCharsets.UTF_8)));
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return true; // No external navigation from documents.
            }
            @Override public void onPageFinished(WebView view, String url) {
                pushRecent();
                Intent intent = getIntent();
                if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
                    openUri(intent.getData(), true);
                }
            }
        });
        web.addJavascriptInterface(new Bridge(), "ReaderBridge");
        web.loadUrl("https://appassets.local/viewer/index.html");
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            openUri(intent.getData(), true);
        }
    }

    private void pickFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/msword",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.ms-excel",
                "text/csv", "text/comma-separated-values",
                "application/vnd.oasis.opendocument.text",
                "application/vnd.oasis.opendocument.spreadsheet",
                "application/rtf", "text/rtf", "text/plain"
        });
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent, PICK_FILE);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_FILE && result == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) { }
            openUri(uri, true);
        }
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) return c.getString(i);
            }
        } catch (Exception ignored) { }
        String seg = uri.getLastPathSegment();
        return seg != null ? seg : "document";
    }

    private void openUri(Uri uri, boolean remember) {
        new Thread(() -> {
            try {
                String name = displayName(uri);
                File out = new File(getCacheDir(), "current-office-file");
                long total = 0;
                try (InputStream in = getContentResolver().openInputStream(uri);
                     FileOutputStream fos = new FileOutputStream(out)) {
                    if (in == null) throw new Exception("Cannot read file");
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > MAX_BYTES) throw new Exception("File is over the 25 MB limit");
                        fos.write(buf, 0, n);
                    }
                }
                currentFile = out; currentName = name;
                if (remember) remember(uri.toString(), name);
                runOnUiThread(() -> {
                    web.evaluateJavascript("window.ReaderApp && ReaderApp.openFromBridge("
                            + JSONObject.quote(name) + ")", null);
                    pushRecent();
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                        "Could not open file: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private List<String[]> recentItems() {
        List<String[]> items = new ArrayList<>();
        String raw = getSharedPreferences("reader", MODE_PRIVATE).getString("recent", "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                items.add(new String[]{o.optString("uri"), o.optString("name"), o.optString("when")});
            }
        } catch (Exception ignored) { }
        return items;
    }

    private void remember(String uri, String name) {
        List<String[]> items = recentItems();
        items.removeIf(it -> it[0].equals(uri));
        String when = new SimpleDateFormat("d MMM, h:mm a", Locale.US).format(new Date());
        items.add(0, new String[]{uri, name, when});
        while (items.size() > 12) items.remove(items.size() - 1);
        JSONArray arr = new JSONArray();
        try {
            for (String[] it : items) {
                arr.put(new JSONObject().put("uri", it[0]).put("name", it[1]).put("when", it[2]));
            }
        } catch (Exception ignored) { }
        getSharedPreferences("reader", MODE_PRIVATE).edit().putString("recent", arr.toString()).apply();
    }

    private void pushRecent() {
        JSONArray arr = new JSONArray();
        try {
            for (String[] it : recentItems()) {
                arr.put(new JSONObject().put("name", it[1]).put("when", it[2]));
            }
        } catch (Exception ignored) { }
        web.evaluateJavascript("window.ReaderApp && ReaderApp.setRecent("
                + JSONObject.quote(arr.toString()) + ")", null);
    }

    @Override public void onBackPressed() {
        web.evaluateJavascript("window.ReaderApp ? ReaderApp.handleBack() : false", value -> {
            if (!"true".equals(value)) finish();
        });
    }

    private void applyBars(boolean dark) {
        int bg = Color.parseColor(dark ? "#191B17" : "#F2EFE5");
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        int flags = getWindow().getDecorView().getSystemUiVisibility();
        if (dark) flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        else flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);
        web.setBackgroundColor(bg);
    }

    public class Bridge {
        @JavascriptInterface public void setTheme(boolean dark) {
            runOnUiThread(() -> applyBars(dark));
        }
        @JavascriptInterface public void openPicker() { runOnUiThread(MainActivity.this::pickFile); }
        @JavascriptInterface public void openRecent(int index) {
            List<String[]> items = recentItems();
            if (index >= 0 && index < items.size()) openUri(Uri.parse(items.get(index)[0]), true);
        }
        @JavascriptInterface public void printDoc(String title) {
            runOnUiThread(() -> {
                PrintManager pm = (PrintManager) getSystemService(PRINT_SERVICE);
                if (pm != null) {
                    pm.print(title == null || title.isEmpty() ? "Reader" : title,
                            web.createPrintDocumentAdapter(title), null);
                }
            });
        }
    }
}
