// Defino onde o Gradle busca os plugins usados para preparar a compilação.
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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
// Centralizo os repositórios das bibliotecas; os módulos não podem declarar repositórios próprios.
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

// Dou nome ao projeto e incluo o módulo que contém o aplicativo Android.
rootProject.name = "SensoriAll"
include(":app")
