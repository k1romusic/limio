# Keep libtorrent4j JNI bridges
-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**

# Keep Media3 + Jellyfin FFmpeg JNI decoder classes
-keep class androidx.media3.** { *; }
-keep class org.jellyfin.media3.** { *; }
-dontwarn org.jellyfin.media3.**

# Keep Coil image loader & OkHttp fetchers intact under R8
-keep class coil.** { *; }
-dontwarn coil.**

# OkHttp / Conscrypt warnings
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
