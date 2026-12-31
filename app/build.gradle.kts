import java.util.zip.GZIPOutputStream
import java.util.Properties

plugins {
    jacoco
    id("com.android.application")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    id("com.google.gms.google-services") apply false
    id("com.google.firebase.crashlytics") apply false
}

// Firebase configuration of the app (see README): without the file the app builds, and signing in reports
// that it is not configured.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
    // ADR-0019: crash reports; the release build uploads its mapping file so reports read as source.
    apply(plugin = "com.google.firebase.crashlytics")
}

// The preview build is another app for the phone, com.yourfinanceapp.test, and the Firebase file names only the
// real one: this writes a copy that names both. Signing in with Google also needs that app in the Firebase
// console (README); email and password do not.
val PREVIEW_SUFFIX = ".test"
val previewGoogleServices by tasks.registering {
    val source = file("google-services.json")
    val copy = file("src/preview/google-services.json")
    onlyIf { source.exists() }
    inputs.files(source)
    outputs.file(copy)
    doLast {
        @Suppress("UNCHECKED_CAST")
        val json = groovy.json.JsonSlurper().parse(source) as MutableMap<String, Any>
        val suffix = ".test"
        fun name(client: Map<*, *>) = ((client["client_info"] as Map<*, *>)["android_client_info"] as Map<*, *>)["package_name"] as String
        val clients = (json["client"] as List<*>).map { it as Map<*, *> }
        if (clients.none { name(it).endsWith(suffix) }) {
            json["client"] = clients + clients.map { client ->
                val info = client["client_info"] as Map<*, *>
                client + ("client_info" to info + ("android_client_info" to mapOf("package_name" to name(client) + suffix)))
            }
        }
        copy.parentFile.mkdirs()
        copy.writeText(groovy.json.JsonOutput.toJson(json))
    }
}
tasks.matching { it.name == "processPreviewGoogleServices" }.configureEach { dependsOn(previewGoogleServices) }

// Configuration: .env of the repository root, overridden by environment variables (see .env.example).
val env = Properties().apply {
    val file = rootProject.file(".env")
    if (file.exists()) file.inputStream().use { load(it) }
}
// Developer's machine only, never in the repository: `yfa.apiBaseUrl` is the backend a debug build talks to.
val local = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun setting(name: String, default: String): String =
    providers.environmentVariable(name).orNull?.takeIf { it.isNotBlank() }
        ?: env.getProperty(name)?.takeIf { it.isNotBlank() }
        ?: default

// Debug: YFA_LOCAL_API_URL (a test against this machine's server, over the deployed one), then yfa.apiBaseUrl of
// local.properties, then YFA_API_URL, then the emulator's view of this machine.
val debugApiUrl: String = providers.environmentVariable("YFA_LOCAL_API_URL").orNull?.takeIf { it.isNotBlank() }
    ?: local.getProperty("yfa.apiBaseUrl")?.takeIf { it.isNotBlank() } ?: setting("YFA_API_URL", "http://10.0.2.2:8080")

// The release key: keystore.properties of the developer's machine (storeFile, storePassword, keyAlias,
// keyPassword), ignored by git. Without it the release build is left unsigned.
val keystore = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "com.yourfinanceapp.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.yourfinanceapp"
        minSdk = 26
        // Google Play requires the newest API level for new apps and updates.
        targetSdk = 36
        // The release workflow gives each version its own (README); this one is for the builds of a developer's machine.
        versionCode = setting("YFA_VERSION_CODE", "3").toInt()
        versionName = "1.2.0"
        // ADR-0017: instrumented tests, on a phone or an emulator (see README).
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The smoke test's account, from local.properties only (never in the repository).
        listOf("yfa.smoke.email", "yfa.smoke.password").forEach { key -> local.getProperty(key)?.let { testInstrumentationRunnerArguments[key] = it } }
        // On the minified build only the smoke test runs: the device tests reach internal classes R8 renames.
        if (providers.gradleProperty("yfa.testBuildType").orNull == "minified") {
            testInstrumentationRunnerArguments["class"] = "com.yourfinanceapp.app.smoke.MinifiedSmokeTest"
        }
        buildConfigField("String", "API_URL", "\"${debugApiUrl.trim().trimEnd('/')}\"")
        // Whether the build may use the developer's local backend: plain HTTP to localhost (adb reverse), the
        // tunnel header and a backend address chosen at run time. Only debug and preview; never a release.
        buildConfigField("boolean", "LOCAL_BACKEND", "false")
        // DEC-218: friends and everything shared between friends are part of every build. YFA_SOCIAL (debug and
        // preview) and YFA_RELEASE_SOCIAL set to false build without them.
        buildConfigField("boolean", "SOCIAL", setting("YFA_SOCIAL", "true"))
        // Developer screens (debug manifest) have a launcher icon in debug; preview goes to testers without them.
        manifestPlaceholders["devToolsCategory"] = "android.intent.category.LAUNCHER"
    }

    // ./gradlew connectedMinifiedAndroidTest -Pyfa.testBuildType=minified runs the instrumented tests on the R8 build.
    testBuildType = providers.gradleProperty("yfa.testBuildType").getOrElse("debug")

    val releaseSigning = if (keystore.getProperty("storeFile") == null) null else signingConfigs.create("release") {
        storeFile = rootProject.file(keystore.getProperty("storeFile"))
        storePassword = keystore.getProperty("storePassword")
        keyAlias = keystore.getProperty("keyAlias")
        keyPassword = keystore.getProperty("keyPassword")
    }

    buildTypes {
        getByName("debug") {
            // ADR-0031: unit tests of the debug build record code coverage for JaCoCo.
            enableUnitTestCoverage = true
            // ADR-0031: and so do the instrumented tests, for the classes that need the device (Keystore).
            enableAndroidTestCoverage = true
            buildConfigField("boolean", "LOCAL_BACKEND", "true")
        }
        getByName("release") {
            // NFR-SEC: a release build talks to the backend over HTTPS only; YFA_RELEASE_API_URL is checked
            // before it is built (task checkReleaseApiUrl).
            buildConfigField("String", "API_URL", "\"${setting("YFA_RELEASE_API_URL", "").trimEnd('/')}\"")
            buildConfigField("boolean", "SOCIAL", setting("YFA_RELEASE_SOCIAL", "true"))
            // The native code of the libraries (SQLCipher and others) ships its symbol tables, so crashes and ANRs read as functions.
            ndk { debugSymbolLevel = "SYMBOL_TABLE" }
            // R8: shrinks and obfuscates; the mapping file of each build is kept in app/mappings (README).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // The release key comes from keystore.properties of the developer's machine, never the repository.
            releaseSigning?.let { signingConfig = it }
        }
        // The debug build without the debugger: Compose runs at the speed a phone gets in production, to judge
        // animations and transitions (phase 6). Same backend, components page and signing key as debug.
        create("preview") {
            initWith(getByName("debug"))
            // An app of its own on the phone: it is installed beside the one of Google Play and never replaces it.
            applicationIdSuffix = PREVIEW_SUFFIX
            resValue("string", "app_name", "YourFinanceApp Test")
            isDebuggable = false
            // The phone's own tools can say where its time goes (simpleperf, Perfetto).
            isProfileable = true
            enableUnitTestCoverage = false
            enableAndroidTestCoverage = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")
            // Tested on a phone through the cable like the debug build (adb reverse to localhost).
            buildConfigField("boolean", "LOCAL_BACKEND", "true")
            manifestPlaceholders["devToolsCategory"] = "android.intent.category.DEFAULT"
        }
        // The release build as R8 makes it, signed with the debug key so the smoke test can run on a phone
        // (./gradlew connectedMinifiedAndroidTest -Pyfa.testBuildType=minified). Its backend is the debug one.
        create("minified") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            buildConfigField("String", "API_URL", "\"${debugApiUrl.trim().trimEnd('/')}\"")
            testProguardFiles("proguard-test-rules.pro")
            proguardFile("proguard-minified-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        getByName("main").kotlin.directories += "src/main/kotlin"
        getByName("test").kotlin.directories += "src/test/kotlin"
        // The exported Room schemas, for the migration tests (MigrationTestHelper reads them as assets). Unit
        // tests see the debug build's assets, so they go there; a release build never carries them.
        getByName("debug").assets.directories += "$projectDir/schemas"
        getByName("androidTest").assets.directories += "$projectDir/schemas"
        getByName("androidTest").kotlin.directories += "src/androidTest/kotlin"
        getByName("debug").kotlin.directories += "src/debug/kotlin"
        getByName("preview") {
            kotlin.directories += "src/debug/kotlin"
            res.directories += "src/debug/res"
            manifest.srcFile("src/debug/AndroidManifest.xml")
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                test.testLogging { events("failed") }
            }
        }
    }

    // ADR-0013: the language is chosen in the app, so both travel to every phone, whatever the phone's own language is.
    bundle {
        language { enableSplit = false }
    }

    lint {
        // ADR-0013: every text exists in English and Spanish, and reaches every phone.
        error += "MissingTranslation"
        error += "ExtraTranslation"
        error += "AppBundleLocaleChanges"
        // The context of every screen is replaced when the language changes (Localized.kt), so its texts are never old.
        disable += "LocalContextGetResourceValueCall"
    }
}

kotlin {
    jvmToolchain(17)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    // Business rules shared with the backend (ADR-0016); see settings.gradle.kts for where it comes from.
    implementation("com.yourfinanceapp:rules:0.9.0")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    // ADR-0036: screen navigation.
    implementation("androidx.navigation3:navigation3-runtime:1.2.2")
    implementation("androidx.navigation3:navigation3-ui:1.2.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-navigation3:2.10.0")
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.material3:material3")

    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")
    // Encrypted local database (ADR-0011).
    implementation("net.zetetic:sqlcipher-android:4.6.1")
    implementation("androidx.sqlite:sqlite-ktx:2.4.0")

    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // FR-XCT-012: sync each time the app comes to the foreground.
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    // ADR-0011: the system biometric prompt.
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("com.google.dagger:hilt-android:2.59.2")
    ksp("com.google.dagger:hilt-compiler:2.59.2")
    implementation("androidx.hilt:hilt-work:1.2.0")
    ksp("androidx.hilt:hilt-compiler:1.2.0")

    // Sign-in (ADR-0010): Firebase Authentication, with the Google account chosen through the Credential Manager.
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-messaging")
    implementation("com.google.firebase:firebase-crashlytics")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation(kotlin("test-junit"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(testFixtures("com.yourfinanceapp:rules:0.9.0"))
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.room:room-testing:2.7.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("androidx.work:work-testing:2.9.1")
    // Phase 6: Compose UI tests on the JVM (Robolectric), with the activity that hosts them in debug builds.
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation(kotlin("test-junit"))
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

// A release build without an HTTPS backend address would not work, or would talk in clear text: stop it.
val checkReleaseApiUrl by tasks.registering {
    val url = setting("YFA_RELEASE_API_URL", "")
    doLast {
        require(url.startsWith("https://")) { "YFA_RELEASE_API_URL must be an https:// address for a release build" }
    }
}
tasks.matching { it.name == "packageRelease" || it.name == "packageReleaseBundle" }.configureEach { dependsOn(checkReleaseApiUrl) }

// ADR-0031: code coverage of the unit tests, as HTML in app/build/reports/jacoco/index.html and as XML.
// Generated code (Room, Hilt, Compose resources, BuildConfig) is left out, so the figure measures our code.
jacoco {
    toolVersion = "0.8.14"
}

// Robolectric loads the app's classes through its own class loader; without this JaCoCo misses them.
tasks.withType<Test>().configureEach {
    // The two-phone tests (README) run only with this server: setting it runs the tests again.
    inputs.property("yfa.e2eUrl", providers.environmentVariable("YFA_E2E_URL").orElse(""))
    extensions.configure<JacocoTaskExtension> {
        isIncludeNoLocationClasses = true
        excludes = listOf("jdk.internal.*")
    }
}

// ADR-0031: one configuration for both reports; [instrumented] adds the coverage of the tests run on a phone.
fun JacocoReport.coverageOf(instrumented: Boolean) {
    val generated = listOf(
        "**/R.class", "**/R$*.class", "**/BuildConfig.*", "**/Manifest*.*",
        "**/*_Impl*.*", "**/*Dao_Impl*.*", "**/Hilt_*.*", "**/*_HiltModules*.*", "**/*_Factory*.*",
        "**/*_MembersInjector*.*", "**/*_Provide*Factory*.*", "**/dagger/**", "**/hilt_aggregated_deps/**",
        "**/*ComposableSingletons*.*", "**/*\$\$serializer*.*",
        // Debug builds only (source set `debug`): a page to try the data layer by hand, never shipped.
        "**/DebugActivity*.*",
    )
    classDirectories.setFrom(
        fileTree(layout.buildDirectory.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes")) { exclude(generated) },
    )
    sourceDirectories.setFrom(files("src/main/kotlin"))
    executionData.setFrom(
        fileTree(layout.buildDirectory) {
            include("outputs/unit_test_code_coverage/debugUnitTest/*.exec")
            if (instrumented) include("outputs/code_coverage/debugAndroidTest/connected/**/*.ec")
        },
    )
    reports {
        html.required.set(true)
        html.outputLocation.set(layout.buildDirectory.dir("reports/jacoco${if (instrumented) "-full" else ""}"))
        xml.required.set(true)
        xml.outputLocation.set(layout.buildDirectory.file("reports/jacoco${if (instrumented) "-full" else ""}/jacoco.xml"))
    }
    // The HTML tables show covered lines as a percentage too, next to the counts.
    val linesScript = rootProject.file("gradle/jacoco-lines.js")
    inputs.file(linesScript)
    doLast {
        val js = linesScript.readText()
        fileTree(reports.html.outputLocation.get().asFile) { include("**/*.html") }.forEach { f ->
            f.writeText(f.readText().replace("</body>", "<script>$js</script></body>"))
        }
    }
}

tasks.register<JacocoReport>("jacocoUnitTestReport") {
    group = "verification"
    description = "Runs the unit tests and writes the code coverage report."
    dependsOn("testDebugUnitTest")
    coverageOf(instrumented = false)
}

// Needs a phone or an emulator connected (see README): unit and instrumented tests in one report.
tasks.register<JacocoReport>("jacocoFullReport") {
    group = "verification"
    description = "Runs the unit and the instrumented tests and writes one code coverage report."
    dependsOn("testDebugUnitTest", "connectedDebugAndroidTest")
    coverageOf(instrumented = true)
}

// R8: the mapping file of every release build is kept in app/mappings/<versionName>-<versionCode>/, committed,
// to read the crash reports of that version (ADR-0019).
val archiveReleaseMapping by tasks.registering(Copy::class) {
    val name = "${android.defaultConfig.versionName}-${android.defaultConfig.versionCode}"
    from(layout.buildDirectory.file("outputs/mapping/release/mapping.txt"))
    into(layout.projectDirectory.dir("mappings/$name"))
    // Compose merges its own mapping into the same file: the copy waits for every writer of it.
    dependsOn(tasks.matching { it.name == "minifyReleaseWithR8" || it.name == "mergeReleaseComposeMapping" })
    // Kept compressed (the plain file is tens of megabytes); `gunzip -k mapping.txt.gz` restores it.
    doLast {
        val dir = layout.projectDirectory.dir("mappings/$name").asFile
        val plain = dir.resolve("mapping.txt")
        GZIPOutputStream(dir.resolve("mapping.txt.gz").outputStream()).use { out -> plain.inputStream().use { it.copyTo(out) } }
        plain.delete()
    }
}
tasks.matching { it.name == "minifyReleaseWithR8" }.configureEach { finalizedBy(archiveReleaseMapping) }
