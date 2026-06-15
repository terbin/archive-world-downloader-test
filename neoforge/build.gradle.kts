plugins {
    id("wdl-multiloader-platform")
    alias(libs.plugins.neoforge.moddev)
    alias(libs.plugins.mod.publish.plugin)
}

base.archivesName.set("${base.archivesName.get()}-neoforge")

repositories {
    maven("https://thedarkcolour.github.io/KotlinForForge/") {
        name = "KotlinForForge"
    }
    maven("https://maven.neoforged.net/releases/") {
        name = "NeoForged"
    }
}

sourceSets {
    main {
        compileClasspath += configurations["commonModJavaClasspath"]
        runtimeClasspath += configurations["commonModJavaClasspath"]
        runtimeClasspath += configurations["commonModResourcesClasspath"]
    }
}

dependencies {
    "commonModJava"(project(path = ":common", configuration = "commonModJava"))
    "commonModResources"(project(path = ":common", configuration = "commonModResources"))

    implementation(libs.kotlinforforge.neoforge) {
        exclude(group = "net.neoforged.fancymodloader", module = "loader")
    }

    implementation(
        "maven.modrinth:xaeroplus:${libs.versions.xaeroplus.get()}+neoforge-${libs.versions.minecraft.get()}",
    )
    runtimeOnly(
        "maven.modrinth:xaeros-world-map:neoforge-${libs.versions.minecraft.get()}-${libs.versions.xaero.worldmap.get()}",
    )
    runtimeOnly(
        "maven.modrinth:xaeros-minimap:neoforge-${libs.versions.minecraft.get()}-${libs.versions.xaero.minimapNeoforge.get()}",
    )
    runtimeOnly("xaero.lib:xaerolib-neoforge-${libs.versions.minecraft.get()}:${libs.versions.xaero.lib.get()}")

    // Drive the unitTest source set (enabled in the neoForge block below). MDG adds
    // the NeoForge-remapped Minecraft and the FML JUnit bootstrapper to the test
    // classpath; the JUnit runner itself still has to be declared here. testframework
    // supplies EphemeralTestServerProvider, which hands a test a MinecraftServer whose
    // registryAccess() exposes the loaded dynamic registries (the Biome registry the
    // chunk serializer reads). Its version tracks NeoForge so the server matches the
    // game the tests run against.
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
    testImplementation(libs.kotlin.testJunit5)
    testImplementation("net.neoforged:testframework:${libs.versions.neoforge.get()}")
}

neoForge {
    version = libs.versions.neoforge.get()
    parchment {
        minecraftVersion = libs.versions.minecraft.get()
        mappingsVersion = libs.versions.parchment.get()
    }
    validateAccessTransformers = true
    runs {
        create("client") {
            client()
        }
    }
    mods {
        create("wdl") {
            sourceSet(sourceSets["main"])
            sourceSet(project(":common").sourceSets["main"])
        }
    }
    // Run the test source set on the real NeoForge-remapped Minecraft via FML's JUnit
    // bootstrapper, so the access transformers above apply at test runtime. This is what
    // lets a test exercise the AT-widened chunk-serializer constructor against NeoForge's
    // patched classes, which the build-time validateAccessTransformers check cannot do
    // (it only proves the AT file targets real members, not that the widening holds when
    // WDL's code actually runs).
    unitTest {
        enable()
        testedMod.set(mods.named("wdl"))
    }
}

tasks.test {
    useJUnitPlatform()
}

val versionWithMCVersion = "${project.version}+${libs.versions.minecraft.get()}"

tasks.jar {
    from(configurations["commonModJavaClasspath"])
    from(configurations["commonModResourcesClasspath"])
    archiveVersion.set(versionWithMCVersion)
    archiveClassifier.set("")
}

publishMods {
    file.set(tasks.jar.flatMap { it.archiveFile })
    changelog.set(providers.environmentVariable("CHANGELOG").orElse(""))
    type.set(STABLE)
    version.set(versionWithMCVersion)
    displayName.set("Archive World Downloader $versionWithMCVersion (NeoForge)")
    modLoaders.add("neoforge")
    dryRun.set(
        providers.environmentVariable("PUBLISH_DRY_RUN").map { it.toBooleanStrict() }.orElse(false),
    )

    modrinth {
        projectId.set("wdl")
        accessToken.set(providers.environmentVariable("MODRINTH_TOKEN"))
        minecraftVersions.add(libs.versions.minecraft.get())
        // requires() shorthand only accepts slugs, so each ID-based dependency
        // goes through the block form.
        requires { id.set("ordsPcFz") } // kotlinforforge
    }

    // CurseForge upload stays off until the project is ready to enter the
    // moderation queue. The CurseForge project ID (1554389) and dependency
    // coordinates are pinned; uncommenting publishes the next tag to
    // CurseForge, where the first file is held for moderator review and
    // subsequent files auto-publish. Dependencies are keyed by slug; trailing
    // numeric project IDs are reference-only.
    // curseforge {
    //     projectId.set("1554389")
    //     accessToken.set(providers.environmentVariable("CURSEFORGE_TOKEN"))
    //     minecraftVersions.add(libs.versions.minecraft.get())
    //     client.set(true)
    //     server.set(false)
    //     requires("kotlin-for-forge") // CurseForge 351264
    // }

    // GitHub release creation lives in :fabric; this subproject's jar is attached
    // there as an additionalFile so both loaders land on one tag.
}
