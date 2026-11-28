// The classpath of the plugins the tooling build provides resolves here. Shadow and its dependencies are on Maven
// Central, and the toolchain resolver is on the Gradle Plugin Portal only.
pluginManagement {
    includeBuild("tooling")
    repositories {
        mavenCentral()
        exclusiveContent {
            forRepository { gradlePluginPortal() }
            filter { includeGroup("org.gradle.toolchains") }
        }
    }
}

plugins {
    id("so.alaz.taffy.repositories")
}

rootProject.name = "taffy"

// -Ptaffy.paperApi=<version> builds the modules against that paper-api version in place of the catalog's paper
// version. The published catalog is generated from gradle/libs.versions.toml and keeps its paper version.
providers.gradleProperty("taffy.paperApi").orNull?.let { paperApi ->
    dependencyResolutionManagement {
        versionCatalogs {
            create("libs") {
                version("paper", paperApi)
            }
        }
    }
}

// Also read by tooling/taffy-catalog, which gives every module listed a catalog entry.
providers.gradleProperty("taffy.modules").get().split(",").forEach { include(":" + it.trim()) }
