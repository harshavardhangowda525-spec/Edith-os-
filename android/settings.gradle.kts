pluginManagement {
    repositories {
        google()
        // Google-hosted mirror of Maven Central; used first because the dev container's proxy rate-limits
        // repo.maven.apache.org. Same artifacts, same checksums.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}
rootProject.name = "EdithOS"
include(":app")
