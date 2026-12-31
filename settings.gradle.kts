pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        providers.gradleProperty("spk.proofAar").orNull?.let { mavenDir ->
            maven { url = uri(mavenDir); content { includeGroup("app.argentroom.argentroom_proof_table") } }
            maven { url = uri("https://storage.googleapis.com/download.flutter.io"); content { includeGroup("io.flutter") } }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "Argentroom"
include(":app")
include(":engine:spektra-core")
include(":lib:libraw")
include(":lib:tiffwriter")
include(":lib:pngwriter")
// Baseline/Startup Profile generator and Macrobenchmarks for :app (#459). Test-only module.
include(":baselineprofile")


if (providers.gradleProperty("spk.proofAar").isPresent) {
    include(":lab:proof_table:host")
}
