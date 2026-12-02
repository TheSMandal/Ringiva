# PJSIP / pjsua2 JNI bindings and native methods
-keep class org.pjsip.pjsua2.** { *; }
-keepclassmembers class org.pjsip.pjsua2.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Room & SQLite
-keep class androidx.room.** { *; }
-dontwarn androidx.room.**

# Moshi & Retrofit Models
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class com.example.data.entity.** { *; }
-keep class com.example.sip.** { *; }

