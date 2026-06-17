package world.thearchive.wdl.storage

import net.minecraft.SharedConstants
import net.minecraft.Util
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.server.IntegratedServer
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.NbtUtils
import net.minecraft.nbt.StringTag
import net.minecraft.world.flag.FeatureFlags
import net.minecraft.world.level.GameRules
import net.minecraft.world.level.GameType
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess
import world.thearchive.wdl.CURRENT_VERSION
import world.thearchive.wdl.DAT_EXTENSION
import world.thearchive.wdl.capture.CaptureController
import world.thearchive.wdl.capture.Notifier
import world.thearchive.wdl.config
import world.thearchive.wdl.config.WdlConfig.World.Generation.GeneratorType
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.Storable
import world.thearchive.wdl.storage.cache.SessionCache
import world.thearchive.wdl.toByte
import java.io.File
import java.io.IOException
import kotlin.time.Clock

/**
 * Builds and writes level.dat for a capture.
 *
 * Unlike the chunk path (which now delegates to MC's own serializer via
 * [ChunkStorable.compound]/[net.minecraft.world.level.chunk.storage.SerializableChunkData.write]), level.dat is deliberately built by
 * hand and cannot reuse [net.minecraft.world.level.storage.PrimaryLevelData.createTag]: that is an instance method on a
 * [net.minecraft.world.level.storage.PrimaryLevelData], which a multiplayer [ClientLevel] never has, and it serializes a real
 * [net.minecraft.world.level.levelgen.WorldGenSettings] the client never receives (hence [generatorMockNbt] fabricates one).
 * Reaching it would mean rebuilding the heavy, version-fragile server bootstrap to replace a few
 * stable scalar writes. The file IO and the structured pieces that *are* reachable client-side
 * already reuse MC ([NbtIo]/[Util.safeReplaceFile], [GameRules.createTag],
 * [net.minecraft.world.level.border.WorldBorder.Settings.write], `player.saveWithoutId`); only top-level scalars and the mocked
 * world-gen settings are authored here, plus the capture-specific overrides (forced game mode,
 * time, weather; stripped `LastDeathLocation`; multiplayer game rules).
 *
 * The constructor runs on the caller's thread (the render thread, from
 * [CaptureController.stop]) and eagerly builds the level.dat NBT. [store] on the IO
 * drain thread then writes that prebuilt tag, never reaching back into the live
 * `mc.player` / `mc.singleplayerServer` / [ClientLevel] references which the
 * render/network threads keep mutating. The construction-time work covers the
 * `player.saveWithoutId` walk over LocalPlayer's inventory, `level.gameTime`,
 * `level.worldBorder`, `integratedServer.worldData.overworldData().gameRules`, and
 * [ClientLevel.enabledFeatures] (every live MC read this storeable performs).
 */
internal class LevelDataStorable(
    player: LocalPlayer?,
    networkHandler: ClientPacketListener?,
    integratedServer: IntegratedServer?,
) : Storable {
    // Built on the calling thread; store() on IO just writes this tag.
    private val prebuiltDataNbt: CompoundTag = serializeLevelData(player, networkHandler, integratedServer)

    override fun shouldStore() = true

    /**
     * See [net.minecraft.world.level.storage.LevelStorage.Session.backupLevelDataFile]
     */
    override fun store(session: LevelStorageAccess) {
        val resultingFile = session.getLevelPath(LevelResource.ROOT).toFile()
        // if we save an empty level.dat, clients will crash when opening the SP worlds screen
        if (prebuiltDataNbt.isEmpty) {
            log.error("Refusing to write empty level.dat for ${resultingFile.path}")
            return
        }
        val levelNbt =
            CompoundTag().apply {
                put("Data", prebuiltDataNbt)
            }

        try {
            val newFile = File.createTempFile("level", DAT_EXTENSION, resultingFile).toPath()
            NbtIo.writeCompressed(levelNbt, newFile)
            val backup = session.getLevelPath(LevelResource.OLD_LEVEL_DATA_FILE)
            val current = session.getLevelPath(LevelResource.LEVEL_DATA_FILE)
            Util.safeReplaceFile(current, newFile, backup)
            log.info("Saved level data.")
        } catch (exception: IOException) {
            Notifier.sendError(
                "wdl.log.error.failed_to_save_level",
                resultingFile.path,
                exception.localizedMessage,
            )
        }
    }

    /**
     * See [net.minecraft.world.level.LevelProperties.updateProperties]
     */
    private fun serializeLevelData(
        player: LocalPlayer?,
        networkHandler: ClientPacketListener?,
        integratedServer: IntegratedServer?,
    ) = CompoundTag().apply {
        if (player == null) return@apply

        putVersionBlock(networkHandler)
        put("WorldGenSettings", generatorMockNbt())
        putInt("GameType", resolveGameType(player, networkHandler, integratedServer))

        val levelData = player.level().levelData
        putInt("SpawnX", levelData.spawnPos.x)
        putInt("SpawnY", levelData.spawnPos.y)
        putInt("SpawnZ", levelData.spawnPos.z)
        putFloat("SpawnAngle", levelData.spawnAngle)
        putString("LevelName", CaptureController.currentLevelDisplayName)
        putLong("LastPlayed", Clock.System.now().toEpochMilliseconds())

        putTimeAndWeather(player, integratedServer)
        putWorldBorderAndDifficulty(player)

        put("GameRules", buildGameRules(player, integratedServer))
        put("Player", buildPlayerData(player))

        putUnreceivableDefaults()
    }

    /**
     * Capture/version metadata. `WasModded=false` marks the save as vanilla-clean,
     * `ServerBrands` echoes the server's brand string when present, the `Version`
     * compound plus `DataVersion` stamp the running MC version, and the bare
     * `version` is the Anvil level-format version (19133, fixed for this MC line).
     */
    private fun CompoundTag.putVersionBlock(networkHandler: ClientPacketListener?) {
        networkHandler?.serverBrand()?.let {
            put("ServerBrands", ListTag().apply { add(StringTag.valueOf(it)) })
        }
        putBoolean("WasModded", false)
        put(
            "Version",
            CompoundTag().apply {
                putString("Name", SharedConstants.getCurrentVersion().name)
                putInt("Id", CURRENT_VERSION)
                putBoolean("Snapshot", !SharedConstants.getCurrentVersion().isStable)
                putString("Series", SharedConstants.getCurrentVersion().dataVersion.series)
            },
        )
        NbtUtils.addCurrentDataVersion(this)
        putInt("version", 19133)
    }

    private fun resolveGameType(
        player: LocalPlayer,
        networkHandler: ClientPacketListener?,
        integratedServer: IntegratedServer?,
    ): Int {
        val worldDefaults = config.world.worldDefaults
        if (worldDefaults.modifyWorldDefaults && worldDefaults.forceCreativeGameMode) return GameType.CREATIVE.id
        return networkHandler
            ?.listedOnlinePlayers
            ?.find { it.profile.id == player.uuid }
            ?.gameMode
            ?.id
            ?: integratedServer?.defaultGameType?.id
            ?: GameType.SURVIVAL.id
    }

    private fun CompoundTag.putTimeAndWeather(
        player: LocalPlayer,
        integratedServer: IntegratedServer?,
    ) {
        val worldDefaults = config.world.worldDefaults
        val level = player.level()
        putLong("Time", level.gameTime)
        putLong("DayTime", if (worldDefaults.modifyWorldDefaults && worldDefaults.forceNoon) 6000L else level.dayTime)

        // Weather countdown timers (rainTime/thunderTime/clearWeatherTime) are not
        // received client-side; defaulted in putUnreceivableDefaults.
        val clearWeather = worldDefaults.modifyWorldDefaults && worldDefaults.forceClearWeather
        putBoolean("raining", !clearWeather && level.isRaining)
        putBoolean("thundering", !clearWeather && level.isThundering)

        putBoolean(
            "hardcore",
            !(worldDefaults.modifyWorldDefaults && worldDefaults.forceNonHardcore) && integratedServer?.isHardcore == true,
        )
    }

    private fun CompoundTag.putWorldBorderAndDifficulty(player: LocalPlayer) {
        player
            .level()
            .worldBorder
            .createSettings()
            .write(this)
        putByte(
            "Difficulty",
            player
                .level()
                .levelData.difficulty.id
                .toByte(),
        )
        // The client never learns whether the server locked difficulty; default unlocked.
        putBoolean("DifficultyLocked", false)
    }

    private fun buildPlayerData(player: LocalPlayer): CompoundTag =
        CompoundTag().apply {
            player.saveWithoutId(this)
            remove("LastDeathLocation") // can contain sensitive information
            // level.dat's Player tag is what SP loads for the user when they open the
            // captured world; like the per-uuid playerdata write it sees the empty
            // post-respawn enderChestInventory on the final-dimension LocalPlayer, so
            // the same mirror has to land here too. Inventory is server-synced across
            // respawn, so saveWithoutId already carries it.
            injectEnderItems(this, SessionCache.capturedEnderItems, player.registryAccess())
            ItemCoordinateScrub.scrubUnlessKept(this)
            putString("Dimension", resolveCanonicalDimensionID(player.level() as ClientLevel))
            val worldDefaults = config.world.worldDefaults
            if (worldDefaults.modifyWorldDefaults && worldDefaults.forceCreativeGameMode) {
                putInt("playerGameType", GameType.CREATIVE.id)
            }
        }

    /**
     * Promote the player's current dimension to its canonical ID by TYPE, so SP loads find
     * the captured chunks where `ChunkStorable.dimensionPath` routed them. A Bukkit/Multiverse
     * overworld-typed world reaches the client under a custom dimension ID like
     * `minecraft:worlds/foo/bar`, but its chunks are saved at `region/` (vanilla overworld
     * location); writing the custom ID into Player.Dimension would make SP look for those
     * chunks at `dimensions/minecraft/worlds/foo/bar/` and regenerate fresh terrain. For
     * vanilla-typed dims we emit the canonical ID; for true datapack types we preserve the
     * full ID (SP cannot load without the pack anyway, but level.dat stays internally
     * consistent in case the user installs the pack later).
     */
    private fun resolveCanonicalDimensionID(level: ClientLevel): String =
        when (level.vanillaTypeOrNull()) {
            VanillaDimension.OVERWORLD -> "minecraft:overworld"
            VanillaDimension.NETHER -> "minecraft:the_nether"
            VanillaDimension.END -> "minecraft:the_end"
            null -> level.dimension().location().toString()
        }

    /**
     * Fixed level.dat fields a multiplayer client never receives from the server. They
     * are written with vanilla defaults so the captured save opens correctly as a
     * singleplayer world: the weather and wandering-trader countdown timers start at
     * zero, `allowCommands` lets the user run commands in their copy, `initialized=true`
     * stops MC re-running world generation, and the dragon-fight / boss-event /
     * scheduled-event containers start empty.
     */
    private fun CompoundTag.putUnreceivableDefaults() {
        putInt("clearWeatherTime", 0)
        putInt("rainTime", 0)
        putInt("thunderTime", 0)
        putBoolean("allowCommands", true)
        putBoolean("initialized", true)
        put("DragonFight", CompoundTag())
        put("CustomBossEvents", CompoundTag())
        put("ScheduledEvents", ListTag())
        putInt("WanderingTraderSpawnDelay", 0)
        putInt("WanderingTraderSpawnChance", 0)
    }

    private fun buildGameRules(
        player: LocalPlayer,
        integratedServer: IntegratedServer?,
    ): CompoundTag {
        // SP: use the integrated server's live rule set (carries any per-world
        // changes). MP: integratedServer is null and the client never receives
        // the server's rules, so default-construct a GameRules(featureSet) to
        // get the full vanilla-default rule set on MP captures too. 1.21.4 has
        // no GameRules.createCodec; GameRules.toNbt() emits the string-form
        // NBT shape vanilla level.dat uses ("true"/"false" string values).
        val featureSet =
            (player.level() as? ClientLevel)?.enabledFeatures()
                ?: FeatureFlags.DEFAULT_FLAGS
        val source =
            integratedServer?.worldData?.overworldData()?.gameRules
                ?: GameRules(featureSet)
        val base = source.createTag()

        val setting = config.world.gameRules
        if (!setting.modifyGameRules) return base

        return base.apply {
            putString(GameRules.RULE_DO_WARDEN_SPAWNING.id, setting.doWardenSpawning.toString())
            putString(GameRules.RULE_DOFIRETICK.id, setting.doFireTick.toString())
            putString(GameRules.RULE_DO_VINES_SPREAD.id, setting.doVinesSpread.toString())
            putString(GameRules.RULE_DOMOBSPAWNING.id, setting.doMobSpawning.toString())
            putString(GameRules.RULE_DAYLIGHT.id, setting.doDaylightCycle.toString())
            putString(GameRules.RULE_KEEPINVENTORY.id, setting.keepInventory.toString())
            putString(GameRules.RULE_MOBGRIEFING.id, setting.doMobGriefing.toString())
            putString(GameRules.RULE_DO_TRADER_SPAWNING.id, setting.doTraderSpawning.toString())
            putString(GameRules.RULE_DO_PATROL_SPAWNING.id, setting.doPatrolSpawning.toString())
            putString(GameRules.RULE_WEATHER_CYCLE.id, setting.doWeatherCycle.toString())
        }
    }

    private fun generatorMockNbt() =
        CompoundTag().apply {
            putLong("seed", config.world.generation.seed)
            putByte(
                "generate_features",
                config.world.generation.generateFeatures
                    .toByte(),
            )

            // Always emit exactly the three vanilla dimensions, regardless of how many worlds the
            // source server actually exposes. Bukkit/Paper/Multiverse servers report dozens of
            // custom-ID worlds through networkHandler.levels(); previously each got its own
            // `dimensions/<custom-path>/` folder created by MC on load (the "saves all world
            // folders even though I'm only in 1" symptom) and SP could not find the captured
            // chunks because Player.Dimension pointed at the custom-ID empty folder rather than
            // at the canonical-ID one where ChunkStorable.dimensionPath routes overworld/nether/
            // end-typed captures. The SP save mirrors a fresh vanilla SP save: three vanilla dims,
            // captured chunks land in whichever of the three the source dimension's TYPE maps to.
            put(
                "dimensions",
                CompoundTag().apply {
                    put("minecraft:overworld", vanillaDimensionEntry("overworld"))
                    put("minecraft:the_nether", vanillaDimensionEntry("the_nether"))
                    put("minecraft:the_end", vanillaDimensionEntry("the_end"))
                },
            )
        }

    private fun vanillaDimensionEntry(path: String) =
        CompoundTag().apply {
            putString("type", "minecraft:$path")
            put("generator", buildGeneratorTag(path))
        }

    private fun buildGeneratorTag(path: String) =
        CompoundTag().apply {
            // Bind the when value so Kotlin enforces enum exhaustiveness;
            // statement-form `when` over an enum would compile silently if a
            // future GeneratorType were added and would produce an empty
            // generator tag.
            val ignored: Unit =
                when (config.world.generation.type) {
                    GeneratorType.VOID -> voidGenerator()
                    GeneratorType.DEFAULT -> defaultGenerator(path)
                    GeneratorType.FLAT -> flatGenerator()
                }
        }

    private fun CompoundTag.voidGenerator() {
        put(
            "settings",
            CompoundTag().apply {
                putByte("features", 1)
                putString("biome", "minecraft:the_void")
                put(
                    "layers",
                    ListTag().apply {
                        add(
                            CompoundTag().apply {
                                putString("block", "minecraft:air")
                                putInt("height", 1)
                            },
                        )
                    },
                )
                put("structure_overrides", ListTag())
                putByte("lakes", 0)
            },
        )
        putString("type", "minecraft:flat")
    }

    private fun CompoundTag.defaultGenerator(path: String) {
        when (path) {
            "the_nether" -> {
                put(
                    "biome_source",
                    CompoundTag().apply {
                        putString("preset", "minecraft:nether")
                        putString("type", "minecraft:multi_noise")
                    },
                )
                putString("settings", "minecraft:nether")
                putString("type", "minecraft:noise")
            }

            "the_end" -> {
                put(
                    "biome_source",
                    CompoundTag().apply {
                        putString("type", "minecraft:the_end")
                    },
                )
                putString("settings", "minecraft:end")
                putString("type", "minecraft:noise")
            }

            else -> {
                put(
                    "biome_source",
                    CompoundTag().apply {
                        putString("preset", "minecraft:overworld")
                        putString("type", "minecraft:multi_noise")
                    },
                )
                putString("settings", "minecraft:overworld")
                putString("type", "minecraft:noise")
            }
        }
    }

    private fun CompoundTag.flatGenerator() {
        put(
            "settings",
            CompoundTag().apply {
                putString("biome", "minecraft:plains")
                putByte("features", 0)
                putByte("lakes", 0)
                put(
                    "layers",
                    ListTag().apply {
                        add(
                            CompoundTag().apply {
                                putString("block", "minecraft:bedrock")
                                putInt("height", 1)
                            },
                        )
                        add(
                            CompoundTag().apply {
                                putString("block", "minecraft:dirt")
                                putInt("height", 2)
                            },
                        )
                        add(
                            CompoundTag().apply {
                                putString("block", "minecraft:grass_block")
                                putInt("height", 1)
                            },
                        )
                    },
                )
                put(
                    "structure_overrides",
                    ListTag().apply {
                        add(StringTag.valueOf("minecraft:strongholds"))
                        add(StringTag.valueOf("minecraft:villages"))
                    },
                )
            },
        )
        putString("type", "minecraft:flat")
    }
}
