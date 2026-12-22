# PJSIP / pjsua2 JNI bindings and native methods
-keep class org.pjsip.pjsua2.** { *; }
-keepclassmembers class org.pjsip.pjsua2.** { *; }
# FIX (1.1.23, DialDuo 1f34fea/9788df8): SWIG director subclasses
# (delegates, anonymous Endpoint/LogWriter/AudioMedia callbacks) must
# survive R8 wherever they are declared, not only under sip.**.
-keep class * extends org.pjsip.pjsua2.** { *; }
-keepclassmembers class * extends org.pjsip.pjsua2.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# App entry points (manifest components — kept explicitly so R8 can
# never drop the launcher activity, the app class, a call service
# or the boot receiver)
-keep class app.netlify.ringiva.MainActivity
-keep class app.netlify.ringiva.RingivaApp
-keep class app.netlify.ringiva.service.** { *; }

# Room & SQLite
-keep class androidx.room.** { *; }
-keep class * extends androidx.room.RoomDatabase
# Generated database implementation is instantiated reflectively by Room
# (RingivaDatabase_Impl); keep it explicitly (audit m-16).
-keep class app.netlify.ringiva.data.RingivaDatabase_Impl { *; }
-dontwarn androidx.room.**

# Data layer: entities, DAOs and preferences (Room + settings screens)
-keep class app.netlify.ringiva.data.entity.** { *; }
-keep class app.netlify.ringiva.data.dao.** { *; }
-keep class app.netlify.ringiva.data.preferences.** { *; }

# Annotations/signatures (Compose, Room, coroutines reflection paths).
# NOTE (audit m-16): the broad keeps above (sip.**, service.**, data
# entity/dao/preferences, androidx.room) are deliberately retained.
# They protect SWIG director callbacks, manifest components and Room
# generated code whose breakage only shows at runtime on a phone;
# narrowing them is not provably safe without on-device R8 proof, so
# they stay until such proof exists.
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class app.netlify.ringiva.sip.** { *; }

