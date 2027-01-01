# kotlinx.serialization: keep generated serializers for the API DTOs.
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class dev.nullsect0r.logbook.core.sync.** { *** Companion; *** serializer(...); }
-keep,includedescriptorclasses class dev.nullsect0r.logbook.core.sync.**$$serializer { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
