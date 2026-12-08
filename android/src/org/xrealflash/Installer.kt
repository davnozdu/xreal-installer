package org.xrealflash

import java.io.File

/**
 * Installs the on-glasses programs over SSH — the same steps `pc/xreal-install.sh` performs,
 * with the phone doing the downloading (the glasses have no internet on their own):
 *
 *   1. catalogue -> packages to install (dependencies first, `xpkg` always)
 *   2. per package: latest release tag, archive + SHA256SUMS.txt, sha256 check
 *   3. upload everything to /usrdata/.xpkg/incoming, unpack `opt/bin/xreal-pkg` from the xpkg archive
 *   4. `sh …/xreal-pkg install-file <archive> <sha> …` (it copies, keeps conffiles, runs postinst)
 *   5. reboot if a package asked for it
 */
class Installer(
    private val ssh: Ssh,
    private val cacheDir: File,
    private val log: (String) -> Unit,
    private val progress: (Int) -> Unit,
) {

    companion object {
        private const val INC = "/usrdata/.xpkg/incoming"
        private const val MIN_FREE_MB = 120
    }

    data class Result(val installed: List<String>, val rebootNeeded: Boolean)

    fun run(): Result {
        val catalog = Packages.download()
        if (catalog.isEmpty()) throw IllegalStateException("Каталог пакетов пуст")
        val order = Packages.order(catalog)
        log("пакетов к установке: ${order.size} (${order.joinToString(", ") { it.id }})")

        val free = freeMegabytes()
        if (free in 0 until MIN_FREE_MB) throw IllegalStateException("На очках мало места: $free МБ свободно, нужно ~$MIN_FREE_MB МБ")

        val installed = ArrayList<String>(order.size)
        val downloaded = ArrayList<Triple<Packages.Entry, String, Downloaded>>(order.size)

        // 1. download + verify
        for ((index, entry) in order.withIndex()) {
            val tag = Packages.latestTag(entry.repo)
                ?: throw IllegalStateException("У ${entry.repo} нет релизов")
            val sums = Packages.sums(entry.repo, tag)
            val expected = sums[entry.asset]
                ?: throw IllegalStateException("В ${entry.repo} $tag нет ${entry.asset}")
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
            downloaded += Triple(entry, tag, Downloaded(target, expected))
        }

        // 2. upload
        ssh.exec("mkdir -p $INC && rm -f $INC/*.tar.gz")
        var uploaded = 0L
        val totalBytes = downloaded.sumOf { it.third.file.length() }
        for ((entry, _, file) in downloaded) {
            log("передаю ${entry.asset} (${file.file.length() / (1024 * 1024)} МБ)")
            ssh.push(file.file, "$INC/${entry.asset}") { done ->
                progress((85 + (uploaded + done) * 10 / maxOf(1, totalBytes)).toInt())
            }
            uploaded += file.file.length()
        }

        // 3. install
        val xpkg = downloaded.firstOrNull { it.first.id == "xpkg" }
            ?: throw IllegalStateException("В каталоге нет пакета xpkg")
        ssh.exec("cd $INC && tar xf ${xpkg.first.asset} opt/bin/xreal-pkg && test -f opt/bin/xreal-pkg")
        val args = downloaded.joinToString(" ") { "$INC/${it.first.asset} ${it.third.sha}" }
        log("устанавливаю: ${downloaded.joinToString(", ") { it.first.id }}")
        ssh.exec("sh $INC/opt/bin/xreal-pkg install-file $args", timeoutMs = 900_000)
        installed += downloaded.map { it.first.id }
        ssh.exec("rm -rf $INC")

        val reboot = ssh.exec("[ -f /usrdata/.xpkg/reboot-required ] && echo yes || echo no").contains("yes")
        progress(100)
        return Result(installed, reboot)
    }

    fun reboot() {
        ssh.exec(
            "rm -f /usrdata/.xpkg/reboot-required; sync; " +
                "if [ -x /usrdata/opt/xreboot.sh ]; then (setsid /usrdata/opt/xreboot.sh >/dev/null 2>&1 &); " +
                "else (sleep 1; busybox reboot -f) >/dev/null 2>&1 & fi; echo ok",
        )
    }

    private fun freeMegabytes(): Int {
        val output = ssh.exec("df -m /usrdata 2>/dev/null | tail -1")
        val parts = output.trim().split(Regex("\\s+"))
        return parts.getOrNull(3)?.toIntOrNull() ?: 0
    }

    private data class Downloaded(val file: File, val sha: String)
}
