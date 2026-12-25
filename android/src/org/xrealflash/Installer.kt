package org.xrealflash

import java.io.File
import java.util.zip.GZIPInputStream

/**
 * Installs and updates the on-glasses programs over SSH — the same steps
 * `pc/xreal-install.sh` performs, with the phone doing the downloading (the glasses have no
 * internet on their own):
 *
 *   1. catalogue -> the chosen packages (dependencies first, `xpkg` always); an update takes
 *      the default ones and everything optional that is already on the glasses
 *   2. versions already on the glasses are read from the ".version" files under
 *      /usrdata/opt/var/pkg; with [force] = false only packages whose release tag differs
 *      are touched
 *   3. per package: latest release tag, archive + SHA256SUMS.txt, sha256 check
 *   4. upload to /usrdata/.xpkg/incoming, unpack `opt/bin/xreal-pkg` from the xpkg archive
 *   5. `sh …/xreal-pkg install-file <archive> <sha> …` (it copies, keeps conffiles, runs postinst)
 *   6. reboot when a package asked for it
 */
class Installer(
    private val ssh: Ssh,
    private val cacheDir: File,
    private val log: (String) -> Unit,
    private val progress: (Int) -> Unit,
    /** Asks what to install; null = cancelled. Without it: the default and the installed ones. */
    private val choose: ((List<Packages.Entry>, Map<String, String>) -> Choice?)? = null,
) {

    data class Choice(val ids: Set<String>, val force: Boolean)


    companion object {
        private const val INC = "/usrdata/.xpkg/incoming"
        private const val SPARE_KB = 2048L
    }

    data class Result(val installed: List<String>, val skipped: List<String>, val rebootNeeded: Boolean, val cancelled: Boolean = false)

    private data class Downloaded(val entry: Packages.Entry, val tag: String, val file: File, val sha: String)

    fun run(): Result {
        val catalog = Packages.download()
        if (catalog.isEmpty()) throw IllegalStateException("Каталог пакетов пуст")
        val installed = installedVersions()
        log("на очках: ${if (installed.isEmpty()) "ничего" else installed.entries.joinToString(", ") { "${it.key} ${it.value}" }}")

        val choice = if (choose != null) {
            choose.invoke(catalog, installed) ?: return Result(emptyList(), emptyList(), false, cancelled = true)
        } else {
            Choice(catalog.filter { it.byDefault || it.id in installed }.map { it.id }.toSet(), false)
        }
        val force = choice.force
        val order = Packages.order(catalog, choice.ids)
        log("выбрано ${order.size}: ${order.joinToString(", ") { it.id }}")

        // 1. what is actually newer
        val tags = LinkedHashMap<String, String>()
        val skipped = ArrayList<String>()
        for (entry in order) {
            val tag = Packages.latestTag(entry.repo)
            if (tag == null) {
                // one program without a release must not stop all the others
                log("${entry.id}: у ${entry.repo} ещё нет релиза — пропускаю")
                skipped += entry.id
                continue
            }
            if (!force && installed[entry.id] == tag) {
                skipped += entry.id
                continue
            }
            tags[entry.id] = tag
        }
        if (tags.isEmpty()) {
            log("всё актуально, ставить нечего")
            progress(100)
            return Result(emptyList(), skipped, false)
        }
        log("к установке: ${tags.keys.joinToString(", ")}")

        // 2. download + verify
        val downloaded = ArrayList<Downloaded>(tags.size)
        for ((index, entry) in order.withIndex()) {
            val tag = tags[entry.id] ?: continue
            val expected = runCatching { Packages.sums(entry.repo, tag) }.getOrNull()?.get(entry.asset)
            if (expected == null) {
                log("${entry.id}: в релизе $tag нет ${entry.asset} — пропускаю")
                skipped += entry.id
                continue
            }
            val target = File(cacheDir, entry.asset)
            log("${entry.id} $tag — качаю")
            val actual = Packages.download(entry, tag, target) { done, total ->
                val perFile = if (total > 0) (done * 100 / total).toInt() else 0
                progress((index * 100 + perFile) / order.size)
            }
            if (!actual.equals(expected, ignoreCase = true)) {
                target.delete()
                throw IllegalStateException("${entry.id}: sha256 не совпал с релизом $tag")
            }
            downloaded += Downloaded(entry, tag, target, expected)
        }
        if (downloaded.isEmpty()) throw IllegalStateException("Нечего ставить")

        checkSpace(downloaded)

        // 3. upload
        ssh.exec("mkdir -p $INC && rm -f $INC/*.tar.gz")
        var uploaded = 0L
        val totalBytes = downloaded.sumOf { it.file.length() }
        for (item in downloaded) {
            log("передаю ${item.entry.asset} (${item.file.length() / (1024 * 1024)} МБ)")
            ssh.push(item.file, "$INC/${item.entry.asset}") { done ->
                progress((80 + (uploaded + done) * 12 / maxOf(1, totalBytes)).toInt())
            }
            uploaded += item.file.length()
        }

        // 4. install: use the xpkg from this batch, or the one already on the glasses when the
        // update did not bring a new xpkg (otherwise a plain update always failed).
        val xpkg = downloaded.firstOrNull { it.entry.id == "xpkg" }
        val tool = if (xpkg != null) {
            // z is not optional: this BusyBox build does not sniff gzip and answers
            // "invalid tar magic" to a plain `tar xf`.
            ssh.exec("cd $INC && tar xzf ${xpkg.entry.asset} opt/bin/xreal-pkg && test -f opt/bin/xreal-pkg")
            "$INC/opt/bin/xreal-pkg"
        } else {
            val present = ssh.exec("[ -x /usrdata/opt/bin/xreal-pkg ] && echo yes || echo no").contains("yes")
            if (!present) throw IllegalStateException(
                "На очках нет xreal-pkg, а в обновлении его нет — нажмите «2. Поставить приложения»",
            )
            log("xpkg уже стоит на очках — беру его")
            "/usrdata/opt/bin/xreal-pkg"
        }
        val args = downloaded.joinToString(" ") { "$INC/${it.entry.asset} ${it.sha}" }
        log("устанавливаю: ${downloaded.joinToString(", ") { it.entry.id }}")
        ssh.exec("sh $tool install-file $args", timeoutMs = 900_000)
        ssh.exec("rm -rf $INC")

        val reboot = ssh.exec("[ -f /usrdata/.xpkg/reboot-required ] && echo yes || echo no").contains("yes")
        progress(100)
        return Result(downloaded.map { it.entry.id }, skipped, reboot)
    }

    fun reboot() {
        ssh.exec(
            "rm -f /usrdata/.xpkg/reboot-required; sync; " +
                "if [ -x /usrdata/opt/xreboot.sh ]; then (setsid /usrdata/opt/xreboot.sh >/dev/null 2>&1 &); " +
                "else (sleep 1; busybox reboot -f) >/dev/null 2>&1 & fi; echo ok",
        )
    }

    private fun installedVersions(): Map<String, String> {
        val output = ssh.exec(
            "cd /usrdata/opt/var/pkg 2>/dev/null && for f in *.version; do " +
                "[ -f \"\$f\" ] && printf '%s\\t%s\\n' \"\${f%.version}\" \"\$(cat \$f)\"; done; true",
        )
        val map = LinkedHashMap<String, String>()
        for (line in output.lineSequence()) {
            val parts = line.trim().split('\t')
            if (parts.size == 2 && parts[0].isNotEmpty()) map[parts[0]] = parts[1].trim()
        }
        return map
    }

    /**
     * Archives plus unpacked packages must fit. The files of the previous versions go away one
     * package after another, so the tightest moment counts, as in `pc/xreal-install.sh`.
     */
    private fun checkSpace(items: List<Downloaded>) {
        val free = ssh.exec("df -k /usrdata 2>/dev/null | tail -1").trim()
            .split(Regex("\\s+")).getOrNull(3)?.toLongOrNull() ?: return
        val old = HashMap<String, Long>()
        val ids = items.joinToString(" ") { it.entry.id }
        val output = ssh.exec(
            "cd /usrdata && for i in $ids; do [ -f opt/var/pkg/\$i.list ] && echo \$i \$(tr '\\n' '\\0' < opt/var/pkg/\$i.list | " +
                "xargs -0 ls -ln 2>/dev/null | awk '{ s += \$5 } END { print int(s / 1024) }'); done; true",
        )
        for (line in output.lineSequence()) {
            val parts = line.trim().split(' ')
            if (parts.size == 2) old[parts[0]] = parts[1].toLongOrNull() ?: 0L
        }
        var net = 0L
        var peak = 0L
        for (item in items) {
            val size = unpackedBytes(item.file) / 1024 + SPARE_KB
            peak = maxOf(peak, net + size)
            net += size - (old[item.entry.id] ?: 0L)
        }
        val need = items.sumOf { it.file.length() } / 1024 + peak
        log("нужно ${need / 1024} МБ, свободно ${free / 1024} МБ")
        if (need >= free) {
            throw IllegalStateException(
                "На очках мало места: нужно ${need / 1024} МБ, свободно ${free / 1024} МБ. Выберите меньше программ",
            )
        }
    }

    private fun unpackedBytes(file: File): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        GZIPInputStream(file.inputStream().buffered()).use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
            }
        }
        return total
    }
}
