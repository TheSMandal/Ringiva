# Ringiva R8 keep rules (audit m-16, narrowed in v1.1.26).
#
# Evidence base for every narrowing below: a whole-tree grep of
# app/src/main found ZERO reflection entry points into app code
# (no Class.forName / getMethod / getField / classLoader lookups),
# no Java serialization, and no Moshi/Gson-style reflective
# (de)serialization (those libraries are not dependencies). The
# only name-based lookups that exist are: JNI/SWIG into
# org.pjsip.pjsua2 and its director subclasses, Android manifest
# component instantiation, Room's reflective "<DbClass>_Impl"
# lookup, and one persisted enum name (CallGesture). Each is kept
# explicitly below; everything else is referenced only from
# Kotlin/Compose/generated code, which R8 renames consistently.
# Residual risk is therefore confined to those four mechanisms,
# and a release-build phone smoke test (register, outgoing +
# incoming call, history/contacts open) remains the proof gate
# before shipping, exactly as for the previous broad keeps.

# PJSIP / pjsua2 JNI bindings and native methods. The native
# libpjsua2.so looks these classes and members up by name from
# JNI/SWIG, so they must never be renamed or shrunk. KEEP as-is.
-keep class org.pjsip.pjsua2.** { *; }
-keepclassmembers class org.pjsip.pjsua2.** { *; }
# SWIG director subclasses (SipAccountDelegate : Account,
# SipCallDelegate : Call, anonymous Endpoint/LogWriter/
# AudioMedia callbacks) are called back from native code by
# method name wherever they are declared. This rule — not a
# package keep — is what protects them, so the old broad
# `sip.** { *; }` keep is removed: the remaining sip classes
# (engine, policies, logger, router) are reached only from
# Kotlin and rename consistently. KEEP as-is.
-keep class * extends org.pjsip.pjsua2.** { *; }
-keepclassmembers class * extends org.pjsip.pjsua2.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Manifest-declared components: Android instantiates these by
# the class name written in AndroidManifest.xml, so their names
# must survive. (AGP also generates manifest keep rules; these
# explicit lines make the requirement visible and independent
# of that generation.) Members need no keep: lifecycle overrides
# are dispatched virtually and R8 never renames overrides of
# framework methods. The old broad `service.** { *; }` keep is
# narrowed to the four manifest components; the two policy
# objects in service/ are plain Kotlin referenced only from
# Kotlin/tests and rename consistently.
-keep class app.netlify.ringiva.MainActivity
-keep class app.netlify.ringiva.RingivaApp
-keep class app.netlify.ringiva.service.VoipCallService
-keep class app.netlify.ringiva.service.SipKeepAliveService
-keep class app.netlify.ringiva.service.VoipConnectionService
-keep class app.netlify.ringiva.service.BootReceiver

# Room. Room instantiates the generated database implementation
# reflectively by appending "_Impl" to the database class name,
# so BOTH names must survive together — renaming either one
# alone breaks the lookup at runtime. The generated DAO
# implementations are instantiated directly from the generated
# database code (no reflection), and entities/DAOs are reached
# only from Kotlin + generated code (column names live in SQL
# strings, not field names), so the old broad entity/dao keeps
# are removed. The old `androidx.room.** { *; }` keep is also
# removed: Room ships its own consumer keep rules with the
# library, which is the supported mechanism.
-keep class * extends androidx.room.RoomDatabase
-keep class app.netlify.ringiva.data.RingivaDatabase_Impl { *; }
-dontwarn androidx.room.**

# Persisted enum name: CallScreenConfig.gestureOverride stores a
# CallGesture enum NAME in SharedPreferences and reads it back
# with valueOf(). Renaming the constants would silently drop a
# saved gesture override on upgrade, so keep this one enum.
# (The only other valueOf in the app, StudioPreviewState, is
# rememberSaveable state guarded by try/catch and never
# persisted across versions.) The old broad
# `data.preferences.** { *; }` keep is removed: preference
# classes are plain Kotlin, keys are strings, nothing is
# reflectively (de)serialized.
-keep class app.netlify.ringiva.data.preferences.CallGesture { *; }

# Annotations/signatures (Compose, Room, coroutines reflection
# paths inside the libraries themselves).
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
