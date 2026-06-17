package world.thearchive.wdl

import com.google.gson.Gson
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger

internal const val MOD_NAME = "Archive World Downloader"
const val MOD_ID = "wdl"
internal const val REPO_URL = "https://github.com/thearchive-world/archive-world-downloader"
internal const val MCA_EXTENSION = ".mca"
internal const val DAT_EXTENSION = ".dat"
internal const val MAX_LEVEL_NAME_LENGTH = 48

// Ceiling for parsing server-derived NBT we round-tripped to disk (region
// chunks, level.dat). Set to the same 100 MiB limit MC applies to its own
// level.dat reads: it caps a decompression/OOM bomb while staying far above
// any realistic capture, which had to fit in client memory to be written.
internal const val MAX_NBT_READ_BYTES: Long = 100L * 1024 * 1024
internal val gson: Gson = Gson()
val log: Logger = LogManager.getLogger("wdl")
