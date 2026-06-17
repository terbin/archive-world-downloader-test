package world.thearchive.wdl.config

internal class WdlConfig {
    val download = Download()

    val world = World()

    val display = Display()

    val debug = Debug()

    // Drives WdlMigration's version branch.
    var configVersion: Int = CURRENT_CONFIG_VERSION

    class Download {
        var autoDownload = false
        val output = Output()
        val contents = Contents()
        val entityBehavior = EntityBehavior()

        class Output {
            var autoBackupBeforeMerge = true
            var archiveAsZip = true
            var appendDateSuffix = true
            var appendZipTimestampSuffix = false
        }

        class Contents {
            var chunks = true
            var entities = true
            var players = true
            var enderChest = true
            var itemLocationData = false
            var maps = true
            var advancements = true
            var statistics = true
            var skipVoidChunks = false
            var reloadBlockEntities = true
            var chunkLog = false
        }

        class EntityBehavior {
            var modifyEntityBehavior = false
            var noAI = true
            var noGravity = true
            var invulnerable = true
            var silent = true
            var forceMobPersistence = false
        }
    }

    class World {
        val generation = Generation()
        val gameRules = GameRules()
        val worldDefaults = WorldDefaults()

        class Generation {
            var type = GeneratorType.VOID
            var generateFeatures = false
            var seed = 0L
            var skipExperimentalWorldWarning = true

            enum class GeneratorType {
                VOID,
                DEFAULT,
                FLAT,
            }
        }

        class GameRules {
            var modifyGameRules = true

            var doWardenSpawning = false
            var doFireTick = false
            var doVinesSpread = false
            var doMobSpawning = false
            var doDaylightCycle = false
            var doWeatherCycle = false
            var keepInventory = true
            var doMobGriefing = false
            var doTraderSpawning = false
            var doPatrolSpawning = false
        }

        class WorldDefaults {
            var modifyWorldDefaults = true

            var forceCreativeGameMode = true
            var forceNonHardcore = true
            var forceNoon = true
            var forceClearWeather = true
        }
    }

    class Display {
        val hudPosition = HudPosition()
        val hudStyle = HudStyle()
        val overlays = Overlays()
        val notifications = Notifications()

        class HudPosition {
            var anchor: Anchor = Anchor.TOP_CENTER
            var offsetX: Int = 0
            var offsetY: Int = 0

            enum class Anchor {
                TOP_LEFT,
                TOP_CENTER,
                TOP_RIGHT,
                MID_LEFT,
                MID_CENTER,
                MID_RIGHT,
                BOTTOM_LEFT,
                BOTTOM_RIGHT,
            }
        }

        class HudStyle {
            var detailedHud = false
            var hudBackground = false

            // ARGB; alpha drives panel translucency.
            var captureBarColor: Int = 0x90000000.toInt()
            var doneLingerSeconds: Int = 8
        }

        class Overlays {
            var renderNotYetCachedContainers = true

            // One unscanned and one recovered hue cover both block-entity
            // containers and container vehicles (chest boats, chest minecarts):
            // a user reads both as "containers", so they share a color.
            var unscannedContainerColor = MarkerColor.RED
            var recoveredContentsContainerColor = MarkerColor.VIOLET

            // Blocks; sections whose 16x16x16 center sits farther than this
            // from the camera are dropped by forEachVisibleSection.
            // 96 blocks (~1 px line width at 1080p / 70° FOV) is invisible past
            // default, so the default is biased low; users on ultrawide / 4K
            // / wider FOV can raise it.
            var containerOutlineDistance: Int = 96

            // Hue only; XaeroPlusConfig packs the constant highlight alpha onto
            // the rgb before handing it to XaeroPlus's DrawFeatureFactory.
            var xaeroPlusHighlightColor = MarkerColor.TEAL
        }

        class Notifications {
            var showToasts = true
            var showChatMessages = true
            var checkForUpdates = true
        }
    }

    class Debug {
        var logSettings = false
        var logSavedChunks = false
        var logSavedEntities = false
        var logSavedContainers = false
        var logSavedMaps = false
        var logCompressionProgress = false
        var logSeedingPhaseDrops = false
        var logOutlineCullCounters = false
    }
}
