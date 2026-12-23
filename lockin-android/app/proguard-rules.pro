# Keep kotlinx.serialization models & companion sync DTOs
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class * {
    public static ** serializer(...);
}
-keep class com.lockin.studyguard.data.** { *; }
