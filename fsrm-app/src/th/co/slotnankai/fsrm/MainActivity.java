package th.co.slotnankai.fsrm;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Log;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import android.Manifest;
import android.content.pm.PackageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {

    // TODO: เปลี่ยนเป็น IP/โดเมนของเซิร์ฟเวอร์ (มือถือเข้า localhost ของคอมไม่ได้)
    private static final String START_URL = "http://192.168.1.41/projects/index.php";
    private static final int REQ_FILE = 1001;
    private static final int REQ_TREE = 1002;
    private static final int REQ_CAMERA_PERM = 1003;
    private WebChromeClient.FileChooserParams pendingParams;
    private static final String UPLOAD_URL = START_URL.replace("index.php", "controllers/file_upload.php");
    private String treeTarget = "";

    private WebView web;
    private ValueCallback<Uri[]> filePathCb;
    private Uri cameraUri;
    private final Map<Long, String> openAfter = new HashMap<>();

    private final BroadcastReceiver onDownloadDone = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            long id = i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
            String mime = openAfter.remove(id);
            if (mime == null) return;
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            Uri u = dm.getUriForDownloadedFile(id);
            if (u == null) { Toast.makeText(c, "ดาวน์โหลดไม่สำเร็จ", Toast.LENGTH_SHORT).show(); return; }
            if (mime.startsWith("application/pdf") || mime.startsWith("image/")) {
                try {
                    Intent v = new Intent(Intent.ACTION_VIEW);
                    v.setDataAndType(u, mime);
                    v.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(v);
                    return;
                } catch (Exception ignored) { }
            }
            Toast.makeText(c, "ดาวน์โหลดเสร็จแล้ว (โฟลเดอร์ Downloads)", Toast.LENGTH_SHORT).show();
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        hideSystemUI();

        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setSupportMultipleWindows(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        final String host = Uri.parse(START_URL).getHost();

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (host != null && host.equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (!r.isForMainFrame()) return;
                String html = "<html><body style='font-family:sans-serif;text-align:center;padding:48px 16px;'>"
                        + "<h2>เชื่อมต่อเซิร์ฟเวอร์ไม่ได้</h2>"
                        + "<p>ตรวจสอบ Wi-Fi/อินเทอร์เน็ต แล้วลองใหม่</p>"
                        + "<button style='padding:12px 24px;font-size:16px;border:0;border-radius:8px;"
                        + "background:#ff7744;color:#fff' onclick=\"location.href='" + START_URL + "'\">ลองใหม่</button>"
                        + "</body></html>";
                v.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (filePathCb != null) filePathCb.onReceiveValue(null);
                filePathCb = cb;
                cameraUri = null;
                dbgJs("chooser open: multiple=" + (p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) + " capture=" + p.isCaptureEnabled());
            
                // ขอสิทธิ์กล้องก่อน (Android 6+) แล้วค่อยเปิดต่อใน onRequestPermissionsResult
                if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    pendingParams = p;
                    requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA_PERM);
                    return true;
                }
                launchChooser(p);
                return true;
            }
        });

        web.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void pickFolder(String currentPath) {
                treeTarget = currentPath == null ? "" : currentPath;
                runOnUiThread(() -> {
                    try {
                        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "เปิดตัวเลือกโฟลเดอร์ไม่ได้", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }, "FSRMApp");

        web.setDownloadListener((url, ua, cd, mime, len) -> {
            try {
                String name = URLUtil.guessFileName(url, cd, mime);
                DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
                r.addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url));
                r.addRequestHeader("User-Agent", ua);
                r.setMimeType(mime);
                r.setTitle(name);
                r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                long id = dm.enqueue(r);
                openAfter.put(id, mime == null ? "" : mime);
                Toast.makeText(this, "กำลังดาวน์โหลด: " + name, Toast.LENGTH_SHORT).show();
                String cur = web.getUrl();
                if ((cur == null || cur.equals("about:blank")) && web.canGoBack()) web.goBack();
            } catch (Exception e) {
                Toast.makeText(this, "ดาวน์โหลดไม่สำเร็จ", Toast.LENGTH_SHORT).show();
            }
        });

        IntentFilter f = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(onDownloadDone, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(onDownloadDone, f);

        if (b != null) web.restoreState(b); else web.loadUrl(START_URL);
    }

    private void launchChooser(WebChromeClient.FileChooserParams p) {
    Intent camera = null;
    try {
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_" + System.currentTimeMillis() + ".jpg");
        cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        cameraUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
        camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        camera.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
    } catch (Exception e) {
        camera = null;
        Log.e("FSRM", "camera intent error: " + e.getMessage());
    }

    try {
        if (p.isCaptureEnabled() && camera != null) {
            startActivityForResult(camera, REQ_FILE);
        } else {
            Intent contentIntent = p.createIntent();
            contentIntent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            Intent chooser = Intent.createChooser(contentIntent, "เลือกไฟล์");
            if (camera != null) {
                chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{camera});
            }
            startActivityForResult(chooser, REQ_FILE);
        }
    } catch (Exception e) {
        Log.e("FSRM", "launch chooser error: " + e.getMessage());
        if (filePathCb != null) filePathCb.onReceiveValue(null);
        filePathCb = null;
        Toast.makeText(this, "เปิดกล้อง/ตัวเลือกไฟล์ไม่ได้", Toast.LENGTH_SHORT).show();
    }
}

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_CAMERA_PERM) return;
        WebChromeClient.FileChooserParams p = pendingParams;
        pendingParams = null;
        if (filePathCb == null || p == null) return;
    
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (!granted) {
            Toast.makeText(this, "ต้องอนุญาตการใช้กล้องเพื่อถ่ายรูป", Toast.LENGTH_LONG).show();
            if (p.isCaptureEnabled()) {          // กดปุ่ม Take Photo แต่ไม่อนุญาต: ยกเลิก
                filePathCb.onReceiveValue(null);
                filePathCb = null;
                return;
            }
        }
        launchChooser(p);                         // Upload Files ปกติ: เปิดต่อได้แม้ไม่ให้สิทธิ์กล้อง
    }

    // แปลง Content URI เป็นไฟล์ Cache จริงเพื่อป้องกันอาการ size=0 bytes
    private Uri resolveToLocalUri(Uri uri) {
        if (uri == null) return null;
        if ("file".equalsIgnoreCase(uri.getScheme())) return uri;

        try (InputStream inputStream = getContentResolver().openInputStream(uri)) {
            if (inputStream == null) return uri;

            File tempFile = new File(getCacheDir(), "upload_" + System.currentTimeMillis() + "_" + (int)(Math.random()*1000) + ".jpg");
            try (FileOutputStream outputStream = new FileOutputStream(tempFile)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = inputStream.read(buffer)) != -1) {
                    outputStream.write(buffer, 0, read);
                }
                outputStream.flush();
            }

            if (tempFile.length() > 0) {
                return Uri.fromFile(tempFile);
            }
        } catch (Exception e) {
            Log.e("FSRM", "resolveUri error: " + e.getMessage());
        }
        return uri;
    }

    @Override
        protected void onActivityResult(int requestCode, int resultCode, Intent data) {
            super.onActivityResult(requestCode, resultCode, data);
        
            if (requestCode == REQ_FILE) {
                if (filePathCb == null) return;
        
                Uri[] results = null;
        
                if (resultCode == RESULT_OK) {
                    // 1. ถ้าถ่ายรูปจากกล้อง
                    if (data == null || (data.getData() == null && data.getClipData() == null)) {
                        if (cameraUri != null) {
                            results = new Uri[]{ resolveToLocalUri(cameraUri) };
                        }
                    } else {
                        // 2. ถ้าเลือกจากแกลเลอรีหลายรูป (ClipData)
                        if (data.getClipData() != null) {
                            int count = data.getClipData().getItemCount();
                            results = new Uri[count];
                            for (int i = 0; i < count; i++) {
                                results[i] = resolveToLocalUri(data.getClipData().getItemAt(i).getUri());
                            }
                        }
                        // 3. ถ้าเลือกรูปเดียว (getData)
                        else if (data.getData() != null) {
                            results = new Uri[]{ resolveToLocalUri(data.getData()) };
                        }
                    }
                }
        
                // ยกเลิก/ไม่ได้ถ่าย: ลบแถวขยะที่ insert ไว้ใน MediaStore
                // (กรณีเลือกจากแกลเลอรี ก็ลบแถวกล้องที่ไม่ได้ใช้ทิ้งเช่นกัน)
                boolean usedCamera = results != null && cameraUri != null
                        && (data == null || (data.getData() == null && data.getClipData() == null));
                if (!usedCamera && cameraUri != null) {
                    try { getContentResolver().delete(cameraUri, null, null); } catch (Exception ignored) { }
                }
                cameraUri = null;
        
                filePathCb.onReceiveValue(results);
                filePathCb = null;
            } else if (requestCode == REQ_TREE && resultCode == RESULT_OK && data != null && data.getData() != null) {
                final Uri tree = data.getData();
                final String target = treeTarget;
                treeTarget = "";
                new Thread(() -> uploadTree(tree, target)).start();
            }
        }
        

        // ส่งข้อความดีบักไปแสดงในแผง 🐞 ของหน้าเว็บ (และ logcat)
    private void dbgJs(String msg) {
        Log.d("FSRM", msg);
        final String safe = msg.replace("\\", "").replace("'", "").replace("\n", " ");
        if (web != null) web.post(() -> web.evaluateJavascript("window.dbg&&dbg('[app] " + safe + "')", null));
    }

    // ===== อัปโหลดทั้งโฟลเดอร์ (native picker) =====
    private static class Item { Uri uri; String rel; long size; }

    private String displayName(Uri doc) {
        try (Cursor c = getContentResolver().query(doc,
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) { }
        return "folder";
    }

    private void collect(Uri tree, String docId, String prefix, List<Item> out) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        try (Cursor c = getContentResolver().query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE}, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    collect(tree, id, prefix + name + "/", out);
                } else {
                    Item it = new Item();
                    it.uri = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                    it.rel = prefix + name;
                    it.size = c.isNull(3) ? 0 : c.getLong(3);
                    out.add(it);
                }
            }
        }
    }
    

    private void js(String code) {
        runOnUiThread(() -> web.evaluateJavascript(code, null));
    }

    private void uploadTree(Uri tree, String target) {
        try {
            String rootId = DocumentsContract.getTreeDocumentId(tree);
            String rootName = displayName(DocumentsContract.buildDocumentUriUsingTree(tree, rootId));
            List<Item> items = new ArrayList<>();
            collect(tree, rootId, rootName + "/", items);

            if (items.isEmpty()) {
                runOnUiThread(() -> Toast.makeText(this, "โฟลเดอร์นี้ไม่มีไฟล์", Toast.LENGTH_SHORT).show());
                return;
            }

            final int total = items.size();
            dbgJs("folder picked: " + total + " file(s)");
            int done = 0, uploaded = 0, i = 0;
            JSONArray errors = new JSONArray();
            js("window.fsrmFolderProgress&&window.fsrmFolderProgress(0," + total + ")");

            while (i < total) {
                List<Item> batch = new ArrayList<>();
                long bytes = 0;
                while (i < total && batch.size() < 10
                        && (batch.isEmpty() || bytes + items.get(i).size <= 6L * 1024 * 1024)) {
                    bytes += items.get(i).size;
                    batch.add(items.get(i++));
                }
                try {
                    JSONObject r = postBatch(batch, target);
                    uploaded += r.optInt("uploaded", 0);
                    if (r.has("error")) errors.put(r.getString("error"));
                    JSONArray e = r.optJSONArray("errors");
                    if (e != null) for (int k = 0; k < e.length(); k++) errors.put(e.get(k));
                } catch (Exception ex) {
                    errors.put(batch.get(0).rel + ": " + ex.getMessage());
                    dbgJs("folder batch failed: " + ex.getMessage());
                }
                done += batch.size();
                js("window.fsrmFolderProgress&&window.fsrmFolderProgress(" + done + "," + total + ")");
            }
            js("window.fsrmFolderDone&&window.fsrmFolderDone(" + uploaded + "," + total + "," + errors + ")");
        } catch (Exception e) {
            runOnUiThread(() -> Toast.makeText(this, "อัปโหลดโฟลเดอร์ไม่สำเร็จ", Toast.LENGTH_LONG).show());
        }
    }

    private static void writeStr(OutputStream out, String s) throws IOException {
        out.write(s.getBytes("UTF-8"));
    }

    private static void writeField(OutputStream out, String boundary, String name, String value) throws IOException {
        writeStr(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n");
    }

    private JSONObject postBatch(List<Item> batch, String target) throws Exception {
        String boundary = "----FSRM" + System.currentTimeMillis();
        HttpURLConnection con = (HttpURLConnection) new URL(UPLOAD_URL).openConnection();
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setChunkedStreamingMode(64 * 1024);
        con.setConnectTimeout(15000);
        con.setReadTimeout(180000);
        con.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        String cookie = CookieManager.getInstance().getCookie(UPLOAD_URL);
        if (cookie != null) con.setRequestProperty("Cookie", cookie);

        try (OutputStream out = new BufferedOutputStream(con.getOutputStream())) {
            writeField(out, boundary, "path", target);
            for (Item it : batch) writeField(out, boundary, "file_paths[]", it.rel);
            byte[] buf = new byte[64 * 1024];
            for (Item it : batch) {
                String fname = it.rel.substring(it.rel.lastIndexOf('/') + 1).replace("\"", "_");
                writeStr(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"files[]\"; filename=\""
                        + fname + "\"\r\nContent-Type: application/octet-stream\r\n\r\n");
                try (InputStream in = getContentResolver().openInputStream(it.uri)) {
                    int n;
                    while (in != null && (n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                writeStr(out, "\r\n");
            }
            writeStr(out, "--" + boundary + "--\r\n");
        }

        int code = con.getResponseCode();
        InputStream is = code >= 400 ? con.getErrorStream() : con.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        if (is != null) {
            byte[] b = new byte[8192];
            int n;
            while ((n = is.read(b)) > 0) bos.write(b, 0, n);
        }
        con.disconnect();
        try {
            return new JSONObject(bos.toString("UTF-8"));
        } catch (Exception e) {
            throw new IOException("Server " + code);
        }
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript(
            "(function(){return (typeof currentPath!=='undefined' && currentPath) ? 1 : 0;})()",
            val -> {
                if ("1".equals(val)) {
                    web.evaluateJavascript("document.getElementById('btn-up').click();", null);
                } else if (web.canGoBack()) {
                    web.goBack();
                } else {
                    finish();
                }
            });
    }

    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); }
    @Override protected void onResume() { super.onResume(); web.onResume(); }
    @Override protected void onPause() { web.onPause(); CookieManager.getInstance().flush(); super.onPause(); }
    @Override protected void onDestroy() {
        try { unregisterReceiver(onDownloadDone); } catch (Exception ignored) { }
        web.destroy();
        super.onDestroy();
    }
    private void hideSystemUI() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_FULLSCREEN
        );
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemUI();
        }
    }
}
