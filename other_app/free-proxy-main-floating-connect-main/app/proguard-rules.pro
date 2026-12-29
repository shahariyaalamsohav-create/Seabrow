# kotlinx.serialization —— 保留 @Serializable 类生成的序列化器与枚举
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class tech.xvanturing.freeproxy.**$$serializer { *; }
-keepclassmembers class tech.xvanturing.freeproxy.** {
    *** Companion;
}
-keepclasseswithmembers class tech.xvanturing.freeproxy.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep @Serializable models & enums so R8 release builds never break DataStore JSON persistence
-keep class tech.xvanturing.freeproxy.hotreader.MailApiProvider { *; }
-keep class tech.xvanturing.freeproxy.hotreader.MailApiMode { *; }
-keep class tech.xvanturing.freeproxy.hotreader.MailFilterType { *; }
-keep class tech.xvanturing.freeproxy.hotreader.MailAccount { *; }
-keep class tech.xvanturing.freeproxy.hotreader.HotReaderPreferences { *; }
-keep class tech.xvanturing.freeproxy.mtool.** { *; }
-keep class tech.xvanturing.freeproxy.data.model.** { *; }
-keepclassmembers enum tech.xvanturing.freeproxy.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
