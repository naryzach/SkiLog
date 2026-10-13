# Keep kotlinx.serialization metadata for backup models.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class com.ryang.skilog.** { kotlinx.serialization.KSerializer serializer(...); }
