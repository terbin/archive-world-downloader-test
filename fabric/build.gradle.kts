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
        // The client gametest run is registered later by fabricApi.configureTests;
        // configureEach catches it. WDL hooks the Netty pipeline, so the gametest
        // network synchronizer must stay off during a live capture. The synchronizer
        // is on by default, so this property is what turns it off: without it the
        // synchronizer errors when WDL interfaces with packets below the framework.
        // The flag is presence-gated (any non-null value disables it), so "true" is
        // convention, not a toggle.
        configureEach {
            if (name == "clientGameTest") {
                systemProperties.put("fabric.client.gametest.disableNetworkSynchronizer", "true")
                // -Pwdl.harness.regenerateGolden makes the harness scenario write its normalized
                // capture to the golden source tree (instead of asserting against it), so an
                // intentional capture change is reviewed as a git diff of the SNBT golden.
                if (project.hasProperty("wdl.harness.regenerateGolden")) {
                    systemProperties.put("wdl.harness.regenerateGolden", "true")
                    systemProperties.put(
                        "wdl.harness.goldenSourceDir",
                        file("src/gametest/resources/wdl/harness/golden").absolutePath,
                    )
                }
            }
        }
    }
}

// Generates the gametest source set and the runClientGameTest / runGameTest run
// tasks (plus the production-run plumbing) used by the golden-NBT round-trip
// harness driver. enableClientGameTests gives a real client; the driver connects
// it to a dedicated server, which is what produces on-disk capture output to diff
// against a golden.
fabricApi {
    configureTests {
        createSourceSet = true
        modId = "wdl-gametest"
        // Client gametest only: the harness drives a real client connected to a dedicated server.
        // There are no server-side @GameTest structures, so leave the server gametest run
        // (runGameTest, which check would otherwise pull in) disabled.
        enableClientGameTests = true
        enableGameTests = false
        eula = true
    }
}

sourceSets {
    main {
        compileClasspath += configurations["commonModJavaClasspath"]
        runtimeClasspath += configurations["commonModJavaClasspath"]
        runtimeClasspath += configurations["commonModResourcesClasspath"]
    }
    // The loom-generated client gametest run uses the gametest source set's
    // runtime classpath, which does not otherwise carry :common's mod resources.
    // Without these, Fabric Loader init fails reading wdl.mixins.common.json (the
    // mixin config and the access widener both live in :common's resources).
    // Mirror main's commonMod* additions.
    named("gametest") {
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

    // The golden-diff harness (Layer 1) shared from :common's test fixtures; the
    // gametest driver hands it the capture output to parse, normalize, and diff.
    "gametestImplementation"(testFixtures(project(":common")))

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

// The optional Xaero integration mods run a startup update check that pops a modal
// screen in front of the title screen. That both blocks the client gametest's
// title-screen navigation and makes startup network-dependent (a CI flake), and
// XaeroPlus must track each closed-source Xaero release in lockstep. WDL's Xaero
// support is a soft dependency that no-ops when absent, so keep the optional
// integrations out of the gametest runtime; loom carries them under remapped.*.
configurations.named("gametestRuntimeClasspath") {
    exclude(group = "remapped.maven.modrinth")
    exclude(group = "remapped.xaero.lib")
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
