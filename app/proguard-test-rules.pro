# The test APK of the minified build: test libraries are not shrunk away.
-dontwarn **
-keep class androidx.test.** { *; }
-keep class org.junit.** { *; }
-keep class kotlin.test.** { *; }
-keep class com.yourfinanceapp.app.smoke.** { *; }
