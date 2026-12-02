# JavaScript-Brücke: Methoden mit @JavascriptInterface dürfen nicht umbenannt/entfernt werden.
-keepclassmembers class de.ringbuch.bridge.NativeBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
