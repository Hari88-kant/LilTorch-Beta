# Keep JNI native bridge methods and callbacks
-keepclasseswithmembernames class dev.liltorch.mobile.engine.LlamaJniEngine {
    native <methods>;
}
-keep class dev.liltorch.mobile.engine.LlamaJniEngine$TokenCallback { *; }

# Keep kotlinx.serialization models
-keepattributes *Annotation*, InnerClasses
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

# Room entities
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
