# Switchboard ProGuard Rules

# Keep Kotlin serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.garfiec.librechat.**$$serializer { *; }
-keepclassmembers class com.garfiec.librechat.** { *** Companion; }
-keepclasseswithmembers class com.garfiec.librechat.** { kotlinx.serialization.KSerializer serializer(...); }

# Keep Ktor
-keep class io.ktor.** { *; }
-dontwarn io.ktor.**

# Keep Room entities
-keep class com.garfiec.librechat.core.data.db.entity.** { *; }

# Koin - keep ViewModel constructors for reflection-based instantiation
-keep class * extends androidx.lifecycle.ViewModel { <init>(...); }

# Server certificate trust (core/network). X509TrustManagerExtensions finds this method by
# reflection; without it OkHttp's chain cleaner can't see the anchors trusted in the app.
-keepclassmembers class com.garfiec.librechat.core.network.client.AppTrustManager {
    public java.util.List checkServerTrusted(java.security.cert.X509Certificate[], java.lang.String, java.lang.String);
}
# certificateProblem() and classifyFailure() read these by class name.
-keepnames class com.garfiec.librechat.core.common.result.CertificateRejectedException
-keepnames class com.garfiec.librechat.core.network.client.CertificateChangeException
-keepnames class * extends com.garfiec.librechat.core.network.client.CertificateChangeException
