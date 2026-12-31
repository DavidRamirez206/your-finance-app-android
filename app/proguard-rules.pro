# R8 rules of the app (release and minified builds). Libraries that ship their own rules (Room, Hilt,
# WorkManager, Firebase, OkHttp, Compose) need nothing here beyond what is written below.

# Crash reports read with the mapping file: keep file and line numbers, hide the original file name.
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# SQLCipher: its native library calls back into these classes by name (JNI).
-keep class net.zetetic.database.** { *; }
-keep class net.zetetic.database.sqlcipher.** { *; }
-dontwarn net.zetetic.database.**

# kotlinx.serialization: the app parses JSON trees and declares no @Serializable class today; these rules
# keep any it declares later, with their generated serializers.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
}

# Room: entities and DAOs are generated code reached by reflection only through the generated database.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }

# Hilt workers are created by name by WorkManager.
-keep class * extends androidx.work.ListenableWorker { <init>(...); }

# WorkManager creates by its name what gives each one-time work its input. The rule it ships keeps that class and does not
# name its constructor, which R8 removes since version 9 of the Android plugin: every one-time work then ends as failed
# before it starts, and the synchronization is one.
-keep class * extends androidx.work.InputMerger { <init>(); }

# Firebase Messaging service, declared in the manifest.
-keep class com.yourfinanceapp.app.notifications.push.PushService { <init>(); }

# The smoke test of the minified build reaches the app only through this entry point.
-keep interface com.yourfinanceapp.app.core.di.SmokeEntryPoint { *; }
-keep class com.yourfinanceapp.app.core.di.SmokeChecks { public *; }

-dontwarn org.slf4j.**
-dontwarn javax.annotation.**
