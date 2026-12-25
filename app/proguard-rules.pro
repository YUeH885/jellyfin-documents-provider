-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keep class org.jellyfin.sdk.model.** { *; }

-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn com.google.errorprone.annotations.**

-keep @io.objectbox.annotation.Entity class arne.jellyfindocumentsprovider.** { *; }
-keep class arne.jellyfindocumentsprovider.vfs.CacheChunksConverter { *; }
-keep class io.objectbox.** { *; }
