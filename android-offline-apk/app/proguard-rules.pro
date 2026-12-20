# Keep Kotlin JavaScript bridge methods exposed to WebView
-keep class com.airspacepro.atc.AndroidTtsBridge { *; }
-keepclassmembers class com.airspacepro.atc.AndroidTtsBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
-keepattributes *Annotation*
