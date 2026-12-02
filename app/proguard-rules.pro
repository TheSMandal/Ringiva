# PJSIP / pjsua2 JNI bindings and native methods
-keep class org.pjsip.pjsua2.** { *; }
-keepclassmembers class org.pjsip.pjsua2.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# App entry points (manifest components — kept explicitly so R8 can
# never drop the launcher activity, the app class, a call service
# or the boot receiver)
-keep class com.example.MainActivity
-keep class com.example.VoiphoneApp
-keep class com.example.service.** { *; }

# Room & SQLite
-keep class androidx.room.** { *; }
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.**

# Data layer: entities, DAOs and preferences (Room + settings screens)
-keep class com.example.data.entity.** { *; }
-keep class com.example.data.dao.** { *; }
-keep class com.example.data.preferences.** { *; }

# Moshi & Retrofit Models
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class com.example.sip.** { *; }

