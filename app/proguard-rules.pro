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

-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    public static void checkNotNullParameter(java.lang.Object, java.lang.String);
    public static void checkNotNullExpressionValue(java.lang.Object, java.lang.String);
    public static void checkExpressionValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkParameterIsNotNull(java.lang.Object, java.lang.String);
    public static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkFieldIsNotNull(java.lang.Object, java.lang.String);
}

-allowaccessmodification
-repackageclasses 'o'
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve ComponentRegistrar constructors/methods used via reflection by ML Kit ComponentDiscovery
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
    *;
}

# Preserve bundled ML Kit Text Recognition & VisionKit OCR JNI/reflection entry points
-keep class com.google.mlkit.vision.text.bundled.common.BundledTextRecognizerCreator { *; }
-keep class com.google.android.gms.dynamite.descriptors.com.google.mlkit.** { *; }
-keep class com.google.android.libraries.vision.visionkit.pipeline.** { *; }
-keep @com.google.android.apps.common.proguard.UsedBy* class * { *; }
-keepclassmembers class * {
    @com.google.android.apps.common.proguard.UsedBy* *;
}
-dontwarn com.google.android.datatransport.**
-dontwarn com.google.mlkit.**
