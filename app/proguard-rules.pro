-dontobfuscate

-keep,allowoptimization class eu.kanade.**
-keep,allowoptimization class tachiyomi.**
-keep,allowoptimization class mihon.**

# CarouselAnimeSource extension API must keep its exact binary shape in release builds.
# Without this R8 inlines/removes getters, default-arg constructors and companion accessors
# used by extensions, so extension loading fails with NoSuchMethodError and the app never
# marks the installed extension as installed.
-keep class eu.kanade.tachiyomi.animesource.CarouselAnimeSource { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselConfig { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselRailAction { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselRailAction$Companion { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselExtensionAction { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselSection { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselFeedItem { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselFollowedProfile { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselMutedChannel { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselPage { *; }

# Keep common dependencies used in extensions
-keep,allowoptimization class androidx.preference.** { public protected *; }
-keep,allowoptimization class android.content.** { *; }
-keep,allowoptimization class uy.kohesive.injekt.** { public protected *; }
-keep,allowoptimization class android.test.base.** { *; }
-keep,allowoptimization class kotlin.** { public protected *; }
-keep,allowoptimization class kotlinx.coroutines.** { public protected *; }
-keep,allowoptimization class kotlinx.serialization.** { public protected *; }
-keep,allowoptimization class okhttp3.** { public protected *; }
-keep,allowoptimization class okio.** { public protected *; }
-keep,allowoptimization class com.squareup.zstd.** { public protected *; }
-keep,allowoptimization class org.jsoup.** { public protected *; }
-keep,allowoptimization class rx.** { public protected *; }
-keep,allowoptimization class com.dokar.quickjs.** { public protected *; }
# LuaJ instantiates package-private helper classes reflectively (Bit32Lib$Bit32LibV),
# so keep every member, not only public/protected ones.
-keep class org.luaj.** { *; }
-dontwarn javax.script.**
-dontwarn org.apache.bcel.**
-dontwarn android.hardware.fingerprint.FingerprintManager$AuthenticationCallback
-keepclassmembers class eu.kanade.tachiyomi.novelplugin.runtime.ShosetsuPluginRuntime$* { public *; }
-keep,allowoptimization class uy.kohesive.injekt.** { public protected *; }
-keep,allowoptimization class is.xyz.mpv.** { public protected *; }
# libmpv's JNI resolves MPV fields and private event callbacks by name.
-keep class is.xyz.mpv.** { *; }
-keep,allowoptimization class com.arthenica.** { public protected *; }

# From extensions-lib
# Extensions catch HttpException and read its `code` (compiled to getCode()I). If R8 removes or
# rewrites the getter, a normal HTTP error in an extension becomes a NoSuchMethodError that kills
# the app instead of letting the extension handle the error.
-keep class eu.kanade.tachiyomi.network.HttpException { *; }
-keep,allowoptimization class eu.kanade.tachiyomi.network.interceptor.RateLimitInterceptorKt { public protected *; }
-keep,allowoptimization class eu.kanade.tachiyomi.network.interceptor.SpecificHostRateLimitInterceptorKt { public protected *; }
-keep,allowoptimization class eu.kanade.tachiyomi.network.NetworkHelper { public protected *; }
-keep,allowoptimization class eu.kanade.tachiyomi.network.OkHttpExtensionsKt { public protected *; }
-keep,allowoptimization class eu.kanade.tachiyomi.network.RequestsKt { public protected *; }
-keep,allowoptimization class eu.kanade.tachiyomi.AppInfo { public protected *; }
-keep,allowoptimization class eu.kanade.tachiyomi.torrentutils.** { public protected *; }

##---------------Begin: proguard configuration for RxJava 1.x  ----------
-dontwarn sun.misc.**

-keepclassmembers class rx.internal.util.unsafe.*ArrayQueue*Field* {
   long producerIndex;
   long consumerIndex;
}

-keepclassmembers class rx.internal.util.unsafe.BaseLinkedQueueProducerNodeRef {
    rx.internal.util.atomic.LinkedQueueNode producerNode;
}

-keepclassmembers class rx.internal.util.unsafe.BaseLinkedQueueConsumerNodeRef {
    rx.internal.util.atomic.LinkedQueueNode consumerNode;
}

-dontnote rx.internal.util.PlatformDependent
##---------------End: proguard configuration for RxJava 1.x  ----------

##---------------Begin: proguard configuration for okhttp  ----------
-keepclasseswithmembers class okhttp3.MultipartBody$Builder { *; }
##---------------End: proguard configuration for okhttp  ----------

##---------------Begin: proguard configuration for kotlinx.serialization  ----------
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.** # core serialization annotations

# kotlinx-serialization-json specific. Add this if you have java.lang.NoClassDefFoundError kotlinx.serialization.json.JsonObjectSerializer
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class eu.kanade.**$$serializer { *; }
-keepclassmembers class eu.kanade.** {
    *** Companion;
}
-keepclasseswithmembers class eu.kanade.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep class kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.** {
    <methods>;
}
##---------------End: proguard configuration for kotlinx.serialization  ----------

# XmlUtil
-keep public enum nl.adaptivity.xmlutil.EventType { *; }

# Standalone APK generation
-keep,allowoptimization class com.reandroid.** { *; }
-keep,allowoptimization class com.android.apksig.** { *; }

# TorrServer: its native library calls back into TorrServer.onLogMessage, so R8 must not strip it.
-keep class xyz.secozzi.torrserver.** { *; }

# Google Drive cloud sync (reflective Jackson factories and Google API client models)
-keep,allowoptimization class com.google.api.** { *; }
-keep,allowoptimization class com.google.oauth.** { *; }
-keep,allowoptimization class com.fasterxml.jackson.** { *; }
-dontwarn com.google.api.**
-dontwarn com.fasterxml.jackson.**
-dontwarn org.joda.time.**

# WebRTC calls its classes from native code, and those of JNI Zero as soon as it loads
-keep class org.webrtc.** { *; }
-keep class org.jni_zero.** { *; }

# WorkManager instantiates its Room database implementation by reflection; R8 9.5 strips the
# constructor without this rule, crashing startup with NoSuchMethodException.
-keep class androidx.work.impl.WorkDatabase_Impl { *; }

# ML Kit discovers its component registrars by reflection; R8 9.5 strips their constructors.
-keep class * implements com.google.firebase.components.ComponentRegistrar { *; }

# Optional platform/dependency APIs that R8 flags as missing on Android.
-dontwarn androidx.window.extensions.**
-dontwarn androidx.window.sidecar.**
-dontwarn javax.naming.**
-dontwarn org.ietf.jgss.**
-dontwarn org.jni_zero.**
-dontwarn androidx.sqlite.db.SupportSQLiteCompat$Api23Impl
