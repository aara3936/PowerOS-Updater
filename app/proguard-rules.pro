# Keep generic signatures and annotations for Gson serialization/deserialization
-keepattributes Signature, *Annotation*, EnclosingMethod, InnerClasses

# Native Security Bridge & JNI
-keepclasseswithmembernames class * {
    native <methods>;
}
-keep class com.example.core.security.NativeSecurityBridge { *; }

# Keep all @Keep annotated classes and members
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
    @com.google.gson.annotations.SerializedName <fields>;
}

# Gson Models & Updater Package
-keep class com.example.core.model.** { *; }
-keep class com.example.updater.** { *; }
-keep class com.example.viewmodel.** { *; }
-keep class com.google.gson.** { *; }
-keep class sun.misc.Unsafe { *; }

# Keep Activity & Receiver & Service & Worker
-keep class com.example.MainActivity { *; }
-keep class com.example.core.receiver.OtaSyncReceiver { *; }
-keep class com.example.core.service.OtaDownloadService { *; }
-keep class com.example.core.worker.OtaCheckWorker { *; }

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**

# Coroutines & StateFlow
-keep class kotlinx.coroutines.** { *; }