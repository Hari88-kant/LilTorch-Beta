# Keep JNI native bridge methods and callbacks
-keepclasseswithmembernames class dev.liltorch.mobile.engine.LlamaJniEngine {
    native <methods>;
}
-keep class dev.liltorch.mobile.engine.LlamaJniEngine$TokenCallback { *; }

# Keep kotlinx.serialization models & attributes for R8 release builds
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keep,includedescriptorclasses class dev.liltorch.mobile.**$$serializer { *; }
-keepclassmembers class dev.liltorch.mobile.** {
    *** Companion;
}
-keepclasseswithmembers class dev.liltorch.mobile.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class dev.liltorch.mobile.domain.** { *; }

# Room entities and DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
