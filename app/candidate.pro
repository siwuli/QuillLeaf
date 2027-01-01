# Shrink unused library code, especially the extended Material icon catalog.
# Preserve diagnostics, JavascriptInterface names and persisted Worker identities.
-dontobfuscate
-keep class cn.siwu.reader.** { *; }
-keepattributes RuntimeVisibleAnnotations
# Room reflects on generated WorkDatabase_Impl and workers may resume from disk.
-keep class androidx.work.** { *; }
-keep class androidx.room.** { *; }
