# Keep kotlinx.serialization DTOs
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class com.horadoremedio.app.data.remote.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.horadoremedio.app.update.** {
    kotlinx.serialization.KSerializer serializer(...);
}
