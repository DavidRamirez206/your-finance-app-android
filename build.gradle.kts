plugins {
    id("com.android.application") version "9.2.1" apply false
    // The Android plugin compiles Kotlin itself; this sets the version it uses, the same as the backend's (ADR-0006).
    kotlin("jvm") version "2.3.21" apply false
    kotlin("plugin.compose") version "2.3.21" apply false
    kotlin("plugin.serialization") version "2.3.21" apply false
    id("com.google.devtools.ksp") version "2.3.6" apply false
    id("com.google.dagger.hilt.android") version "2.59.2" apply false
    id("com.google.gms.google-services") version "4.6.0" apply false
    id("com.google.firebase.crashlytics") version "3.0.6" apply false
}
