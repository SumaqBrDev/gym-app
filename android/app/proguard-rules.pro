# Keep rules for when isMinifyEnabled is turned on. R8 is off today; these protect the reflection-based paths.

# kotlinx.serialization: keep the generated serializers and companion lookups of every @Serializable class.
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions, RuntimeVisibleAnnotations
-dontnote kotlinx.serialization.**
-keepclassmembers class **$$serializer { *; }
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}

# Retrofit builds each API interface through a dynamic proxy and reads its annotations and generic types.
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-keep interface com.stratai.gym.saas.core.network.api.** { *; }

# Generated request and response models are serialized by name.
-keep class com.stratai.gym.saas.core.network.api.model.** { *; }
-keep class com.stratai.gym.saas.core.network.api.infrastructure.** { *; }

# OkHttp optional platform providers that may be absent at runtime.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
