rootProject.name = "WDL"

pluginManagement {
    includeBuild("build-logic")
    repositories {
        maven("https://maven.fabricmc.net/") {
            name = "Fabric"
        }
        maven("https://maven.neoforged.net/releases/") {
            name = "NeoForged"
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // libs.* accessors aren't available in settings scripts. See:
    // https://docs.gradle.org/current/userguide/version_catalogs.html#sec:plugins-ver
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

include("common")
include("fabric")
include("neoforge")

// CI double-confirm (test repo only): a normal buildable change on dev, no
// .github involved, to prove the dev push trigger fires on ordinary commits.

