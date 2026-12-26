# Keep generic signatures and annotations for Gson serialization/deserialization
-keepattributes Signature, *Annotation*, EnclosingMethod, InnerClasses

# Keep all @Keep annotated classes and members
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
    @com.google.gson.annotations.SerializedName <fields>;
}

# Keep Admin models & networking classes
-keep class com.poweros.admin.** { *; }
-keep class com.google.gson.** { *; }
-keep class sun.misc.Unsafe { *; }

# Jetpack Compose
-keep class androidx.compose.** { *; }

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**

# Coroutines
-keep class kotlinx.coroutines.** { *; }
