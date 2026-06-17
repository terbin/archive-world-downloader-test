// Toolchain plugins live entirely in the build-logic convention plugins (§C(i)).
// Subprojects apply wdl-multiloader-base / wdl-multiloader-platform alongside
// their loader plugin (fabric-loom-remap for :common/:fabric, net.neoforged.moddev
// for :neoforge). The mod-publish-plugin is declared here with apply false so each
// loader subproject's publishMods configuration shares one catalog-pinned version.

plugins {
    alias(libs.plugins.mod.publish.plugin) apply false
}
