# INERT while minifyEnabled is false in app/build.gradle (1.0.0 ships unminified,
# B10 decision). These rules do nothing today - do not rely on them for shrinking
# or obfuscation. They only take effect if minify is ever enabled, which requires
# narrow keeps plus a full gate rerun on the minified artefact.
# Keep everything - no obfuscation, no shrinking
-dontobfuscate
-dontoptimize
-keepattributes *Annotation*, SourceFile, LineNumberTable

# Keep ALL classes & members (methods, fields)
-keep class ps.reso.instaeclipse.** { *; }

# Keep everything related to Xposed API
-keep class de.robv.android.xposed.** { *; }

# Keep reflection / DexKit-accessed symbols
-keep class * {
    public protected *;
}

# Keep any dynamically called methods (like URI matchers)
-keepclassmembers class * {
    *** get*();
    void set*(***);
}

# Avoid warnings from missing Android APIs
-dontwarn android.support.**
-dontwarn androidx.**
-dontwarn com.android.**
-dontwarn org.lsposed.**
# Suppress missing javax.lang.model warnings
-dontwarn javax.lang.model.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn org.checkerframework.**


# keep GSON serialized classes
-keep class * implements com.google.gson.JsonDeserializer { *; }
-keep class * implements com.google.gson.JsonSerializer { *; }
