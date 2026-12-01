# WAFA RadioLink ProGuard rules.
# Minify is currently disabled (see app/build.gradle.kts); these rules apply
# if it is enabled later.
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
