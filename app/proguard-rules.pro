-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class com.vernierweather.app.data.remote.**$$serializer { *; }
-keepclassmembers class com.vernierweather.app.data.remote.** {
    *** Companion;
}
-keepclasseswithmembers class com.vernierweather.app.data.remote.**$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class com.vernierweather.app.domain.model.**$$serializer { *; }
-keepclassmembers class com.vernierweather.app.domain.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.vernierweather.app.domain.model.**$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class com.vernierweather.app.data.provider.**$$serializer { *; }
-keepclassmembers class com.vernierweather.app.data.provider.** {
    *** Companion;
}
-keepclasseswithmembers class com.vernierweather.app.data.provider.**$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers enum com.vernierweather.app.data.provider.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

-keep,includedescriptorclasses class com.vernierweather.app.data.local.**$$serializer { *; }
-keepclassmembers class com.vernierweather.app.data.local.** {
    *** Companion;
}
-keepclasseswithmembers class com.vernierweather.app.data.local.**$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}

# Jetpack Glance AppWidget & ActionCallback (prevent R8 obfuscation from breaking updateAll)
-keep class * extends androidx.glance.appwidget.GlanceAppWidget
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver
-keep class * implements androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}

# Domain model enums & OkHttp optional TLS platforms
-keepclassmembers enum com.vernierweather.app.domain.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
