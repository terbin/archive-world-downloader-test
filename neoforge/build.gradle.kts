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
