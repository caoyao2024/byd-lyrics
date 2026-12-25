# Keep readable stack traces for CrashLogger diagnostics on BYD head units
-keepattributes SourceFile,LineNumberTable

# Keep app package classes (small footprint, ensures zero reflection/Binder/View inflation regressions)
-keep class com.dilink.floatinglyrics.** { *; }

# Keep custom View constructors for XML inflation
-keepclasseswithmembers class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# Keep Binder / AIDL subclasses intact
-keep class * extends android.os.Binder { *; }

# Suppress harmless R8 warnings for hidden Android framework APIs accessed via reflection
-dontwarn android.os.SystemProperties
