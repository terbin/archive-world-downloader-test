package world.thearchive.wdl.storage

import com.google.gson.JsonElement
import com.mojang.serialization.JsonOps
import net.minecraft.FileUtil
import net.minecraft.client.player.LocalPlayer
import net.minecraft.server.PlayerAdvancements
import net.minecraft.util.datafix.DataFixTypes
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource
import world.thearchive.wdl.CURRENT_VERSION
import world.thearchive.wdl.config
import world.thearchive.wdl.gson
import world.thearchive.wdl.log
import world.thearchive.wdl.mc
import world.thearchive.wdl.storage.Storable
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.UUID

internal class AdvancementsStorable(
    player: LocalPlayer?,
) : Storable {
    override fun shouldStore() = config.download.contents.advancements

    // Snapshot taken on the caller's thread (the render thread).
    // ClientPacketListener.advancements mutates from the network thread on
    // ClientboundUpdateAdvancementsPacket, so reading progress.entries on
    // the IO drain would race that update. We snap the (uuid, encoded-json)
    // pair eagerly here; store() on IO writes the prebuilt JSON without
    // touching the live player ref.
    private data class Snapshot(
        val uuid: UUID,
        val jsonElement: JsonElement,
        val advancementCount: Int,
    )

    private val snapshot: Snapshot? = takeSnapshot(player)

    private fun takeSnapshot(player: LocalPlayer?): Snapshot? {
        if (player == null) return null
        val progress = player.connection?.advancements?.progress ?: return null
        val progressMap =
            progress.entries
                .filter { it.value.hasProgress() }
                .associate { it.key.id to it.value }
        val codec =
            DataFixTypes.ADVANCEMENTS.wrapCodec(
                PlayerAdvancements.Data.CODEC,
                mc.fixerUpper,
                CURRENT_VERSION,
            )
        val jsonElement =
            codec
                .encodeStart(
                    JsonOps.INSTANCE,
                    PlayerAdvancements.Data(progressMap),
                ).getOrThrow() as JsonElement
        return Snapshot(player.uuid, jsonElement, progressMap.size)
    }

    override fun store(session: LevelStorageSource.LevelStorageAccess) {
        val snapshot = snapshot ?: return

        val advancements = session.getLevelPath(LevelResource.PLAYER_ADVANCEMENTS_DIR)
        FileUtil.createDirectoriesSafe(advancements)
        Files
            .newBufferedWriter(
                advancements.resolve("${snapshot.uuid}.json"),
                StandardCharsets.UTF_8,
            ).use { writer ->
                gson.toJson(snapshot.jsonElement, writer)
            }

        log.info("Saved ${snapshot.advancementCount} advancements.")
    }
}
