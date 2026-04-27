# Moshi / Kotlin reflection
-keep class kotlin.reflect.jvm.internal.impl.** { *; }
-keep class com.squareup.moshi.** { *; }
-keepclasseswithmembers class * {
    @com.squareup.moshi.* <methods>;
}

# Retrofit
-keepattributes Signature
-keepattributes *Annotation*
-keep class retrofit2.** { *; }
-dontwarn retrofit2.**

# OkHttp / SSE
-dontwarn okhttp3.**
-dontwarn okio.**

# Hilt
-keep class dagger.hilt.** { *; }
-keep class javax.inject.** { *; }

# Keep data models
-keep class com.seoul.aiwelfare.data.model.** { *; }
-keep class com.seoul.aiwelfare.network.dto.** { *; }
