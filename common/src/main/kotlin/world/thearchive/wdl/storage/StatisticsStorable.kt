package world.thearchive.wdl.storage

import com.google.gson.JsonObject
import net.minecraft.FileUtil
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.stats.Stat
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.CURRENT_VERSION
import world.thearchive.wdl.config
import world.thearchive.wdl.gson
import world.thearchive.wdl.log
import world.thearchive.wdl.storage.Storable
import java.nio.charset.StandardCharsets
import java.nio.file.Files

internal class StatisticsStorable(
    private val player: LocalPlayer?,
    private val stats: Map<Stat<*>, Int>,
) : Storable {
    override fun shouldStore() = config.download.contents.statistics

    override fun store(session: LevelStorageSource.LevelStorageAccess) {
        val player = player ?: return
        if (stats.isEmpty()) return
        val uuid = player.uuid
        val statDirectory = session.getLevelPath(LevelResource.PLAYER_STATS_DIR)

        val json =
            JsonObject().apply {
                add(
                    "stats",
                    JsonObject().apply {
                        stats.entries.groupBy { it.key.type }.forEach { (type, entries) ->
                            val typeObject = JsonObject()
                            entries.forEach { (stat, value) ->
                                // Stat.name is built by Stat.buildName(StatType, value) as
                                // "<typeNs>.<typePath>:<valueNs>.<valuePath>" (locationToKey
                                // replaces ':' with '.'). split(":")[1] grabs the value half,
                                // then replace('.', ':') round-trips the ResourceLocation that
                                // vanilla's saved-stats JSON expects. Sub-angle-C invariant:
                                // assumes the buildName recipe stays "<type>:<value>" with '.'
                                // as the only intra-half separator; any reshape (different
                                // separator, multi-colon, path containing colons) would
                                // silently corrupt the saved-stats JSON keys. javap-verified
                                // at MC 1.21.4 mapping hash 814163857: Stat.buildName calls
                                // locationToKey(typeRL) + ":" + locationToKey(valueRL), and
                                // locationToKey does rl.toString().replace(':', '.').
                                stat.name.split(":").getOrNull(1)?.replace('.', ':')?.let {
                                    typeObject.addProperty(it, value)
                                }
                            }
                            add(BuiltInRegistries.STAT_TYPE.getKey(type).toString(), typeObject)
                        }
                    },
                )
                addProperty("DataVersion", CURRENT_VERSION)
            }

        FileUtil.createDirectoriesSafe(statDirectory)
        Files
            .newBufferedWriter(
                statDirectory.resolve("$uuid.json"),
                StandardCharsets.UTF_8,
            ).use { writer ->
                gson.toJson(json, writer)
            }

        log.info("Saved ${stats.entries.size} stats.")
    }
}
