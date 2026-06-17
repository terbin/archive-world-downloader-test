plugins {
    id("wdl-multiloader-base")
    id("java-test-fixtures")
    alias(libs.plugins.fabric.loomRemap)
    alias(libs.plugins.kover)
}

base {
    archivesName.set("${base.archivesName.get()}-common")
}

loom {
    accessWidenerPath.set(file("src/main/resources/wdl.accesswidener"))
    mixin {
        useLegacyMixinAp = false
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

    modImplementation(libs.fabric.loader)
    modImplementation(libs.fabric.languageKotlin)
    implementation(annotationProcessor(libs.mixinextras.common.get())!!)

    modCompileOnly("maven.modrinth:xaeroplus:${libs.versions.xaeroplus.get()}+fabric-${libs.versions.minecraft.get()}")

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
    testImplementation(libs.kotlin.testJunit5)
    testImplementation(libs.gson)

    // The golden-diff harness (Layer 1) lives in testFixtures so both :common's
    // own tests and :fabric's gametest source set consume it; it asserts via JUnit.
    testFixturesImplementation(libs.junit.jupiter)
}

// java-test-fixtures and the test source set do not inherit loom's remapped
// Minecraft compile classpath. The harness diff engine (testFixtures) and its
// unit tests (test) both compile against MC's RegionFile / NbtIo / CompoundTag,
// so add main's compile + runtime classpath (which loom populates with remapped
// MC) onto both.
sourceSets {
    testFixtures {
        compileClasspath += sourceSets.main.get().compileClasspath
        runtimeClasspath += sourceSets.main.get().runtimeClasspath
    }
    test {
        compileClasspath += sourceSets.main.get().compileClasspath
        runtimeClasspath += sourceSets.main.get().runtimeClasspath
    }
}

tasks.test {
    useJUnitPlatform()
}

tasks.named("remapJar") {
    enabled = false
}

// Keep wdl.accesswidener out of :common's processResources output so the
// commonModResources artifact does not propagate the AW to loader subprojects.
// :fabric owns its own AW copy at fabric/src/main/resources/wdl.accesswidener;
// :neoforge uses an AccessTransformer instead. The AW source file is still
// read by :common's loom config at compile time (loom.accessWidenerPath
// above), so :common compiles against widened MC.
tasks.processResources {
    exclude("/*.accesswidener")
}

configurations.consumable("commonModJava")
configurations.consumable("commonModResources")

artifacts {
    add("commonModJava", tasks.named<JavaCompile>("compileJava").map { it.destinationDirectory }) {
        builtBy(tasks.named("classes"))
    }
    add("commonModJava", tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileKotlin").map { it.destinationDirectory }) {
        builtBy(tasks.named("classes"))
    }
    add("commonModResources", tasks.named<ProcessResources>("processResources").map { it.destinationDir }) {
        builtBy(tasks.named("processResources"))
    }
}
