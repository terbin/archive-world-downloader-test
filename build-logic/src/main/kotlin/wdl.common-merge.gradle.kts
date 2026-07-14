import org.gradle.language.jvm.tasks.ProcessResources

// Consumer side of the source-merge of :common into a loader subproject (MultiLoader-Template
// "commonJava"/"commonResources" pattern). These resolvable
// configurations pull common's SOURCE (not a compiled jar) and feed it to compileJava, so common's
// classes compile into the loader jar alongside the loader's own: Loom remaps them in :fabric, while
// :neoforge runs Mojmap-named and needs no remap. The producer side lives in :common.
plugins {
    java
}

val commonJava = configurations.create("commonJava") {
    isCanBeConsumed = false
    isCanBeResolved = true
}
val commonResources = configurations.create("commonResources") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    add("commonJava", project(path = ":common", configuration = "commonJava"))
    add("commonResources", project(path = ":common", configuration = "commonResources"))
}

tasks.named<JavaCompile>("compileJava") {
    dependsOn(commonJava)
    source(commonJava)
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(commonResources)
    from(commonResources)
    exclude("**/.gitkeep")   // scaffolding placeholder; never package it
}
