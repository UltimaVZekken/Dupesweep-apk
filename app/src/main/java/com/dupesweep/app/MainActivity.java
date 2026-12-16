package com.dupesweep.app;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

public class MainActivity extends Activity {
    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int FILE_CHOOSER_REQ = 1001;
    private static final int FOLDER_PICKER_REQ = 1002;
    private final Map<String, Uri> uriRegistry = new HashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestStoragePermissions();

        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);

        webView.addJavascriptInterface(new NativeBridge(), "AndroidNative");
        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("image/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(Intent.createChooser(intent, "Select Photos"), FILE_CHOOSER_REQ);
                return true;
            }
        });

        webView.loadUrl("file:///android_asset/index.html");
    }

    private boolean hasImagePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED;
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private void requestStoragePermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!hasImagePermission()) {
                requestPermissions(new String[]{Manifest.permission.READ_MEDIA_IMAGES}, 100);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (!hasImagePermission()) {
                requestPermissions(new String[]{
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                }, 100);
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == FILE_CHOOSER_REQ && filePathCallback != null) {
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    results = new Uri[count];
                    for (int i = 0; i < count; i++) {
                        results[i] = data.getClipData().getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        } else if (requestCode == FOLDER_PICKER_REQ && resultCode == Activity.RESULT_OK && data != null) {
            Uri treeUri = data.getData();
            if (treeUri != null) {
                new Thread(() -> streamTreeImagesToWebView(treeUri)).start();
            }
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void streamTreeImagesToWebView(Uri treeUri) {
        ContentResolver resolver = getContentResolver();
        String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
        ArrayDeque<String> queue = new ArrayDeque<>();
        queue.add(rootDocId);

        runJs("window.onBatchStart('Scanning selected folder...')");
        int count = 0;

        while (!queue.isEmpty()) {
            String parentDocId = queue.poll();
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
            String[] projection = new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            };

            try (Cursor cursor = resolver.query(childrenUri, projection, null, null, null)) {
                if (cursor == null) continue;
                while (cursor.moveToNext()) {
                    String docId = cursor.getString(0);
                    String name = cursor.getString(1);
                    String mime = cursor.getString(2);

                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                        queue.add(docId);
                    } else if (mime != null && mime.startsWith("image/")) {
                        Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                        if (sendSingleUriToJs(resolver, docUri, name, mime)) {
                            count++;
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }

        final int total = count;
        runJs("window.onBatchComplete(" + total + ")");
    }

    private void streamBucketImagesToWebView(String bucketId, String bucketName) {
        if (!hasImagePermission()) {
            runOnUiThread(() -> {
                requestStoragePermissions();
                Toast.makeText(this, "Grant photo permission and tap the album again.", Toast.LENGTH_LONG).show();
            });
            return;
        }

        ContentResolver resolver = getContentResolver();
        Uri collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String[] projection = new String[]{
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE
        };
        String selection = MediaStore.Images.Media.BUCKET_ID + " = ?";
        String[] selectionArgs = new String[]{bucketId};

        runJs("window.onBatchStart(" + JSONObject.quote("Loading " + bucketName + "...") + ")");
        int count = 0;

        try (Cursor cursor = resolver.query(collection, projection, selection, selectionArgs,
                MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    long id = cursor.getLong(0);
                    String name = cursor.getString(1);
                    String mime = cursor.getString(2);
                    if (mime == null) mime = "image/jpeg";
                    Uri itemUri = ContentUris.withAppendedId(collection, id);
                    if (sendSingleUriToJs(resolver, itemUri, name, mime)) {
                        count++;
                    }
                }
            }
        } catch (Exception ignored) {
        }

        final int total = count;
        runJs("window.onBatchComplete(" + total + ")");
    }

    private boolean sendSingleUriToJs(ContentResolver resolver, Uri uri, String name, String mime) {
        try (InputStream is = resolver.openInputStream(uri);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            if (is == null) return false;
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            String key = uri.toString();
            uriRegistry.put(key, uri);
            String b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
            String js = "window.onBatchImage("
                    + JSONObject.quote(name != null ? name : "image.jpg") + ","
                    + JSONObject.quote(mime) + ","
                    + JSONObject.quote(b64) + ","
                    + JSONObject.quote(key) + ")";
            runJs(js);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void runJs(String script) {
        webView.post(() -> webView.evaluateJavascript(script, null));
    }

    public class NativeBridge {
        @JavascriptInterface
        public void pickFolder() {
            runOnUiThread(() -> {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(intent, FOLDER_PICKER_REQ);
            });
        }

        @JavascriptInterface
        public String getPhotoAlbums() {
            if (!hasImagePermission()) {
                runOnUiThread(() -> requestStoragePermissions());
                return "[]";
            }

            Map<String, JSONObject> buckets = new LinkedHashMap<>();
            Uri collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            String[] projection = new String[]{
                MediaStore.Images.Media.BUCKET_ID,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME
            };

            try (Cursor cursor = getContentResolver().query(collection, projection, null, null,
                    MediaStore.Images.Media.BUCKET_DISPLAY_NAME + " ASC")) {
                if (cursor != null) {
                    while (cursor.moveToNext()) {
                        String id = cursor.getString(0);
                        String name = cursor.getString(1);
                        if (id == null) continue;
                        if (name == null || name.isEmpty()) name = "Internal Storage";

                        JSONObject entry = buckets.get(id);
                        if (entry == null) {
                            entry = new JSONObject();
                            entry.put("id", id);
                            entry.put("name", name);
                            entry.put("count", 1);
                            buckets.put(id, entry);
                        } else {
                            entry.put("count", entry.getInt("count") + 1);
                        }
                    }
                }
            } catch (Exception ignored) {
            }

            JSONArray arr = new JSONArray();
            for (JSONObject obj : buckets.values()) {
                arr.put(obj);
            }
            return arr.toString();
        }

        @JavascriptInterface
        public void loadAlbum(String bucketId, String bucketName) {
            new Thread(() -> streamBucketImagesToWebView(bucketId, bucketName)).start();
        }

        @JavascriptInterface
        public boolean deleteImageUri(String uriKey) {
            if (uriKey == null || uriKey.isEmpty()) return false;
            Uri uri = uriRegistry.get(uriKey);
            if (uri == null) {
                uri = Uri.parse(uriKey);
            }
            try {
                if (DocumentsContract.isDocumentUri(MainActivity.this, uri)) {
                    boolean ok = DocumentsContract.deleteDocument(getContentResolver(), uri);
                    if (ok) uriRegistry.remove(uriKey);
                    return ok;
                }
                int deleted = getContentResolver().delete(uri, null, null);
                if (deleted > 0) {
                    uriRegistry.remove(uriKey);
                    return true;
                }
            } catch (SecurityException ignored) {
                // Scoped storage may require system delete confirmation on some URIs
            } catch (Exception ignored) {
            }
            return false;
        }

        @JavascriptInterface
        public void showToast(String message) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show());
        }
    }
}
