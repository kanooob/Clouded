# Preserve line numbers for crash diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.example.**$$serializer { *; }
-keepclassmembers class com.example.** {
    *** Companion;
}
-keepclasseswithmembers class com.example.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room entities and database
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# IPC contract & exported components
-keep class com.example.ipc.BackupVaultContract { *; }
-keep class com.example.ipc.BackupBridgeActivity { *; }
-keep class com.example.ipc.BackupDepositReceiver { *; }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# SMBJ (SMB2/3) & BouncyCastle
-keep class com.hierynomus.** { *; }
-dontwarn com.hierynomus.**
-dontwarn net.engio.mbassy.**

# EMC NFSv3 client
-keep class com.emc.ecs.nfsclient.** { *; }
-dontwarn com.emc.ecs.nfsclient.**
-dontwarn org.slf4j.**
-dontwarn org.apache.commons.**

# AndroidX Biometric
-keep class androidx.biometric.** { *; }
