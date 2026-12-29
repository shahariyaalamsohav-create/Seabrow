# Preserve annotations, generics, and inner classes needed by reflection & serialization
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable

# Embedded FOSS Browser classes (XML-inflated views, preferences, fragments, JS bridge)
-keep class de.baumann.browser.** { *; }

# Keep @JavascriptInterface methods across both packages
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class tech.xvanturing.freeproxy.browser.UserscriptManager$JsBridge { *; }

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class tech.xvanturing.freeproxy.data.model.**$$serializer { *; }
-keepclassmembers class tech.xvanturing.freeproxy.data.model.** {
    *** Companion;
}
-keepclasseswithmembers class tech.xvanturing.freeproxy.data.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class tech.xvanturing.freeproxy.hotreader.**$$serializer { *; }
-keepclassmembers class tech.xvanturing.freeproxy.hotreader.** {
    *** Companion;
}
-keepclasseswithmembers class tech.xvanturing.freeproxy.hotreader.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class tech.xvanturing.freeproxy.browser.**$$serializer { *; }

# Firebase Realtime Database reflection-based mapping
-keepattributes Signature
-keepclassmembers class com.google.firebase.** { *; }

# Services / receivers / activities referenced from AndroidManifest.xml
-keep class tech.xvanturing.freeproxy.vpn.** { *; }
-keep class tech.xvanturing.freeproxy.hotreader.HotReaderService { *; }

# Silence harmless warnings for optional AndroidX / OkHttp / JavaX APIs
-dontwarn androidx.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**