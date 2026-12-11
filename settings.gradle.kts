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
        // The byte-identical UI port depends on JitPack-hosted artifacts.
        maven { url = uri("https://www.jitpack.io") }
    }
}

rootProject.name = "VApp"

// Application shell (UI, permissions, packaging). Host targets SDK 35.
include(":app")

// Library module that owns the cloner core. Targets SDK 28 — see docs/ARCHITECTURE.md.
include(":vapp")
