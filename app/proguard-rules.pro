# VaultMint R8 / ProGuard rules

# Preserve line numbers and SourceFile for crash stack traces without leaking original file names
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Kotlin & Coroutines / Serialization
-keepattributes *Annotation*,InnerClasses,Signature,EnclosingMethod
-keepclassmembers class kotlinx.serialization.json.** { *; }
-keep,includedescriptorclasses class com.example.**$$serializer { *; }
-keepclassmembers class com.example.** {
    *** Companion;
}
-keepclasseswithmembers class com.example.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.example.** { *; }
-keep class com.example.data.models.** { *; }
-keep class com.example.core.crypto.** { *; }
-keep class com.example.core.backup.** { *; }

# Room & SQLCipher
-keep class net.zetetic.** { *; }
-dontwarn net.zetetic.**
-keep class * extends androidx.room.RoomDatabase {
    <init>(...);
    *;
}
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class com.example.core.database.** { *; }
-dontwarn androidx.room.paging.**

# Retrofit & Moshi (Google Drive REST client)
-keepattributes Signature,Exceptions
-keep interface com.example.core.backup.GoogleDriveRestApi { *; }
-keep @com.squareup.moshi.JsonClass class * { *; }
-keep class com.example.core.backup.DriveFileItem { *; }
-keep class com.example.core.backup.DriveFileListResponse { *; }
-keep class com.example.core.backup.DriveUploadResponse { *; }
-keep class com.example.core.backup.*JsonAdapter { *; }
-keep class com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn retrofit2.**

# BouncyCastle (Argon2id + AES/GCM providers)
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# Google Play Services Auth & ML Kit Barcode Scanning
-keep class com.google.android.gms.auth.** { *; }
-keep class com.google.android.gms.common.** { *; }
-keep class com.google.mlkit.vision.barcode.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# ZXing QR Code generation & AndroidX Credentials / Autofill
-keep class com.google.zxing.** { *; }
-keep class androidx.credentials.** { *; }
-keep class androidx.autofill.** { *; }
-dontwarn androidx.credentials.**
