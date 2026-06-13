package world.thearchive.wdl.update

import com.google.gson.JsonSyntaxException
import net.minecraft.SharedConstants
import net.minecraft.Util
import org.apache.logging.log4j.LogManager
import world.thearchive.wdl.LoaderInfo
import world.thearchive.wdl.config
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal data class UpdateAvailability(
    val current: String,
    val latest: String,
)

internal object UpdateCheck {
    private val log = LogManager.getLogger("wdl.update")
    private val started = AtomicBoolean(false)

    @Volatile private var availableUpdate: UpdateAvailability? = null

    var chatShownThisLaunch: Boolean = false
        private set
    var bannerDismissedThisLaunch: Boolean = false
        private set

    fun available(): UpdateAvailability? = availableUpdate

    fun markChatShown() {
        chatShownThisLaunch = true
    }

    fun dismissBanner() {
        bannerDismissedThisLaunch = true
    }

    fun start() {
        if (!config.display.notifications.checkForUpdates) return
        if (!started.compareAndSet(false, true)) return
        val loaderName = LoaderInfo.loader().name()
        val mcVersion = SharedConstants.getCurrentVersion().getName()
        val modVersion = LoaderInfo.version()
        Util.nonCriticalIoPool().execute {
            availableUpdate = runFetch(loaderName, mcVersion, modVersion)
        }
    }

    private fun runFetch(
        loaderName: String,
        mcVersion: String,
        modVersion: String,
    ): UpdateAvailability? {
        return try {
            val body = ModrinthClient.fetchVersions(loaderName, mcVersion, modVersion)
            val versions = ModrinthClient.parse(body)
            val latest =
                versions.firstOrNull() ?: run {
                    log.debug("No matching listed releases for loader={} mc={}", loaderName, mcVersion)
                    return null
                }
            val comparison =
                Semver.compare(modVersion, latest) ?: run {
                    log.warn("Could not compare semver: '{}' (running) vs '{}' (latest)", modVersion, latest)
                    return null
                }
            if (comparison < 0) UpdateAvailability(modVersion, latest) else null
        } catch (e: JsonSyntaxException) {
            log.warn("Modrinth response was not valid JSON.", e)
            null
        } catch (e: HttpStatusException) {
            when {
                e.statusCode == 429 -> log.info("Modrinth rate-limited the update check (HTTP 429).")
                e.statusCode == 404 -> log.debug("Modrinth returned 404 (likely unlisted project).")
                else -> log.info("Modrinth returned HTTP {}.", e.statusCode)
            }
            null
        } catch (e: IOException) {
            log.info("Update check network failure.", e)
            null
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (e: Exception) {
            log.error("Update check crashed.", e)
            null
        }
    }
}
