# CaveFM R8 / ProGuard rules for minified release APKs (BE-11)
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# Kotlinx Serialization
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.cavefm.**$$serializer { *; }
-keepclassmembers class com.cavefm.** {
    *** Companion;
}
-keepclasseswithmembers class com.cavefm.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room Database, Entities & DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class com.cavefm.data.db.** { *; }
-keep @androidx.room.Dao interface com.cavefm.data.db.** { *; }

# Android Manifest entry points
-keep class com.cavefm.CaveFmApp { *; }
-keep class com.cavefm.MainActivity { *; }
-keep class com.cavefm.service.** { *; }
-keep class com.cavefm.music.CaveFmMediaListener { *; }
-keep class com.cavefm.features.CaveFmAutomationReceiver { *; }
-keep class com.cavefm.features.CaveFmTileService { *; }
-keep class com.cavefm.features.CaveFmWidgetProvider { *; }

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
