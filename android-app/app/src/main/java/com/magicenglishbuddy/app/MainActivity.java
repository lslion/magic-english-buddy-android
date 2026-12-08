package com.magicenglishbuddy.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;

public class MainActivity extends Activity {

    private static final String START_URL =
            "https://appassets.androidplatform.net/magic-english-buddy/";
    private static final int REQUEST_MICROPHONE = 1;
    private static final int REQUEST_OPEN_FILE = 2;

    private WebView webView;
    private PermissionRequest pendingPermissionRequest;
    private ValueCallback<Uri[]> filePathCallback;

    /**
     * Injected at document start. Intercepts <a download> clicks that use blob:
     * URLs (backup JSON, certificate/QR PNG exports) and forwards the bytes to
     * the native bridge; window.print() is routed to the system print service.
     */
    private static final String DOCUMENT_START_JS =
            "(function () {\n"
            + "  if (window.__magicBuddyBridgeInstalled) return;\n"
            + "  window.__magicBuddyBridgeInstalled = true;\n"
            + "  document.addEventListener('click', function (e) {\n"
            + "    var a = e.target && e.target.closest ? e.target.closest('a[download]') : null;\n"
            + "    if (!a) return;\n"
            + "    var href = a.getAttribute('href') || '';\n"
            + "    if (href.indexOf('blob:') !== 0) return;\n"
            + "    e.preventDefault();\n"
            + "    e.stopPropagation();\n"
            + "    fetch(href).then(function (r) { return r.blob(); }).then(function (blob) {\n"
            + "      var fr = new FileReader();\n"
            + "      fr.onload = function () {\n"
            + "        AndroidBridge.saveFile(a.getAttribute('download'), String(fr.result));\n"
            + "      };\n"
            + "      fr.onerror = function () { AndroidBridge.showToast('导出失败：文件读取错误'); };\n"
            + "      fr.readAsDataURL(blob);\n"
            + "    }, function (err) { AndroidBridge.showToast('导出失败：' + err); });\n"
            + "  }, true);\n"
            + "  if (!window.__magicBuddyOrigPrint) {\n"
            + "    window.__magicBuddyOrigPrint = window.print;\n"
            + "    window.print = function () { AndroidBridge.printPage(); };\n"
            + "  }\n"
            + "})();\n";

    @SuppressLint({"SetJavaScriptEnabled", "StaticFieldLeak"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setLoadsImagesAutomatically(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);

        final WebViewAssetLoader.AssetsPathHandler assetsHandler =
                new WebViewAssetLoader.AssetsPathHandler(this);
        // URL /magic-english-buddy/<path> is mapped to assets/magic-english-buddy/<path>,
        // with directory requests resolved to index.html.
        final String assetPrefix = "magic-english-buddy/";
        final WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/magic-english-buddy/", path -> {
                    String assetPath = path.startsWith("/") ? path.substring(1) : path;
                    if (assetPath.isEmpty() || assetPath.endsWith("/")) {
                        assetPath += "index.html";
                    }
                    return assetsHandler.handle(assetPrefix + assetPath);
                })
                .build();

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, android.webkit.WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                // Fallback for old WebView APKs without DOCUMENT_START_SCRIPT
                // support. The script is idempotent, so re-injection is safe.
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    view.evaluateJavascript(DOCUMENT_START_JS, null);
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                Uri url = request.getUrl();
                if ("appassets.androidplatform.net".equals(url.getHost())) {
                    return false;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, url));
                } catch (Exception ignored) {
                }
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                boolean needsMic = false;
                for (String resource : request.getResources()) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                        needsMic = true;
                    }
                }
                if (!needsMic) {
                    request.deny();
                    return;
                }
                runOnUiThread(() -> {
                    if (Build.VERSION.SDK_INT >= 23
                            && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                            != PackageManager.PERMISSION_GRANTED) {
                        pendingPermissionRequest = request;
                        requestPermissions(
                                new String[]{android.Manifest.permission.RECORD_AUDIO},
                                REQUEST_MICROPHONE);
                    } else {
                        request.grant(request.getResources());
                    }
                });
            }

            @Override
            public boolean onShowFileChooser(WebView view,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                try {
                    Intent intent = params.createIntent();
                    startActivityForResult(intent, REQUEST_OPEN_FILE);
                } catch (Exception e) {
                    filePathCallback = null;
                    callback.onReceiveValue(null);
                    Toast.makeText(MainActivity.this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
                    return false;
                }
                return true;
            }
        });

        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            // Regular blob/data downloads are handled by the injected bridge.
            // Any direct http(s) download is opened externally as a fallback.
            if (url.startsWith("http")) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception ignored) {
                }
            }
        });

        webView.addJavascriptInterface(new ExportBridge(), "AndroidBridge");
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(
                    webView, DOCUMENT_START_JS,
                    Collections.singleton("https://appassets.androidplatform.net"));
        }

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl(START_URL);
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
        } else {
            moveTaskToBack(true);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
            @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_MICROPHONE && pendingPermissionRequest != null) {
            PermissionRequest request = pendingPermissionRequest;
            pendingPermissionRequest = null;
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                request.grant(request.getResources());
            } else {
                request.deny();
                Toast.makeText(this, "未授予麦克风权限，无法录音跟读", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_OPEN_FILE && filePathCallback != null) {
            filePathCallback.onReceiveValue(
                    WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            filePathCallback = null;
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }

    private class ExportBridge {

        /** Saves a data URL payload (backup JSON, certificate PNG, QR export) to Downloads. */
        @android.webkit.JavascriptInterface
        public void saveFile(String suggestedName, String dataUrl) {
            if (dataUrl == null || !dataUrl.startsWith("data:")) {
                showToast("导出失败：无效的数据");
                return;
            }
            String name = suggestedName == null || suggestedName.isEmpty()
                    ? "magic-english-buddy-export" : suggestedName;
            name = name.replaceAll("[\\\\/:*?\"<>|]", "_");
            try {
                int comma = dataUrl.indexOf(',');
                String meta = dataUrl.substring(5, comma);
                String mime = meta.contains(";") ? meta.substring(0, meta.indexOf(';')) : meta;
                if (mime == null || mime.isEmpty()) {
                    mime = "application/octet-stream";
                }
                byte[] bytes = Base64.getDecoder()
                        .decode(dataUrl.substring(comma + 1).getBytes(StandardCharsets.UTF_8));
                saveToDownloads(name, mime, bytes);
            } catch (Exception e) {
                showToast("导出失败：" + e.getMessage());
            }
        }

        @android.webkit.JavascriptInterface
        public void printPage() {
            runOnUiThread(() -> {
                PrintManager manager = getSystemService(PrintManager.class);
                if (manager == null) {
                    return;
                }
                PrintDocumentAdapter adapter =
                        webView.createPrintDocumentAdapter("magic-english-buddy");
                manager.print("Magic English Buddy 证书", adapter,
                        new PrintAttributes.Builder().build());
            });
        }

        @android.webkit.JavascriptInterface
        public void showToast(String message) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show());
        }
    }

    private void showToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void saveToDownloads(String name, String mime, byte[] bytes) {
        String where;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, name);
            values.put(MediaStore.Downloads.MIME_TYPE, mime);
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                showToast("导出失败：无法创建文件");
                return;
            }
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os == null) throw new Exception("输出流不可用");
                os.write(bytes);
                os.flush();
            } catch (Exception e) {
                getContentResolver().delete(uri, null, null);
                showToast("导出失败：" + e.getMessage());
                return;
            }
            values.clear();
            values.put(MediaStore.Downloads.IS_PENDING, 0);
            getContentResolver().update(uri, values, null, null);
            where = "下载目录";
        } else {
            File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) dir = getFilesDir();
            File target = new File(dir, name);
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(bytes);
                fos.flush();
            } catch (Exception e) {
                showToast("导出失败：" + e.getMessage());
                return;
            }
            where = target.getAbsolutePath();
        }
        showToast("已保存到" + where + "：" + name);
    }
}
