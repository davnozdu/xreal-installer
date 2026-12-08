package org.xrealflash

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Validation of an XREAL firmware container (`.bin`).
 *
 * Ported from `installer/package_format.py` and `installer/backend.py` of
 * davnozdu/xreal-one-pro-russian. The container is a 64-byte header followed by a
 * zip archive XOR-obfuscated with a per-firmware-line key:
 *
 *   0..3   CRC-32C (Castagnoli) of everything from byte 8 on, little endian
 *   4..7   length of the file minus 8, little endian
 *   8..11  0x1500
 *   12..15 4
 *   16..35 Pilot version string, 20 bytes ASCII (e.g. 2.0.0.20260920102250)
 *   64..   zip archive, every byte XORed with [xorKey]
 *
 * Inside the zip only `pilot/…` paths are allowed and every file must be listed in
 * `pilot/checksums.sha256`.
 */
object Container {

    const val MAX_CONTAINER: Long = 160L * 1024 * 1024
    const val MAX_FILE: Long = 128L * 1024 * 1024
    const val MAX_UNPACKED: Long = 384L * 1024 * 1024
    const val MAX_ENTRIES: Int = 1024

    const val CHECKSUMS: String = "pilot/checksums.sha256"
    const val BUILD_INFO: String = "pilot/xreal-build.json"
    const val TARGET_INFO: String = "pilot/xreal-target.json"

    data class Package(
        val file: File,
        val sha256: String,
        /** Pilot version declared in the header — the build the glasses will run after the write. */
        val pilot: String,
        /** Contents of `pilot/xreal-build.json`, if the build carries a manifest. */
        val build: String?,
        /** Contents of `pilot/xreal-target.json`, if the build is model-tagged. */
        val target: String?,
        /** `pilot/…` -> sha256 of every file inside the container. */
        val files: Map<String, String>,
        val unpackedBytes: Long,
    )

    /**
     * Reads and fully validates [file] in one streaming pass, writing the de-obfuscated
     * zip to [zipOut] (kept so the flash step does not have to decode again).
     */
    fun read(file: File, xorKey: Int, zipOut: File): Package {
        val size = file.length()
        if (size < 64) fail("BIN короче заголовка")
        if (size > MAX_CONTAINER) fail("BIN больше 160 МБ")

        val header = readHeader(file)
        if (Frames.le32(header, 4) != size - 8) fail("Неверная длина в заголовке BIN")
        if (Frames.le32(header, 8) != 0x1500L) fail("Неверная сигнатура заголовка BIN")
        if (Frames.le32(header, 12) != 4L) fail("Неверная версия заголовка BIN")
        val pilot = String(header, 16, 20, Charsets.US_ASCII)
        if (!pilot.matches(Regex("[0-9A-Za-z.\\-_]{1,20}"))) fail("Неверная версия Pilot в BIN: '$pilot'")

        val sha = MessageDigest.getInstance("SHA-256")
        val crc = Crc32c()
        val key = (xorKey and 0xff).toByte()
        var written = 0L
        val buffer = ByteArray(1 shl 20)
        FileInputStream(file).use { input ->
            // Header: bytes 0..63 are not part of the zip and bytes 0..7 not part of the CRC.
            var skipped = 0
            val head = ByteArray(64)
            readFully(input, head, 64)
            sha.update(head)
            crc.update(head, 8, 56)
            FileOutputStream(zipOut).use { output ->
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    sha.update(buffer, 0, n)
                    crc.update(buffer, 0, n)
                    for (i in 0 until n) buffer[i] = (buffer[i].toInt() xor key.toInt()).toByte()
                    output.write(buffer, 0, n)
                    written += n
                    skipped++
                }
            }
            if (written != size - 64) fail("BIN прочитан не полностью")
        }
        val declared = Frames.le32(header, 0)
        if (declared != crc.value()) {
            fail("Контрольная сумма контейнера BIN не совпадает")
        }

        val files = LinkedHashMap<String, String>()
        var unpacked = 0L
        ZipFile(zipOut).use { zip ->
            val entries = zip.entries()
            val names = LinkedHashSet<String>()
            val fileNames = HashSet<String>()
            var count = 0
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                count++
                if (count > MAX_ENTRIES) fail("В BIN больше $MAX_ENTRIES файлов")
                val name = canonical(entry.name)
                if (!names.add(name)) fail("Повторяющийся путь в BIN: $name")
                if (entry.method != ZipEntry.STORED && entry.method != ZipEntry.DEFLATED) {
                    fail("Неподдерживаемый метод сжатия в BIN: $name")
                }
                if (entry.isDirectory) {
                    if (entry.size != 0L) fail("Каталог с данными в BIN: $name")
                } else {
                    if (entry.size > MAX_FILE) fail("Файл в BIN больше 128 МБ: $name")
                    fileNames.add(name)
                    unpacked += entry.size
                }
            }
            if (unpacked > MAX_UNPACKED) fail("BIN распаковывается больше 384 МБ")
            if (!files.isEmpty()) fail("Внутренняя ошибка разбора BIN")

            val expected = LinkedHashMap<String, String>()
            val checksumsEntry = zip.getEntry(CHECKSUMS) ?: fail("В BIN нет $CHECKSUMS")
            zip.getInputStream(checksumsEntry).bufferedReader(Charsets.US_ASCII).useLines { lines ->
                for (line in lines) {
                    if (line.isBlank()) continue
                    val digest: String
                    val relative: String
                    val space = line.indexOfFirst { it == ' ' || it == '\t' }
                    if (space <= 0) fail("Неверная строка в $CHECKSUMS")
                    digest = line.substring(0, space)
                    relative = line.substring(space).trim()
                    val name = "pilot/" + relative.removePrefix("./")
                    canonical(name)
                    if (!digest.matches(Regex("[0-9a-f]{64}"))) fail("Неверный sha256 в $CHECKSUMS")
                    if (expected.put(name, digest) != null) fail("Дубль в $CHECKSUMS: $name")
                }
            }
            if (expected.keys != fileNames - CHECKSUMS) {
                val missing = (fileNames - CHECKSUMS - expected.keys).take(3)
                val extra = (expected.keys - fileNames).take(3)
                fail("Список файлов BIN не совпадает с checksums.sha256 (нет в списке: $missing, лишние: $extra)")
            }
            for ((name, digest) in expected) {
                val actual = sha256(zip.getInputStream(zip.getEntry(name) ?: fail("Нет файла $name")))
                if (actual != digest) fail("Внутренняя контрольная сумма BIN не совпадает: $name")
                files[name] = digest
            }
            files[CHECKSUMS] = sha256(zip.getInputStream(checksumsEntry))
        }

        val build = readSmall(zipOut, BUILD_INFO)
        val target = readSmall(zipOut, TARGET_INFO)
        return Package(file, hex(sha.digest()), pilot, build, target, files, unpacked)
    }

    fun sha256(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        input.use {
            while (true) {
                val n = it.read(buffer)
                if (n <= 0) break
                md.update(buffer, 0, n)
            }
        }
        return hex(md.digest())
    }

    fun sha256(file: File): String = FileInputStream(file).use { sha256(it) }

    private fun readSmall(zip: File, name: String): String? = ZipFile(zip).use { archive ->
        val entry = archive.getEntry(name) ?: return null
        if (entry.size > 1 shl 20) fail("$name слишком большой")
        archive.getInputStream(entry).readBytes().toString(Charsets.UTF_8)
    }

    private fun readHeader(file: File): ByteArray {
        val header = ByteArray(64)
        FileInputStream(file).use { readFully(it, header, 64) }
        return header
    }

    private fun readFully(input: InputStream, dst: ByteArray, length: Int) {
        var read = 0
        while (read < length) {
            val n = input.read(dst, read, length - read)
            if (n <= 0) fail("BIN обрезан")
            read += n
        }
    }

    /** Mirrors `canonical_name()`: only `pilot` and `pilot/…`, no traversal, no odd characters. */
    private fun canonical(name: String): String {
        val clean = if (name.endsWith("/")) name.dropLast(1) else name
        val bad = clean.isEmpty() ||
            name.contains('\u0000') || name.contains('\\') || name.contains(':') ||
            name.any { it.code < 32 } ||
            clean.split('/').any { it.isEmpty() || it == "." || it == ".." } ||
            clean.startsWith("/") ||
            !(clean == "pilot" || clean.startsWith("pilot/"))
        if (bad) fail("Недопустимый путь внутри BIN: '$name'")
        return clean
    }

    private fun hex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) out.append("%02x".format(b.toInt() and 0xff))
        return out.toString()
    }

    private fun fail(message: String): Nothing = throw IllegalArgumentException(message)

    /** CRC of the container header, as `container_crc()` in Python: MSB-first, init 0, no final xor. */
    class Crc32c {
        private var state = 0L

        fun update(data: ByteArray, from: Int, length: Int) {
            var value = state
            for (i in from until from + length) {
                val index = (((value ushr 24) xor (data[i].toLong() and 0xff)) and 0xff).toInt()
                value = ((value shl 8) xor TABLE[index]) and 0xffffffffL
            }
            state = value
        }

        fun value(): Long = state
    }

    private val TABLE = LongArray(256) { index ->
        var value = (index.toLong() shl 24) and 0xffffffffL
        for (bit in 0 until 8) {
            value = if (value and 0x80000000L != 0L) {
                ((value shl 1) xor 0xf4acfb13L) and 0xffffffffL
            } else {
                (value shl 1) and 0xffffffffL
            }
        }
        value
    }
}
