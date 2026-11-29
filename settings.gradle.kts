pluginManagement {
    repositories {
        google()
        mavenCentral {
            if (System.getenv("GITHUB_ACTIONS") == "true") {
                url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            }
        }
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral {
            if (System.getenv("GITHUB_ACTIONS") == "true") {
                url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            }
        }
    }
}
rootProject.name = "MJWatch"
include(":app-mobile", ":app-tv", ":core", ":playback", ":design-system")
