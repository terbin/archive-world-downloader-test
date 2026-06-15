plugins {
    id("wdl-multiloader-base")
}

// Gradle 9 dependency-scope / resolvable split: `commonModJava` (and ...Resources)
// is a dependencyScope that platform subprojects declare the `:common` artifact
// against; `commonModJavaClasspath` is the resolvable that extendsFrom the
// declaration bucket so consumers read resolved files from the *Classpath name.
// Mandatory because `resolvable()` sets canBeDeclared = false, so a single-name
// shape collapses the declaration role and breaks `"commonModJava"(project(...))`.
val commonModJava = configurations.dependencyScope("commonModJava")
val commonModResources = configurations.dependencyScope("commonModResources")
configurations.resolvable("commonModJavaClasspath") {
    extendsFrom(commonModJava.get())
}
configurations.resolvable("commonModResourcesClasspath") {
    extendsFrom(commonModResources.get())
}

// CC-safe placeholder map for fabric.mod.json and neoforge.mods.toml.
// Do NOT use `project.properties` here; it captures the live Project graph
// (PluginContainer, ExtensionContainer, KGP internals) and breaks CC
// serialization. Register every key with `inputs.property` so any
// gradle.properties bump invalidates the task.
tasks {
    processResources {
        val libs = project.extensions.getByType<VersionCatalogsExtension>().named("libs")
        val templateProps: Map<String, String> = mapOf(
            "version" to project.version.toString(),
            "minecraft_version" to libs.findVersion("minecraft").get().requiredVersion,
            "fabric_kotlin_version" to libs.findVersion("fabric-kotlin").get().requiredVersion,
            "fabric_loader_min_version" to project.providers.gradleProperty("fabric_loader_min_version").get(),
            "kotlin_neoforge_min_version" to project.providers.gradleProperty("kotlin_neoforge_min_version").get(),
            "neoforge_min_version" to project.providers.gradleProperty("neoforge_min_version").get(),
        )
        templateProps.forEach { (key, value) -> inputs.property(key, value) }
        filesMatching(listOf("fabric.mod.json", "META-INF/neoforge.mods.toml")) {
            expand(templateProps)
        }
    }
}
