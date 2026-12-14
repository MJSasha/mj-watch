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

val mjBase = file("vendor/mj-base")
check(mjBase.resolve("settings.gradle.kts").isFile) {
    "Initialize MJ Base with: git submodule update --init"
}
includeBuild(mjBase) {
    dependencySubstitution {
        substitute(module("dev.mjbase:mj-ui")).using(project(":mj-ui"))
    }
}
