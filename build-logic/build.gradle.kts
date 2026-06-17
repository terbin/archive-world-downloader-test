plugins {
    `kotlin-dsl`
    // Catalog accessors are unavailable here: the plugins {} block resolves
    // before dependencies {} adds the catalog to the classpath. Pin must match
    // libs.versions.ktlint-gradle.
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
}

repositories {
    mavenCentral()
    gradlePluginPortal()
}

dependencies {
    implementation(libs.kotlin.gradlePlugin)
    implementation(libs.detekt.gradlePlugin)
    implementation(libs.ktlint.gradlePlugin)
}

configure<org.jlleitschuh.gradle.ktlint.KtlintExtension> {
    version.set(libs.versions.ktlint.tool.get())
    ignoreFailures.set(false)
    enableExperimentalRules.set(false)
}
