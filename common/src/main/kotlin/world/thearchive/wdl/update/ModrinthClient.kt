package world.thearchive.wdl.update

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

internal object ModrinthClient {
    private const val PROJECT_ID = "x6JOJ1sf"

    // Local Gson keeps this package class-init-independent of MC (the top-level
    // wdl.gson triggers SharedConstants at class-init, which the JUnit suite
    // cannot load).
    private val gson = Gson()

    // java.net.http.HttpClient has no separate read timeout, so the request
    // timeout doubles as the read deadline.
    // Disable redirects: api.modrinth.com is a stable origin, so a 3xx is more
    // likely a CDN misconfig than a real move.
    private val httpClient: HttpClient =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build()

    fun fetchVersions(
        loaderName: String,
        mcVersion: String,
        modVersion: String,
    ): String {
        val url =
            URI.create(
                "https://api.modrinth.com/v2/project/$PROJECT_ID/version" +
                    "?loaders=" + encode("[\"$loaderName\"]") +
                    "&game_versions=" + encode("[\"$mcVersion\"]") +
                    "&include_changelog=false",
            )
        val request =
            HttpRequest
                .newBuilder(url)
                .timeout(Duration.ofSeconds(3))
                .header(
                    "User-Agent",
                    "thearchive-world/archive-wdl/$modVersion " +
                        "(https://github.com/thearchive-world/archive-world-downloader)",
                ).GET()
                .build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            throw HttpStatusException(response.statusCode())
        }
        return response.body()
    }

    /** Returns Modrinth version_numbers in priority order (most recent listed release first). */
    fun parse(json: String): List<String> {
        val rows: Array<Row> = gson.fromJson(json, Array<Row>::class.java) ?: emptyArray()
        return rows
            .filter {
                it.versionNumber != null && it.datePublished != null &&
                    it.status == "listed" && it.versionType == "release"
            }.sortedWith(NEWEST_FIRST)
            .map { it.versionNumber!! }
    }

    // Sort by date_published descending, then version_number descending with semver-aware
    // ordering (so "1.10.0" > "1.2.0" on a same-day tie) and a lex fallback
    // when either string fails to parse as semver.
    private val NEWEST_FIRST: Comparator<Row> =
        compareByDescending<Row> { it.datePublished }
            .thenComparing(
                Comparator<Row> { a, b ->
                    val va = a.versionNumber!!
                    val vb = b.versionNumber!!
                    Semver.compare(vb, va) ?: vb.compareTo(va)
                },
            )

    private fun encode(s: String) = URLEncoder.encode(s, StandardCharsets.UTF_8)

    // Fields are nullable because Gson reflection writes nulls past Kotlin's
    // non-null contract if Modrinth ever drops a key. parse() filters those rows.
    private data class Row(
        @SerializedName("version_number") val versionNumber: String?,
        @SerializedName("version_type") val versionType: String?,
        @SerializedName("status") val status: String?,
        @SerializedName("date_published") val datePublished: String?,
    )
}

internal class HttpStatusException(
    val statusCode: Int,
) : RuntimeException("Modrinth returned HTTP $statusCode")
