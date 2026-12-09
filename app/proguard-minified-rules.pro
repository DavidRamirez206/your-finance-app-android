# The minified build only. The test APK leaves out the libraries the app already has and takes them from the
# app's process, so those the test runner itself calls must keep their names here. Everything else, the
# app's own code first, is shrunk and obfuscated exactly as in the release build.
-keep class androidx.tracing.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class dagger.hilt.EntryPoints { *; }
-keep class dagger.hilt.android.EntryPointAccessors { *; }
-keep class dagger.hilt.internal.GeneratedComponentManager { *; }
-keep class dagger.hilt.internal.GeneratedComponentManagerHolder { *; }
