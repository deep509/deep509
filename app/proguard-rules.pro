# Keep OkHttp and VoxPilot models safe if minify is later enabled
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class com.deep509.voxpilot.core.** { *; }
