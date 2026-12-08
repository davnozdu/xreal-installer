package org.xrealflash

import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The app never accepts a file from the user: the firmware is downloaded from our own
 * release in davnozdu/xreal-one-pro-russian and checked against the SHA256SUMS.txt of the
 * same release, so a substituted BIN cannot be flashed.
 */
object FirmwareSource {

    const val REPO = "davnozdu/xreal-one-pro-russian"

    /** Pinned fallback if the GitHub API is rate-limited or offline. */
    const val FALLBACK_TAG = "root-shell-v1"

    private const val PREFIX = "XREAL-one-pro-Pilot2-RU-"
    private const val SUFFIX = ".bin"
    private const val SUMS = "SHA256SUMS.txt"

    /** Ordered by preference: cinema build first, then plain, then the 60 Hz source. */
    private val PREFERENCE = listOf("UI90-HDR70", "", "HDR60-UI")

    data class Asset(val name: String, val url: String, val size: Long)

    data class Release(val tag: String, val bin: Asset, val sums: Asset)

    /**
     * Picks the BIN from the asset names of one release: only `XREAL-one-pro-Pilot2-RU-*.bin`
     * from our repo, in the order the project documents them.
     */
    fun chooseAsset(names: Collection<String>): String? {
        val candidates = names.filter { it.startsWith(PREFIX) && it.endsWith(SUFFIX) }
        if (candidates.isEmpty()) return null
        for (marker in PREFERENCE) {
            val hit = candidates.firstOrNull {
                if (marker.isEmpty()) !it.contains("HDR") && !it.contains("UI") else it.contains(marker)
            }
            if (hit != null) return hit
        }
        return candidates.sorted().first()
    }

    /** Newest release of our firmware repo that carries a BIN and SHA256SUMS.txt. */
    fun latest(): Release {
        runCatching { return fromApi() }
        return fromPinned()
    }

    private fun fromApi(): Release {
        val body = get("https://api.github.com/repos/$REPO/releases?per_page=30", 20_000)
            .toString(Charsets.UTF_8)
        val releases = JSONArray(body)
        for (i in 0 until releases.length()) {
            val release = releases.getJSONObject(i)
            if (release.optBoolean("draft", false)) continue
            val assets = release.optJSONArray("assets") ?: continue
            val names = ArrayList<String>(assets.length())
            val map = HashMap<String, Asset>()
            for (j in 0 until assets.length()) {
                val asset = assets.getJSONObject(j)
                val name = asset.optString("name", "")
                names += name
                map[name] = Asset(
                    name,
                    asset.optString("browser_download_url", ""),
                    asset.optLong("size", 0L),
                )
            }
            val bin = chooseAsset(names) ?: continue
            val sums = map[SUMS] ?: continue
            if (map[bin]!!.url.isEmpty() || sums.url.isEmpty()) continue
            return Release(release.optString("tag_name", "?"), map[bin]!!, sums)
        }
        throw IllegalStateException("В релизах $REPO нет прошивки для One Pro")
    }

    private fun fromPinned(): Release {
        val base = "https://github.com/$REPO/releases/download/$FALLBACK_TAG"
        // The pinned release is the one the project recommends; ask what it holds.
        val sums = get("$base/$SUMS", 20_000).toString(Charsets.UTF_8)
        val name = chooseAsset(parseSums(sums).keys) ?: throw IllegalStateException(
            "В релизе $FALLBACK_TAG нет прошивки для One Pro",
        )
        return Release(
            FALLBACK_TAG,
            Asset(name, "$base/$name", 0L),
            Asset(SUMS, "$base/$SUMS", 0L),
        )
    }

    /** `sha256  name` lines of SHA256SUMS.txt. */
    fun parseSums(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val space = trimmed.indexOfFirst { it == ' ' || it == '\t' }
            if (space != 64) continue
            val digest = trimmed.substring(0, space)
            if (!digest.matches(Regex("[0-9a-f]{64}"))) continue
            val name = trimmed.substring(space).trim().removePrefix("*")
            if (name.isNotEmpty()) out[name] = digest
        }
        return out
    }

    fun expectedSha(release: Release): String {
        val text = get(release.sums.url, 20_000).toString(Charsets.UTF_8)
        return parseSums(text)[release.bin.name]
            ?: throw IllegalStateException("В SHA256SUMS.txt нет ${release.bin.name}")
    }

    /**
     * Downloads [url] into [target], hashing on the fly. Returns the sha256 of the file.
     * [progress] gets (done, total) where total is 0 when the server sends no length.
     */
    fun download(
        url: String,
        target: File,
        progress: (Long, Long) -> Unit = { _, _ -> },
        cancelled: () -> Boolean = { false },
    ): String {
        val connection = open(url)
        val total = connection.contentLengthLong
        if (total > Container.MAX_CONTAINER) {
            connection.disconnect()
            throw IllegalStateException("Прошивка больше 160 МБ")
        }
        val md = MessageDigest.getInstance("SHA-256")
        var done = 0L
        val buffer = ByteArray(64 * 1024)
        connection.inputStream.use { input ->
            FileOutputStream(target).use { output ->
                while (true) {
                    if (cancelled()) throw InterruptedException("Загрузка отменена")
                    val n = input.read(buffer)
                    if (n <= 0) break
                    md.update(buffer, 0, n)
                    output.write(buffer, 0, n)
                    done += n
                    progress(done, if (total > 0) total else 0L)
                }
            }
        }
        connection.disconnect()
        if (target.length() != done) throw IllegalStateException("Файл записан не полностью")
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun get(url: String, timeoutMs: Int): ByteArray {
        val connection = open(url, timeoutMs)
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code для $url")
            return connection.inputStream.readBytes()
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String, timeoutMs: Int = 60_000): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = timeoutMs
        connection.readTimeout = timeoutMs
        connection.setRequestProperty("User-Agent", "xreal-flasher")
        connection.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
        return connection
    }
}
