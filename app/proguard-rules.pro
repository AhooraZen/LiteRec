# Keep Rust JNI entry class and native methods intact
-keep class com.ahoura.literec.core.NativeCore {
    native <methods>;
    public static boolean isNativeLoaded();
}

-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep enum values for SharedPreferences serialization
-keepclassmembers enum com.ahoura.literec.config.* {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Preserve line numbers for readable crash reports
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
