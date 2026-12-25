package org.xrealflash

import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Catalogue of on-glasses programs, read from `packages.tsv` of the installer's latest release, plus the
 * download side of an install: every archive comes from the GitHub release of its own repo
 * and is checked against that release's SHA256SUMS.txt, exactly as `pc/xreal-install.sh` does.
 */
object Packages {

    const val INSTALLER_REPO = "davnozdu/xreal-installer"
    private const val GH = "https://github.com"

    data class Entry(
        val id: String,
        val repo: String,
        val byDefault: Boolean,
        val deps: List<String>,
        val title: String,
        val about: String,
    ) {
        val asset: String get() = "xreal-$id.tar.gz"
    }

    /** The catalogue of the latest release, the same one the PC installers and the glasses use. */
    fun download(): List<Entry> {
        val tag = latestTag(INSTALLER_REPO) ?: throw IllegalStateException("GitHub не отвечает: нет каталога программ")
        val url = "https://raw.githubusercontent.com/$INSTALLER_REPO/$tag/packages.tsv"
        return parse(get(url, 20_000).toString(Charsets.UTF_8))
    }

    fun parse(text: String): List<Entry> {
        val out = ArrayList<Entry>()
        for (line in text.lineSequence()) {
            if (line.startsWith("#") || line.isBlank()) continue
            val parts = line.split('\t')
            if (parts.size < 6) continue
            out += Entry(
                id = parts[0].trim(),
                repo = parts[1].trim(),
                byDefault = parts[2].trim() == "1",
                deps = parts[3].trim().split(',').map { it.trim() }.filter { it.isNotEmpty() && it != "-" },
                title = parts[4].trim(),
                about = parts[5].trim(),
            )
        }
        return out
    }

    /** The [chosen] packages with their dependencies, in catalogue order (deps first). */
    fun order(all: List<Entry>, chosen: Set<String>): List<Entry> {
        val byId = all.associateBy { it.id }
        val want = LinkedHashSet<String>()
        fun add(id: String) {
            if (!want.add(id)) return
            byId[id]?.deps?.forEach { add(it) }
        }
        all.filter { it.id in chosen }.forEach { add(it.id) }
        add("xpkg")
        return all.filter { it.id in want }
    }

    /** Latest release tag of a repo, resolved through the public redirect (no API, no limits). */
    fun latestTag(repo: String): String? {
        val connection = URL("$GH/$repo/releases/latest").openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("User-Agent", "xreal-flasher")
        return try {
            val code = connection.responseCode
            if (code !in 300..399) return null
            connection.getHeaderField("Location")?.substringAfterLast("/tag/", "")?.ifEmpty { null }
        } finally {
            connection.disconnect()
        }
    }

    fun sums(repo: String, tag: String): Map<String, String> =
        FirmwareSource.parseSums(
            get("$GH/$repo/releases/download/$tag/SHA256SUMS.txt", 20_000).toString(Charsets.UTF_8),
        )

    fun download(entry: Entry, tag: String, target: File, onProgress: (Long, Long) -> Unit): String {
        val url = "$GH/${entry.repo}/releases/download/$tag/${entry.asset}"
        return FirmwareSource.download(url, target, onProgress)
    }

    fun get(url: String, timeoutMs: Int): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = timeoutMs
        connection.readTimeout = timeoutMs
        connection.setRequestProperty("User-Agent", "xreal-flasher")
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code для $url")
            return connection.inputStream.readBytes()
        } finally {
            connection.disconnect()
        }
    }
}
