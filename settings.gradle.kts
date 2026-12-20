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
        if (providers.gradleProperty("withFreeRasp").orNull == "true") {
            maven("https://europe-west3-maven.pkg.dev/talsec-artifact-repository/freerasp") {
                content { includeGroup("com.aheaditec.talsec.security") }
            }
            maven("https://europe-west3-maven.pkg.dev/talsec-artifact-repository/common") {
                content {
                    includeGroup("com.github.fingerprintjs")
                    includeGroup("com.github.instacart")
                }
            }
        }
    }
}

rootProject.name = "PwaTestDemo"
include(":app")
 