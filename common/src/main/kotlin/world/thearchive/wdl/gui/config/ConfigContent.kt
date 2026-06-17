package world.thearchive.wdl.gui.config

import net.minecraft.client.gui.components.OptionsList
import net.minecraft.network.chat.Component
import world.thearchive.wdl.config.MarkerColor
import world.thearchive.wdl.config.WdlConfig

private fun markerColorCaption(color: MarkerColor): Component = Component.translatable("wdl.config.color.${color.name.lowercase()}")

private fun overlayColorOptions(brandDefault: MarkerColor): List<MarkerColor> = listOf(brandDefault) + MarkerColor.ALTERNATIVES

@Suppress("LongMethod")
internal fun RowFactory.populateDownloadTab(list: OptionsList) {
    list.addToggleRow(
        "wdl.config.download.auto_download",
        live.download::autoDownload,
        defaults.download.autoDownload,
    )

    list.addSectionHeader("wdl.config.download.contents")
    list.addToggleRow(
        "wdl.config.download.contents.chunks",
        live.download.contents::chunks,
        defaults.download.contents.chunks,
    )
    list.addToggleRow(
        "wdl.config.download.contents.entities",
        live.download.contents::entities,
        defaults.download.contents.entities,
    )
    list.addToggleRow(
        "wdl.config.download.contents.players",
        live.download.contents::players,
        defaults.download.contents.players,
    )
    list.addToggleRow(
        "wdl.config.download.contents.ender_chest",
        live.download.contents::enderChest,
        defaults.download.contents.enderChest,
    )
    list.addToggleRow(
        "wdl.config.download.contents.item_location_data",
        live.download.contents::itemLocationData,
        defaults.download.contents.itemLocationData,
    )
    list.addToggleRow(
        "wdl.config.download.contents.maps",
        live.download.contents::maps,
        defaults.download.contents.maps,
    )
    list.addToggleRow(
        "wdl.config.download.contents.advancements",
        live.download.contents::advancements,
        defaults.download.contents.advancements,
    )
    list.addToggleRow(
        "wdl.config.download.contents.statistics",
        live.download.contents::statistics,
        defaults.download.contents.statistics,
    )
    list.addToggleRow(
        "wdl.config.download.contents.skip_void_chunks",
        live.download.contents::skipVoidChunks,
        defaults.download.contents.skipVoidChunks,
    )
    list.addToggleRow(
        "wdl.config.download.contents.reload_block_entities",
        live.download.contents::reloadBlockEntities,
        defaults.download.contents.reloadBlockEntities,
    )
    list.addToggleRow(
        "wdl.config.download.contents.chunk_log",
        live.download.contents::chunkLog,
        defaults.download.contents.chunkLog,
    )

    list.addSectionHeader("wdl.config.download.entity_behavior")
    val behaviorMaster = live.download.entityBehavior::modifyEntityBehavior
    list.addToggleRow(
        "wdl.config.download.entity_behavior.modify_entity_behavior",
        behaviorMaster,
        defaults.download.entityBehavior.modifyEntityBehavior,
    )
    list.addToggleRow(
        "wdl.config.download.entity_behavior.no_ai",
        live.download.entityBehavior::noAI,
        defaults.download.entityBehavior.noAI,
        gatedBy = behaviorMaster,
    )
    list.addToggleRow(
        "wdl.config.download.entity_behavior.no_gravity",
        live.download.entityBehavior::noGravity,
        defaults.download.entityBehavior.noGravity,
        gatedBy = behaviorMaster,
    )
    list.addToggleRow(
        "wdl.config.download.entity_behavior.invulnerable",
        live.download.entityBehavior::invulnerable,
        defaults.download.entityBehavior.invulnerable,
        gatedBy = behaviorMaster,
    )
    list.addToggleRow(
        "wdl.config.download.entity_behavior.silent",
        live.download.entityBehavior::silent,
        defaults.download.entityBehavior.silent,
        gatedBy = behaviorMaster,
    )
    list.addToggleRow(
        "wdl.config.download.entity_behavior.force_mob_persistence",
        live.download.entityBehavior::forceMobPersistence,
        defaults.download.entityBehavior.forceMobPersistence,
        gatedBy = behaviorMaster,
    )

    list.addSectionHeader("wdl.config.download.output")
    list.addToggleRow(
        "wdl.config.download.output.auto_backup_before_merge",
        live.download.output::autoBackupBeforeMerge,
        defaults.download.output.autoBackupBeforeMerge,
    )
    list.addToggleRow(
        "wdl.config.download.output.archive_as_zip",
        live.download.output::archiveAsZip,
        defaults.download.output.archiveAsZip,
    )
    list.addToggleRow(
        "wdl.config.download.output.append_date_suffix",
        live.download.output::appendDateSuffix,
        defaults.download.output.appendDateSuffix,
    )
    list.addToggleRow(
        "wdl.config.download.output.append_zip_timestamp_suffix",
        live.download.output::appendZipTimestampSuffix,
        defaults.download.output.appendZipTimestampSuffix,
    )
}

// 16 rows in three subgroups (Generation, Game Rules, World Defaults). Each
// row carries three positional arguments (key, binding, default), and gated rows
// add a fourth. The mechanical three-way split landed earlier as a LongMethod
// workaround; it added no semantic structure beyond the section comments and
// gets traded back for one @Suppress here.
@Suppress("LongMethod")
internal fun RowFactory.populateWorldTab(list: OptionsList) {
    list.addSectionHeader("wdl.config.world.generation")
    list.addEnumCycleRow(
        "wdl.config.world.generation.world_type",
        live.world.generation::type,
        defaults.world.generation.type,
        WdlConfig.World.Generation.GeneratorType.entries,
        { type -> Component.translatable("wdl.config.enum.generator_type.${type.name.lowercase()}") },
    )
    list.addLongFieldRow(
        "wdl.config.world.generation.seed",
        live.world.generation::seed,
        defaults.world.generation.seed,
    )
    list.addToggleRow(
        "wdl.config.world.generation.generate_features",
        live.world.generation::generateFeatures,
        defaults.world.generation.generateFeatures,
    )
    list.addToggleRow(
        "wdl.config.world.generation.skip_experimental_world_warning",
        live.world.generation::skipExperimentalWorldWarning,
        defaults.world.generation.skipExperimentalWorldWarning,
    )

    list.addSectionHeader("wdl.config.world.game_rules")
    val gameRulesMaster = live.world.gameRules::modifyGameRules
    list.addToggleRow(
        "wdl.config.world.game_rules.modify_game_rules",
        gameRulesMaster,
        defaults.world.gameRules.modifyGameRules,
    )
    list.addToggleRow(
        "wdl.config.world.game_rules.keep_inventory",
        live.world.gameRules::keepInventory,
        defaults.world.gameRules.keepInventory,
        gatedBy = gameRulesMaster,
    )
    list.addToggleRow(
        "wdl.config.world.game_rules.do_mob_spawning",
        live.world.gameRules::doMobSpawning,
        defaults.world.gameRules.doMobSpawning,
        gatedBy = gameRulesMaster,
    )
    list.addToggleRow(
        "wdl.config.world.game_rules.do_daylight_cycle",
        live.world.gameRules::doDaylightCycle,
        defaults.world.gameRules.doDaylightCycle,
        gatedBy = gameRulesMaster,
    )
    list.addToggleRow(
        "wdl.config.world.game_rules.do_mob_griefing",
        live.world.gameRules::doMobGriefing,
        defaults.world.gameRules.doMobGriefing,
        gatedBy = gameRulesMaster,
    )
    list.addToggleRow(
        "wdl.config.world.game_rules.do_weather_cycle",
        live.world.gameRules::doWeatherCycle,
        defaults.world.gameRules.doWeatherCycle,
        gatedBy = gameRulesMaster,
    )
    list.addToggleRow(
        "wdl.config.world.game_rules.do_fire_tick",
        live.world.gameRules::doFireTick,
        defaults.world.gameRules.doFireTick,
        gatedBy = gameRulesMaster,
    )
    list.addToggleRow(
        "wdl.config.world.game_rules.do_vines_spread",
        live.world.gameRules::doVinesSpread,
        defaults.world.gameRules.doVinesSpread,
        gatedBy = gameRulesMaster,
    )
    list.addToggleRow(
        "wdl.config.world.game_rules.do_trader_spawning",
        live.world.gameRules::doTraderSpawning,
        defaults.world.gameRules.doTraderSpawning,
        gatedBy = gameRulesMaster,
    )
    list.addToggleRow(
        "wdl.config.world.game_rules.do_patrol_spawning",
        live.world.gameRules::doPatrolSpawning,
        defaults.world.gameRules.doPatrolSpawning,
        gatedBy = gameRulesMaster,
    )
    list.addToggleRow(
        "wdl.config.world.game_rules.do_warden_spawning",
        live.world.gameRules::doWardenSpawning,
        defaults.world.gameRules.doWardenSpawning,
        gatedBy = gameRulesMaster,
    )

    list.addSectionHeader("wdl.config.world.world_defaults")
    val worldDefaultsMaster = live.world.worldDefaults::modifyWorldDefaults
    list.addToggleRow(
        "wdl.config.world.world_defaults.modify_world_defaults",
        worldDefaultsMaster,
        defaults.world.worldDefaults.modifyWorldDefaults,
    )
    list.addToggleRow(
        "wdl.config.world.world_defaults.force_creative_game_mode",
        live.world.worldDefaults::forceCreativeGameMode,
        defaults.world.worldDefaults.forceCreativeGameMode,
        gatedBy = worldDefaultsMaster,
    )
    list.addToggleRow(
        "wdl.config.world.world_defaults.force_noon",
        live.world.worldDefaults::forceNoon,
        defaults.world.worldDefaults.forceNoon,
        gatedBy = worldDefaultsMaster,
    )
    list.addToggleRow(
        "wdl.config.world.world_defaults.force_clear_weather",
        live.world.worldDefaults::forceClearWeather,
        defaults.world.worldDefaults.forceClearWeather,
        gatedBy = worldDefaultsMaster,
    )
    list.addToggleRow(
        "wdl.config.world.world_defaults.force_non_hardcore",
        live.world.worldDefaults::forceNonHardcore,
        defaults.world.worldDefaults.forceNonHardcore,
        gatedBy = worldDefaultsMaster,
    )
}

internal fun RowFactory.populateDisplayTab(list: OptionsList) {
    list.addSectionHeader("wdl.config.display.hud_position")
    list.addEnumCycleRow(
        "wdl.config.display.hud_position.anchor",
        live.display.hudPosition::anchor,
        defaults.display.hudPosition.anchor,
        WdlConfig.Display.HudPosition.Anchor.entries,
        { anchor -> Component.translatable("wdl.config.enum.anchor.${anchor.name.lowercase()}") },
    )
    list.addIntSliderRow(
        "wdl.config.display.hud_position.offset_x",
        live.display.hudPosition::offsetX,
        defaults.display.hudPosition.offsetX,
        min = -200,
        max = 200,
        valueFormat = { value -> Component.translatable("wdl.config.display.hud_position.offset_x.value", value) },
    )
    list.addIntSliderRow(
        "wdl.config.display.hud_position.offset_y",
        live.display.hudPosition::offsetY,
        defaults.display.hudPosition.offsetY,
        min = -200,
        max = 200,
        valueFormat = { value -> Component.translatable("wdl.config.display.hud_position.offset_y.value", value) },
    )

    list.addSectionHeader("wdl.config.display.hud_style")
    list.addToggleRow(
        "wdl.config.display.hud_style.detailed_hud",
        live.display.hudStyle::detailedHud,
        defaults.display.hudStyle.detailedHud,
    )
    list.addToggleRow(
        "wdl.config.display.hud_style.hud_background",
        live.display.hudStyle::hudBackground,
        defaults.display.hudStyle.hudBackground,
    )
    list.addCaptureBarOpacityRow(
        "wdl.config.display.hud_style.capture_bar_opacity",
        live.display.hudStyle::captureBarColor,
        defaults.display.hudStyle.captureBarColor,
    )
    list.addIntSliderRow(
        "wdl.config.display.hud_style.done_linger_seconds",
        live.display.hudStyle::doneLingerSeconds,
        defaults.display.hudStyle.doneLingerSeconds,
        min = 0,
        max = 30,
        valueFormat = { value -> Component.translatable("wdl.config.display.hud_style.done_linger_seconds.value", value) },
    )

    list.addSectionHeader("wdl.config.display.overlays")
    val overlaysMaster = live.display.overlays::renderNotYetCachedContainers
    list.addToggleRow(
        "wdl.config.display.overlays.render_not_yet_cached_containers",
        overlaysMaster,
        defaults.display.overlays.renderNotYetCachedContainers,
    )
    list.addIntSliderRow(
        "wdl.config.display.overlays.container_outline_distance",
        live.display.overlays::containerOutlineDistance,
        defaults.display.overlays.containerOutlineDistance,
        min = 0,
        max = 256,
        valueFormat = { value -> Component.translatable("wdl.config.display.overlays.container_outline_distance.value", value) },
        gatedBy = overlaysMaster,
    )
    list.addEnumCycleRow(
        "wdl.config.display.overlays.unscanned_container_color",
        live.display.overlays::unscannedContainerColor,
        defaults.display.overlays.unscannedContainerColor,
        overlayColorOptions(defaults.display.overlays.unscannedContainerColor),
        ::markerColorCaption,
        gatedBy = overlaysMaster,
    )
    list.addEnumCycleRow(
        "wdl.config.display.overlays.recovered_contents_container_color",
        live.display.overlays::recoveredContentsContainerColor,
        defaults.display.overlays.recoveredContentsContainerColor,
        overlayColorOptions(defaults.display.overlays.recoveredContentsContainerColor),
        ::markerColorCaption,
        gatedBy = overlaysMaster,
    )
    if (xaeroPresent) {
        list.addEnumCycleRow(
            "wdl.config.display.overlays.xaero_plus_highlight_color",
            live.display.overlays::xaeroPlusHighlightColor,
            defaults.display.overlays.xaeroPlusHighlightColor,
            overlayColorOptions(defaults.display.overlays.xaeroPlusHighlightColor),
            ::markerColorCaption,
            gatedBy = overlaysMaster,
        )
    }

    list.addSectionHeader("wdl.config.display.notifications")
    list.addToggleRow(
        "wdl.config.display.notifications.show_toasts",
        live.display.notifications::showToasts,
        defaults.display.notifications.showToasts,
    )
    list.addToggleRow(
        "wdl.config.display.notifications.show_chat_messages",
        live.display.notifications::showChatMessages,
        defaults.display.notifications.showChatMessages,
    )
    list.addToggleRow(
        "wdl.config.display.notifications.check_for_updates",
        live.display.notifications::checkForUpdates,
        defaults.display.notifications.checkForUpdates,
    )
}

internal fun RowFactory.populateDebugTab(list: OptionsList) {
    list.addToggleRow("wdl.config.debug.log_settings", live.debug::logSettings, defaults.debug.logSettings)
    list.addToggleRow("wdl.config.debug.log_saved_chunks", live.debug::logSavedChunks, defaults.debug.logSavedChunks)
    list.addToggleRow("wdl.config.debug.log_saved_entities", live.debug::logSavedEntities, defaults.debug.logSavedEntities)
    list.addToggleRow("wdl.config.debug.log_saved_containers", live.debug::logSavedContainers, defaults.debug.logSavedContainers)
    list.addToggleRow("wdl.config.debug.log_saved_maps", live.debug::logSavedMaps, defaults.debug.logSavedMaps)
    list.addToggleRow(
        "wdl.config.debug.log_compression_progress",
        live.debug::logCompressionProgress,
        defaults.debug.logCompressionProgress,
    )
    list.addToggleRow(
        "wdl.config.debug.log_seeding_phase_drops",
        live.debug::logSeedingPhaseDrops,
        defaults.debug.logSeedingPhaseDrops,
    )
    list.addToggleRow(
        "wdl.config.debug.log_outline_cull_counters",
        live.debug::logOutlineCullCounters,
        defaults.debug.logOutlineCullCounters,
    )
}
