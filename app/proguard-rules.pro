# Keep JS bridge methods
-keepclassmembers class com.moduleforge.app.web.NativeBridge {
    public *;
}
-keepattributes JavascriptInterface
