# Keep kotlinx.serialization metadata for backup models.
-keepattributes *Annotation*, InnerClasses

# readable crash traces once the mapping file is applied
-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile

-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class com.naryzach.skilog.** { kotlinx.serialization.KSerializer serializer(...); }
