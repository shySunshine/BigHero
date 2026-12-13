# Keep Kotlinx Serialization generated serializers & companion objects
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.bighero.android.model.**$$serializer { *; }
-keepclassmembers class com.bighero.android.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.bighero.android.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Android WebView / WebKit reflection bridges
-keep class androidx.webkit.** { *; }
-keep class com.bighero.android.web.KeepAliveWebView { *; }

# Keep Android entry points & multi-process AIDL slot services
-keep class com.bighero.android.BigHeroApplication { *; }
-keep class com.bighero.android.MainActivity { *; }
-keep class com.bighero.android.service.KeepAliveService { *; }
-keep class com.bighero.android.slot.** { *; }
