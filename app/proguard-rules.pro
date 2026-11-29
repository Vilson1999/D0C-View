# R8 / ProGuard optimization rules for D0C View
# Strip verbose debug logging in release builds
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
}

-allowaccessmodification
-repackageclasses 'o'
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
