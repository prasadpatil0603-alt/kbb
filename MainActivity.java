package com.kuberlaxmi.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.ContentValues;
import android.content.Context;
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
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_BT_PERMS = 1002;
    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private long lastBackPressTs = 0L;
    private String printerMode = "AUTO";
    private final ExecutorService printExecutor = Executors.newSingleThreadExecutor();

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);

        webView.addJavascriptInterface(new AndroidAppBridge(), "AndroidApp");
        webView.addJavascriptInterface(new AndroidPrintBridge(), "AndroidPrint");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleExternalUri(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleExternalUri(Uri.parse(url));
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(
                    WebView view,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams params
            ) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                try {
                    Intent intent = params.createIntent();
                    startActivityForResult(intent, REQ_FILE_CHOOSER);
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "File picker unavailable", Toast.LENGTH_SHORT).show();
                    return false;
                }
            }
        });

        requestBluetoothPermissionsIfNeeded();
        webView.loadUrl("file:///android_asset/index.html");
    }

    private boolean handleExternalUri(Uri uri) {
        if (uri == null) return false;
        String url = uri.toString();
        if (url.startsWith("file://") || url.startsWith("about:") || url.startsWith("data:") || url.startsWith("blob:")) {
            return false;
        }
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase() : "";
        boolean isExternal = scheme.equals("whatsapp")
                || scheme.equals("rawbt")
                || scheme.equals("intent")
                || scheme.equals("tel")
                || scheme.equals("mailto")
                || url.contains("wa.me/")
                || url.contains("api.whatsapp.com/");
        if (isExternal) {
            try {
                Intent intent;
                if (scheme.equals("intent")) {
                    intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                } else {
                    intent = new Intent(Intent.ACTION_VIEW, uri);
                }
                startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(this, "App not installed for: " + scheme, Toast.LENGTH_SHORT).show();
            }
            return true;
        }
        return false;
    }

    private void requestBluetoothPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                    || ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                        this,
                        new String[]{Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN},
                        REQ_BT_PERMS
                );
            }
        }
    }

    private void triggerSystemPrint() {
        runOnUiThread(() -> {
            try {
                PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                if (pm == null) return;
                PrintDocumentAdapter adapter = webView.createPrintDocumentAdapter("Kuberlaxmi_Receipt");
                pm.print("Kuberlaxmi_Receipt", adapter, new PrintAttributes.Builder().build());
            } catch (Exception e) {
                Toast.makeText(this, "Print error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private byte[] buildEscPosBytes(String plainText) {
        String clean = (plainText == null ? "" : plainText).replace("\u20B9", "Rs.");
        byte[] textBytes = clean.getBytes(StandardCharsets.UTF_8);
        byte[] header = new byte[]{0x1B, 0x40, 0x1B, 0x45, 0x01, 0x1B, 0x47, 0x01};
        byte[] footer = new byte[]{0x0A, 0x0A, 0x0A, 0x0A};
        byte[] out = new byte[header.length + textBytes.length + footer.length];
        System.arraycopy(header, 0, out, 0, header.length);
        System.arraycopy(textBytes, 0, out, header.length, textBytes.length);
        System.arraycopy(footer, 0, out, header.length + textBytes.length, footer.length);
        return out;
    }

    @SuppressLint("MissingPermission")
    private boolean printViaClassicBluetooth(byte[] escBytes) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                runOnUiThread(this::requestBluetoothPermissionsIfNeeded);
                return false;
            }
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) return false;

            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null || bonded.isEmpty()) return false;

            BluetoothDevice target = null;
            for (BluetoothDevice dev : bonded) {
                String name = dev.getName() != null ? dev.getName().toLowerCase() : "";
                if (name.contains("print") || name.contains("pos") || name.contains("mtp")
                        || name.contains("rpp") || name.contains("tvs") || name.contains("bt")
                        || name.contains("58") || name.contains("80") || name.contains("thermal")) {
                    target = dev;
                    break;
                }
            }
            if (target == null) {
                target = bonded.iterator().next();
            }

            try (BluetoothSocket socket = target.createRfcommSocketToServiceRecord(SPP_UUID)) {
                adapter.cancelDiscovery();
                socket.connect();
                OutputStream os = socket.getOutputStream();
                os.write(escBytes);
                os.flush();
                Thread.sleep(250);
                return true;
            }
        } catch (Exception e) {
            return false;
        }
    }

    private boolean openRawBt(byte[] escBytes) {
        try {
            String b64 = Base64.encodeToString(escBytes, Base64.NO_WRAP);
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("rawbt:base64," + b64));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private class AndroidAppBridge {
        @JavascriptInterface
        public void print() {
            triggerSystemPrint();
        }

        @JavascriptInterface
        public void saveFile(String fileName, String mimeType, String base64Data) {
            printExecutor.execute(() -> {
                try {
                    String safeName = (fileName == null || fileName.trim().isEmpty())
                            ? ("kuberlaxmi_" + System.currentTimeMillis() + ".bin")
                            : fileName.replaceAll("[^a-zA-Z0-9._-]", "_");
                    String safeMime = (mimeType == null || mimeType.trim().isEmpty())
                            ? "application/octet-stream"
                            : mimeType;
                    byte[] data = Base64.decode(base64Data, Base64.DEFAULT);

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ContentValues cv = new ContentValues();
                        cv.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                        cv.put(MediaStore.Downloads.MIME_TYPE, safeMime);
                        cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                        Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                        if (uri != null) {
                            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                                if (os != null) {
                                    os.write(data);
                                    os.flush();
                                }
                            }
                        }
                    } else {
                        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                        if (!dir.exists()) dir.mkdirs();
                        File outFile = new File(dir, safeName);
                        try (FileOutputStream fos = new FileOutputStream(outFile)) {
                            fos.write(data);
                            fos.flush();
                        }
                    }
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "Saved to Downloads: " + safeName, Toast.LENGTH_SHORT).show());
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "Save error: " + e.getMessage(), Toast.LENGTH_SHORT).show());
                }
            });
        }
    }

    private class AndroidPrintBridge {
        @JavascriptInterface
        public void setPrinterMode(String mode) {
            if (mode != null && !mode.trim().isEmpty()) {
                printerMode = mode.trim().toUpperCase();
            }
        }

        @JavascriptInterface
        public void printBluetooth(String plainText) {
            byte[] esc = buildEscPosBytes(plainText);
            printExecutor.execute(() -> {
                if (!printViaClassicBluetooth(esc)) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "Paired Bluetooth printer not connected", Toast.LENGTH_SHORT).show());
                }
            });
        }

        @JavascriptInterface
        public void printTvs(String plainText) {
            byte[] esc = buildEscPosBytes(plainText);
            printExecutor.execute(() -> {
                if (!openRawBt(esc) && !printViaClassicBluetooth(esc)) {
                    triggerSystemPrint();
                }
            });
        }

        @JavascriptInterface
        public void printEscPos(String escPosBase64) {
            printExecutor.execute(() -> {
                try {
                    byte[] esc = Base64.decode(escPosBase64, Base64.DEFAULT);
                    if (!printViaClassicBluetooth(esc) && !openRawBt(esc)) {
                        triggerSystemPrint();
                    }
                } catch (Exception e) {
                    triggerSystemPrint();
                }
            });
        }

        @JavascriptInterface
        public void printAuto(String plainText, String escPosBase64) {
            printExecutor.execute(() -> {
                byte[] esc;
                try {
                    esc = (escPosBase64 != null && !escPosBase64.isEmpty())
                            ? Base64.decode(escPosBase64, Base64.DEFAULT)
                            : buildEscPosBytes(plainText);
                } catch (Exception e) {
                    esc = buildEscPosBytes(plainText);
                }
                if ("TVS".equals(printerMode)) {
                    if (!openRawBt(esc) && !printViaClassicBluetooth(esc)) triggerSystemPrint();
                } else {
                    if (!printViaClassicBluetooth(esc) && !openRawBt(esc)) triggerSystemPrint();
                }
            });
        }

        @JavascriptInterface
        public void printText(String plainText) {
            printAuto(plainText, "");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE_CHOOSER) {
            if (filePathCallback == null) return;
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK && data != null) {
                if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                } else if (data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    results = new Uri[count];
                    for (int i = 0; i < count; i++) {
                        results[i] = data.getClipData().getItemAt(i).getUri();
                    }
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackPressTs < 2000) {
            super.onBackPressed();
        } else {
            lastBackPressTs = now;
            Toast.makeText(this, "Exit karnyasathi punha Back daba", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onDestroy() {
        printExecutor.shutdownNow();
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }
}
