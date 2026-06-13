plugins {
    id("wdl-multiloader-platform")
    alias(libs.plugins.fabric.loomRemap)
    alias(libs.plugins.mod.publish.plugin)
}

base.archivesName.set("${base.archivesName.get()}-fabric")

loom {
    // Each loader subproject owns its own AW file (byte-identical to :common's).
    // Cross-project accessWidenerPath references prevent fabric-loom from
    // remapping the AW at remapJar time, and fabric-loader at dev runtime looks
    // for the classTweaker file in the mod's own resources rather than
    // transitive classpath. Drift discipline: any edit to wdl.accesswidener
    // must mirror to common/src/main/resources/.
    accessWidenerPath.set(file("src/main/resources/wdl.accesswidener"))
    enableTransitiveAccessWideners.set(true)
    mixin {
        useLegacyMixinAp = false
    }
    runs {
        named("client") {
            client()
            generateRunConfig = true
            runDirectory = file("run")
        }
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
    minecraft("com.mojang:minecraft:${libs.versions.minecraft.get()}")
    mappings(
        loom.layered {
            officialMojangMappings()
            parchment(
                "org.parchmentmc.data:parchment-${libs.versions.minecraft.get()}:${libs.versions.parchment.get()}@zip",
            )
        },
    )

    "commonModJava"(project(path = ":common", configuration = "commonModJava"))
    "commonModResources"(project(path = ":common", configuration = "commonModResources"))

    modImplementation(libs.fabric.loader)
    modImplementation(libs.fabric.api)
    modImplementation(libs.fabric.languageKotlin)
    modApi(libs.modmenu)

    modImplementation(
        "maven.modrinth:xaeroplus:${libs.versions.xaeroplus.get()}+fabric-${libs.versions.minecraft.get()}",
    )
    modRuntimeOnly(
        "maven.modrinth:xaeros-world-map:fabric-${libs.versions.minecraft.get()}-${libs.versions.xaero.worldmap.get()}",
    )
    modRuntimeOnly(
        "maven.modrinth:xaeros-minimap:fabric-${libs.versions.minecraft.get()}-${libs.versions.xaero.minimapFabric.get()}",
    )
    modRuntimeOnly("xaero.lib:xaerolib-fabric-${libs.versions.minecraft.get()}:${libs.versions.xaero.lib.get()}")
}

val versionWithMCVersion = "${project.version}+${libs.versions.minecraft.get()}"

tasks {
    jar {
        from(configurations["commonModJavaClasspath"])
        from(configurations["commonModResourcesClasspath"])
        archiveClassifier.set("dev")
    }

    remapJar {
        archiveVersion.set(versionWithMCVersion)
        archiveClassifier.set("")
    }
}

publishMods {
    file.set(tasks.remapJar.flatMap { it.archiveFile })
    changelog.set(providers.environmentVariable("CHANGELOG").orElse(""))
    type.set(STABLE)
    version.set(versionWithMCVersion)
    displayName.set("Archive World Downloader $versionWithMCVersion (Fabric, Quilt)")
    modLoaders.add("fabric")
    modLoaders.add("quilt")
    dryRun.set(
        providers.environmentVariable("PUBLISH_DRY_RUN").map { it.toBooleanStrict() }.orElse(false),
    )

    modrinth {
        projectId.set("wdl")
        accessToken.set(providers.environmentVariable("MODRINTH_TOKEN"))
        minecraftVersions.add(libs.versions.minecraft.get())
        // requires() shorthand only accepts slugs, so each ID-based dependency
        // goes through the block form.
        requires { id.set("P7dR8mSH") } // fabric-api
        requires { id.set("Ha28R6CL") } // fabric-language-kotlin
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
    //     requires("fabric-api") // CurseForge 306612
    //     requires("fabric-language-kotlin") // CurseForge 308769
    // }

    github {
        repository.set("thearchive-world/archive-world-downloader")
        accessToken.set(providers.environmentVariable("GITHUB_TOKEN"))
        commitish.set(providers.environmentVariable("GITHUB_REF_NAME"))
        displayName.set("wdl-$versionWithMCVersion")
        // The neoforge subproject configures no github block, so its default
        // artifact rides along as an extra file on the single GitHub release this
        // task creates. The plugin's additionalFile(Project) helper resolves the
        // producer's outgoing variant lazily, sidestepping cross-project task
        // lookup during this subproject's configuration phase.
        additionalFile(project(":neoforge"))
    }
}
