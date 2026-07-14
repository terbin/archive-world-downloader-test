import net.ltgt.gradle.errorprone.CheckSeverity
import net.ltgt.gradle.errorprone.errorprone

// NullAway-based nullness checking, shared by every wdl subproject's production compile.
plugins {
    java
    id("net.ltgt.errorprone")
}

dependencies {
    // JSpecify nullness annotations (@NullMarked, @Nullable). CLASS-retention and compile-only,
    // so nothing enters the runtime jar; supplied to both main and test compilation.
    compileOnly("org.jspecify:jspecify:0.3.0")
    testCompileOnly("org.jspecify:jspecify:0.3.0")

    // Error Prone hosts NullAway; every other Error Prone check is disabled on the compile tasks
    // below, so this contributes the nullness checker and nothing that contends with Checkstyle.
    "errorprone"("com.google.errorprone:error_prone_core:2.40.0")
    "errorprone"("com.uber.nullaway:nullaway:0.13.0")
}

// NullAway runs as an Error Prone plugin, scoped to nullness only: disableAllChecks turns off every
// other Error Prone check (Checkstyle and Spotless own style and layout, and Error Prone must not
// contend with them), then NullAway is re-enabled at ERROR. AnnotatedPackages marks our own code as
// the checked, @NullMarked surface; everything outside it (Minecraft, the JDK) stays unannotated and
// is assumed non-null, so NullAway enforces our internal consistency without modelling Minecraft.
// In the loader subprojects this compile also re-checks :common's source merged in by
// wdl.common-merge; AnnotatedPackages keeps the verdict identical to :common's own run.
tasks.named<JavaCompile>("compileJava") {
    options.errorprone {
        disableAllChecks.set(true)
        check("NullAway", CheckSeverity.ERROR)
        option("NullAway:AnnotatedPackages", "world.thearchive")
    }
}

// Production code only. Test code stays @NullMarked for IDE and documentation value but stays
// unchecked: JUnit lifecycle initialization (fields set in @BeforeEach or @BeforeAll) trips
// NullAway's field-initialization analysis with no production payoff.
tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.enabled.set(false)
}
