# Cielo release (Play) build: R8 shrinks and optimises everything else.

# The components the manifest names. AAPT keeps these already; stating them here means a rename in
# code can't quietly strip one from the Play build.
-keep class com.fergusonconsultancy.cielo.MainActivity { <init>(); }
-keep class com.fergusonconsultancy.cielo.RainProvider { <init>(); }
-keep class com.fergusonconsultancy.cielo.Unisono { <init>(); }
-keep class com.fergusonconsultancy.cielo.RainJob { <init>(); }
-keep class com.fergusonconsultancy.cielo.SkyWidget { <init>(); }
-keep class com.fergusonconsultancy.cielo.SkyLook { <init>(); }

# Verbose and debug logging never ships to Play. Warnings and errors stay, so a crash report still reads.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# Crash reports read better with line numbers; the source file name itself is hidden.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
