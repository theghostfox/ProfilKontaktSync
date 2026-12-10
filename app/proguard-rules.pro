# ProGuard / R8 Regeln für ProfilKontaktSync
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.github.profilkontaktsync.model.**$$serializer { *; }
-keepclassmembers class io.github.profilkontaktsync.model.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.profilkontaktsync.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
