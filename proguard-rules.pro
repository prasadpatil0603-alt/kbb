# Keep WebView JS bridge methods intact
-keepclassmembers class com.kuberlaxmi.app.MainActivity$AndroidAppBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class com.kuberlaxmi.app.MainActivity$AndroidPrintBridge {
    @android.webkit.JavascriptInterface <methods>;
}
