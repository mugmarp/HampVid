# Proguard rules for HampVid
-keepattributes *Annotation*,InnerClasses,Signature
-dontwarn org.mozilla.javascript.**
-keepclassmembers class com.hamp.vid.ui.navigation.** { *; }
