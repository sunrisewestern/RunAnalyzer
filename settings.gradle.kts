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
        // Polar BLE SDK (Polar H10 chest strap) is published only on JitPack.
        maven("https://jitpack.io") { content { includeGroup("com.github.polarofficial") } }
    }
}
rootProject.name = "HealthAnalyzer"
include(":app")
