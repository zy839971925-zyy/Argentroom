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
        google()
        mavenCentral()
        providers.gradleProperty("spk.prismAar").orNull?.let { aar ->
            maven { url = uri(aar) }
            maven {
                url = uri("https://storage.googleapis.com/download.flutter.io")
                content { includeGroup("io.flutter") }
            }
        }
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

if (providers.gradleProperty("spk.prismAar").isPresent) {
    include(":prism-lab-host")
    project(":prism-lab-host").projectDir = file("lab/prism_fieldguide/host")
}
