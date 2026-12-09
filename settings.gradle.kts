rootProject.name = "your-finance-app-android"

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // When `rules` is published (ADR-0016), remove the includeBuild block below and enable this
        // repository; the dependency `com.yourfinanceapp:rules:<version>` in app/build.gradle.kts then
        // resolves to the published artifact. GPR_USER and GPR_TOKEN are described in .env.example.
        // maven {
        //     url = uri("https://maven.pkg.github.com/OWNER/your-finance-app")
        //     credentials {
        //         username = providers.environmentVariable("GPR_USER").orNull
        //         password = providers.environmentVariable("GPR_TOKEN").orNull
        //     }
        // }
    }
}

// Until `rules` is published, it is built from the backend repository checked out next to this one.
// YFA_RULES_BUILD points at another checkout, such as the worktree of the local test server.
includeBuild(System.getenv("YFA_RULES_BUILD")?.takeIf { it.isNotBlank() } ?: "../your-finance-app") {
    dependencySubstitution {
        substitute(module("com.yourfinanceapp:rules")).using(project(":rules"))
    }
}

include(":app")
