# Keep app classes invoked via XML or reflection minimal
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class app.cnctv.data.model.** { *; }
-keep class app.cnctv.player.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
