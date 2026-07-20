# Contributing

## Prerequisites

Install a **Temurin (Adoptium) JDK 21**. Gradle does not download a JDK for you: no toolchain
download repository is configured, and `org.gradle.java.installations.auto-download=false` in
`gradle.properties` keeps it that way. The build uses a JDK it detects locally; if no Adoptium
JDK 21 is present, it fails with a toolchain-resolution error.

Official releases are built on **Temurin 21.0.9**. The Gradle toolchain pins only the major version
and the vendor (it cannot pin a patch), so for a byte-identical rebuild of a published jar, install
that exact patch. The build JDK used for each release is recorded in the GitHub release notes.

## Building

```
./gradlew build
```

This compiles the three subprojects (`common`, `fabric`, `neoforge`), runs the checks (Checkstyle,
Spotless, NullAway, and the `core` invariants), and produces the loader jars under
`fabric/build/libs` and `neoforge/build/libs`.
