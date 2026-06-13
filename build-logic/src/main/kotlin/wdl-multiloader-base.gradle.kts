plugins {
    id("java-library")
    id("idea")
    id("maven-publish")
    id("org.jetbrains.kotlin.jvm")
    id("io.gitlab.arturbosch.detekt")
    id("org.jlleitschuh.gradle.ktlint")
}

java.toolchain.languageVersion = JavaLanguageVersion.of(21)

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    compilerOptions.allWarningsAsErrors.set(true)
}

tasks.withType<GenerateModuleMetadata>().configureEach {
    enabled = false
}

repositories {
    mavenCentral()
    maven("https://maven.parchmentmc.org/") {
        name = "ParchmentMC"
    }
    maven("https://api.modrinth.com/maven") {
        name = "Modrinth"
    }
    maven("https://jitpack.io") {
        name = "JitPack"
    }
    maven("https://maven.terraformersmc.com/releases/") {
        name = "TerraformersMC"
    }
    maven("https://maven.2b2t.vc/xaero") {
        name = "Xaero"
        content {
            includeGroup("xaero.lib")
        }
    }
    maven("https://maven.isxander.dev/releases") {
        name = "Xander Maven Releases"
    }
}

configure<io.gitlab.arturbosch.detekt.extensions.DetektExtension> {
    buildUponDefaultConfig = true
    allRules = false
    config.setFrom(files("$rootDir/detekt.yml"))
    ignoreFailures = false
    autoCorrect = false
}

tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    jvmTarget = "21"
    reports {
        html.required.set(true)
        xml.required.set(false)
        sarif.required.set(false)
        md.required.set(false)
        txt.required.set(false)
    }
}

configure<org.jlleitschuh.gradle.ktlint.KtlintExtension> {
    // Precompiled script plugins do not expose the typed libs.X accessor;
    // read the catalog via VersionCatalogsExtension instead.
    val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
    version.set(libs.findVersion("ktlint-tool").get().requiredVersion)
    ignoreFailures.set(false)
    enableExperimentalRules.set(false)
    reporters {
        reporter(org.jlleitschuh.gradle.ktlint.reporter.ReporterType.PLAIN)
    }
    filter {
        exclude { it.file.path.contains("/build/") }
    }
}

base.archivesName.set(providers.gradleProperty("archives_base_name").get())
group = providers.gradleProperty("maven_group").get()
version = providers.gradleProperty("mod_version").get()
