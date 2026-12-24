# Proguard / R8 rules for HampVid
-keepattributes *Annotation*,InnerClasses,Signature,Exceptions,EnclosingMethod
-keep class com.hamp.vid.ui.navigation.** { *; }
-keepclassmembers class com.hamp.vid.ui.navigation.** { *; }
-keep class com.hamp.vid.data.cloud.** { *; }

# Keep Kotlin Serialization companions and generated serializers
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers class **$Companion {
    *** serializer(...);
}
-keepclassmembers class * implements kotlinx.serialization.KSerializer {
    *** INSTANCE;
}

# Keep Mozilla Rhino runtime reflection classes used for native cipher & BotGuard execution
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.w3c.dom.**

# Keep Room database & manifest service/receiver classes
-keep class * extends androidx.room.RoomDatabase
-keep class com.hamp.vid.data.download.NativeDownloadService { *; }
-keep class com.hamp.vid.data.download.DownloadControlReceiver { *; }
-keep class androidx.credentials.playservices.** { *; }

# Keep headless BotGuard WebView JavaScript bridge methods
-keepattributes JavascriptInterface
-keepclassmembers class com.hamp.vid.data.innertube.WebViewBotGuardPoTokenProvider$BotGuardBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
