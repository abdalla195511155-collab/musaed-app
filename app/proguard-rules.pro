# Keep kotlinx.serialization generated serializers.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class dev.musaed.app.** {
    *** Companion;
}
-keepclasseswithmembers class dev.musaed.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
