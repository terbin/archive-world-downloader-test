import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("net.neoforged.moddev")     // version comes from the root apply-false declaration
    id("com.diffplug.spotless")    // applied per-subproject, not via build-logic (see below)
    id("wdl.java-conventions")
    id("wdl.nullness-conventions")
    id("info.solidsoft.pitest") version "1.19.0" // on-demand mutation testing; common-only, so versioned inline
}

// Spotless owns mechanical layout (see code-conventions.md for the JDT-profile rationale). It is
// applied here per-subproject rather than via the build-logic convention plugin: loaded from the
// included build, its Eclipse JDT formatter fails intermittently (InvocationTargetException) under
// the configuration cache + build cache + parallel execution, while from the root buildscript
// classpath it is stable. The block is duplicated across the three subprojects for that reason.
spotless {
    java {
        target("src/**/*.java")
        eclipse("4.39").configFile(rootProject.file("config/spotless/eclipse-formatter.prefs"))
        trimTrailingWhitespace()
        endWithNewline()
    }
}

neoForge {
    // Vanilla mode: set a NeoForm version (NOT a NeoForge version)
    neoFormVersion = property("neoform_version") as String
    parchment {
        minecraftVersion = property("parchment_minecraft_version") as String
        mappingsVersion  = property("parchment_mappings_version") as String
    }
    // Vanilla mode supports only client/server/data run types (no loader); `common` needs none.
}

// --- headless unit tests (JUnit 5) with real Minecraft on the TEST classpath ---
// MDG Vanilla-mode puts net.minecraft.* (classes + bundled vanilla data) on the MAIN classpath;
// addModdingDependenciesTo wires those same modding deps into the `test` source set so plain JUnit
// tests can boot vanilla registries headlessly. No gametest/loader harness. These are pure JUnit.
// JUnit itself comes from wdl.java-conventions.
neoForge.addModdingDependenciesTo(sourceSets["test"])

// --- PITest mutation testing: on-demand fidelity-gap discovery (`./gradlew :common:pitest`) ---
// Mutation testing perturbs production bytecode one change at a time (negate a conditional, drop a void
// call, swap a return) and re-runs the covering tests. A mutant that no test kills (a "survivor") marks a
// line whose behaviour the suite exercises but does not actually pin: exactly a fidelity test that stays
// green while the save/encode logic it covers is silently broken. The survivor report is the deliverable.
//
// Scope is a fail-closed ALLOWLIST of the durable, cross-band fidelity surface (the core/ pure-logic and
// adapter/ deterministic-transform classes), never a package glob. A glob would fail open: it would
// auto-enrol every future IO/session class the moment it lands and drown the real survivors in
// equivalent-mutant noise from per-band glue. The allowlist fails closed instead, so a new class gets no
// mutants until deliberately enrolled; PitestAllowlistEnrolmentTest is what keeps that honest, failing the
// build when a new core/adapter class is neither enrolled here nor explicitly acknowledged-excluded.
//
// The minion JVMs inherit sourceSets.test.runtimeClasspath (net.minecraft + the bundled vanilla data pack
// from addModdingDependenciesTo above), so registry-booting tests run in the minion exactly as under :test.
// No CI gate yet: this is on-demand discovery whose survivors are triaged before any mutationThreshold floor.
pitest {
    pitestVersion = "1.22.1"
    junit5PluginVersion = "1.2.2" // required: the test platform is JUnit 5; this is PIT's JUnit-Platform bridge

    // The fidelity-critical registry. Exact FQNs, never a package glob (see the rationale above).
    targetClasses.set(listOf(
        "world.thearchive.wdl.core.CaptureController",
        "world.thearchive.wdl.core.CaptureOrder",
        "world.thearchive.wdl.core.ContainerAssociation",
        "world.thearchive.wdl.core.MapManifest",
        "world.thearchive.wdl.core.MapHash",
        "world.thearchive.wdl.core.RecapturePolicy",
        "world.thearchive.wdl.core.RegionMath",
        "world.thearchive.wdl.core.WdlConfig",
        "world.thearchive.wdl.core.FlushPolicy",
        "world.thearchive.wdl.core.CaptureStatus",
        "world.thearchive.wdl.adapter.ChunkMerge",
        "world.thearchive.wdl.adapter.ContainerMerge",
        "world.thearchive.wdl.adapter.EntityMerge",
        "world.thearchive.wdl.adapter.EntityContainerMerge",
        "world.thearchive.wdl.adapter.MapIdRemap",
        "world.thearchive.wdl.adapter.MapIdCollector",
        "world.thearchive.wdl.adapter.ItemLocationScrub",
    ))

    // Every common test is a candidate killer; PIT's coverage analysis selects the ones that touch each
    // mutated line. This is NOT the plugin default (which mirrors targetClasses by name and would miss a
    // killer whose test name does not match the class under test, e.g. EntityContainerMerge is pinned by
    // EntityContainerStashMergeTest, a name PIT would never derive from the class).
    targetTests.set(listOf("world.thearchive.wdl.*"))

    // Three classified-equivalent-or-uncoverable mutants suppressed at method granularity (the only mutants no
    // portable test can kill, one reason each). All three method names are unique across the 18 targetClasses,
    // so the name globs hit only the intended methods. Two more equivalents (MapManifest's idempotent
    // max-assignments) were removed by writing them as Math.max in source rather than excluded here, since the
    // glob would also match the other load overload. Never widen this to swallow a real survivor; strengthen the
    // covering test instead.
    //   floorSliceSize: the empty-hot-set guard (hotCount <= 0) is equivalent under ConditionalsBoundary
    //     because the ceil-division fall-through already yields 0 at hotCount == 0.
    //   mergeOne: the block-entity scan bound (i < size) is equivalent under ConditionalsBoundary because the
    //     off-by-one only fires on the no-match path, whose extra read is absorbed by the per-entry fail-soft
    //     catch in mergeStashWith, leaving the merged count and the chunk tag identical.
    //   schemeMismatch: the fail-soft catch (return false on a genuine disk-read IOException) cannot be
    //     triggered by a portable unit test, since a readable temp directory never makes Files.list throw and
    //     the Windows target ignores POSIX permission tricks, so its return-false mutant has no coverage. The
    //     reachable scheme logic is fully covered by MapManifestTest.schemeMismatchNeedsImagedDataAndModeDifference.
    excludedMethods.set(listOf("floorSliceSize", "mergeOne", "schemeMismatch"))

    outputFormats.set(listOf("HTML", "XML"))
    timestampedReports = false

    // Ratchet gate: fail the build below the triaged mutation score. Every discovered survivor is resolved
    // (killed by a strengthened test, or one of the four equivalents suppressed via excludedMethods above and
    // rewritten as Math.max in MapManifest), so the score is a deterministic 100 percent and the floor sits
    // there. Raise it only as coverage grows; never lower it to swallow a survivor (strengthen the covering
    // test instead), and never widen it past the run-to-run variance the gated runs actually show (none seen).
    mutationThreshold = 100

    // Incremental history at the plugin's default location under the git-ignored build directory: repeat local
    // runs re-mutate only changed code against the stored run. A fresh CI checkout has no prior history, so CI
    // always runs full-scope.
    enableDefaultIncrementalAnalysis = true

    // Explicit minion thread count, defaulting to a size a standard CI runner carries without oversubscribing;
    // a larger machine raises it with -PpitestThreads=N. PIT's +auto_threads is deliberately NOT used: its own
    // docs warn it misreads the core count on CI containers. Each minion boots the vanilla registries, but
    // memory is ample here, so the ceiling is processor count, not heap.
    threads.set(providers.gradleProperty("pitestThreads").map { it.toInt() }.orElse(4))
}

// --- Expose `common`'s main source + resources for source-merge into loader subprojects ---
// MultiLoader-Template "commonJava"/"commonResources" pattern:
// the loader (e.g. :fabric) consumes these and compiles common's SOURCE directly into its jar,
// so common's classes are remapped by Loom alongside the loader's own classes. The consumer side
// lives in the wdl.common-merge convention plugin.
val commonJava = configurations.create("commonJava") {
    isCanBeConsumed = true
    isCanBeResolved = false
}
val commonResources = configurations.create("commonResources") {
    isCanBeConsumed = true
    isCanBeResolved = false
}
artifacts {
    add("commonJava", file("src/main/java"))
    add("commonResources", file("src/main/resources"))
}

// --- core invariant: world.thearchive.wdl.core.** must not import net.minecraft.* ---
// Keeps cross-branch cherry-picks of `core` viable as era-bands accrue. Wired in,
// CI-enforced. A lightweight import scan now; may upgrade to an ArchUnit rule.
val checkCoreImports = tasks.register("checkCoreImports") {
    group = "verification"
    description = "Fails if any file under core/ imports net.minecraft.*"
    val coreFiles = layout.projectDirectory.dir("src/main/java/world/thearchive/wdl/core")
        .asFileTree.matching { include("**/*.java") }
    // Capture a plain File as a local here, not projectDir inside doLast: a Project accessor read
    // at execution time is a script-object reference the configuration cache cannot serialize.
    val baseDir = layout.projectDirectory.asFile
    inputs.files(coreFiles)
    doLast {
        val offenders = coreFiles.files.filter { file ->
            file.readLines().any { line ->
                val trimmed = line.trim()
                trimmed.startsWith("import net.minecraft.") || trimmed.startsWith("import static net.minecraft.")
            }
        }
        if (offenders.isNotEmpty()) {
            throw GradleException(
                "core invariant violated. net.minecraft.* imported under core/ in:\n" +
                    offenders.joinToString("\n") { "  - ${it.relativeTo(baseDir)}" }
            )
        }
    }
}
// --- core invariant 2: world.thearchive.wdl.core.** must compile on the Java 8 floor ---
// core/ is cherry-picked byte-identical to the deep (<=1.16) bands, which run on Java 8, so it must use no
// Java 9+ language feature (record, var, pattern instanceof, switch expression) or JDK API (List.of,
// Optional.isEmpty, Stream.toList). checkCoreImports fences net.minecraft.*; this fences the language level by
// recompiling core under --release 8, which the band toolchain (21) would otherwise silently accept. --release
// (unlike source/target compatibility) restricts the visible JDK API, not just the bytecode version, so it
// catches API creep as well as syntax. Only enforced on the modern bands: a Java-8 band compiles core on JDK 8
// natively (the check is moot there, and --release postdates JDK 8 so it cannot run).
val checkCoreJava8 = tasks.register<JavaCompile>("checkCoreJava8") {
    group = "verification"
    description = "Fails if core/ uses any construct unavailable on the Java 8 floor"
    source = fileTree("src/main/java/world/thearchive/wdl/core") { include("**/*.java") }
    classpath = sourceSets["main"].compileClasspath
    destinationDirectory = layout.buildDirectory.dir("core-java8-check")
    options.release = 8
    options.compilerArgs.add("-Xlint:-options")
    // A plain floor compile: NullAway/Error Prone already ran on the real compileJava, so here only javac's
    // --release enforcement is wanted; leaving Error Prone on would run its default checks under --release 8.
    options.errorprone.enabled = false
    javaCompiler = javaToolchains.compilerFor {
        languageVersion = JavaLanguageVersion.of(providers.gradleProperty("java_version").get().toInt())
    }
}
// --- band guard: the plug's declared era-band floor must cover the targeted minecraft_version ---
// Replaces the per-branch package-path divergence role-naming removed (sibling of checkCoreImports above): a
// plug cherry-picked onto a branch whose minecraft_version predates its band fails here. The reverse (an
// older plug on a newer branch) is caught instead by compilation against the divergent vanilla save types.
val checkPlugBand = tasks.register("checkPlugBand") {
    group = "verification"
    description = "Fails if the plug's BAND_FLOOR is above the targeted minecraft_version"
    // A local inside this lambda, read via the project-scoped providers accessor. Two traps the
    // configuration cache springs here: a top-level val is a script-object field it cannot serialize
    // (so keep this local, captured by value in doLast), and bare property() would bind to the task
    // receiver (Task.property cannot see project properties), so go through providers.gradleProperty.
    val minecraftVersion = providers.gradleProperty("minecraft_version").get()
    val adapterSource = layout.projectDirectory
        .file("src/main/java/world/thearchive/wdl/adapter/impl/VersionAdapterImpl.java")
    inputs.property("minecraftVersion", minecraftVersion)
    inputs.file(adapterSource)
    doLast {
        val floor = Regex("BAND_FLOOR\\s*=\\s*\"([^\"]+)\"")
            .find(adapterSource.asFile.readText())?.groupValues?.get(1)
            ?: throw GradleException("VersionAdapterImpl.BAND_FLOOR not found; the plug declares no band")
        // Numeric per-component compare; lexical is wrong ("1.21.4" sorts above "1.21.10" as strings).
        val target = minecraftVersion.split(".").map(String::toInt)
        val base = floor.split(".").map(String::toInt)
        for (i in 0 until maxOf(target.size, base.size)) {
            val targetPart = target.getOrElse(i) { 0 }
            val floorPart = base.getOrElse(i) { 0 }
            if (targetPart != floorPart) {
                if (targetPart < floorPart) {
                    throw GradleException(
                        "plug band mismatch: minecraft_version=$minecraftVersion predates the plug's " +
                            "BAND_FLOOR=$floor (a plug must not land on a branch whose version predates its band)"
                    )
                }
                break
            }
        }
    }
}
tasks.named("check") {
    dependsOn(checkCoreImports, checkPlugBand)
    // The Java-8 floor compile is moot on a band whose toolchain already is Java 8 (see checkCoreJava8).
    if (providers.gradleProperty("java_version").get().toInt() > 8) {
        dependsOn(checkCoreJava8)
    }
}

repositories {
    maven("https://api.modrinth.com/maven") { content { includeGroup("maven.modrinth") } }
}

dependencies {
    // XaeroPlus public API for the overlay binding (compat/xaeroplus), compile-only (never a runtime require).
    // common is ModDev in Mojmap mode, so pull the NeoForge (Mojmapped) flavour to match the classpath; the
    // loader subprojects add their own flavour for the source-merged compile. Re-verify it resolves at build.
    compileOnly("maven.modrinth:xaeroplus:${property("xaeroplus_version")}+neoforge-${property("minecraft_version")}")
}
