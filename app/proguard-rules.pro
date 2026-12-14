# ProGuard / R8 rules for Goony app

# Keep attributes required for runtime annotations
-keepattributes Signature, InnerClasses, EnclosingMethod
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations

# Keep WebView @JavascriptInterface bridges (HeadlessWebViewTrailerSniffer)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Room & WorkManager constructors
-keep class * extends androidx.room.RoomDatabase { void <init>(); }
-keep class * extends androidx.work.Worker
-keep class * extends androidx.work.CoroutineWorker
-keep class * extends androidx.work.ListenableWorker
-dontwarn androidx.room.**

# Media3 reflection targets (consumer ProGuard rules from media3-* handle renderers/extractors/UI)
-keepclasseswithmembers class androidx.media3.exoplayer.hls.HlsMediaSource$Factory {
    <init>(androidx.media3.datasource.DataSource$Factory);
}
-keepclasseswithmembers class androidx.media3.exoplayer.dash.DashMediaSource$Factory {
    <init>(androidx.media3.datasource.DataSource$Factory);
}
-keepclasseswithmembers class androidx.media3.exoplayer.dash.DashMediaSource$Factory {
    <init>(androidx.media3.exoplayer.dash.DashChunkSource$Factory, androidx.media3.datasource.DataSource$Factory);
}
-dontwarn androidx.media3.**

# Third-party compileOnly / JVM-only warning suppression
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.jsoup.**
-dontwarn coil.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn kotlinx.coroutines.**
