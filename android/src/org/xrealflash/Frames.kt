package org.xrealflash

import java.util.zip.CRC32

/**
 * XREAL OTA HID framing.
 *
 * Ported from `xreal_usb_probe.py` (`Probe.query`) of davnozdu/xreal-one-pro-russian.
 * The glasses expose a vendor HID collection (usage_page 0xff00, report size 1024) and
 * expect one 1024-byte output report per command, the frame at its very start.
 *
 * **No report-id byte on the wire.** hidapi on macOS passes the report id to the OS
 * separately, so the glasses receive `fd …` as the first byte. Writing the `0x00` prefix
 * through raw usbfs (what Android does) shifts the frame by one: the glasses see `00 fd …`,
 * find no magic, and silently drop the command — the app then waits forever for a reply.
 */
object Frames {

    const val MAGIC: Int = 0xfd

    /** Payload that still fits into the 512-byte frame with its 22-byte header. */
    const val MAX_PAYLOAD: Int = 490

    /** A full 1024-byte report: the 512-byte frame followed by zeros. */
    const val WIRE_BYTES: Int = 1024

    /** Just the frame; the device pads it itself. Fallback only. */
    const val COMPACT_BYTES: Int = 512

    /**
     * Builds the output report for [command].
     *
     * Frame offsets on the wire:
     *   0 magic, 1 CRC32 of frame[5:22+len], 5 length = 17+len (LE16), 15 command (LE16),
     *   22 payload. CRC covers the length field and everything after it.
     */
    fun build(
        command: Int,
        payload: ByteArray = ByteArray(0),
        wireBytes: Int = WIRE_BYTES,
    ): ByteArray {
        require(payload.size <= MAX_PAYLOAD) { "payload ${payload.size} > $MAX_PAYLOAD" }
        require(command in 0..0xffff) { "command $command does not fit LE16" }
        require(wireBytes == WIRE_BYTES || wireBytes == COMPACT_BYTES) { "unsupported report size $wireBytes" }
        val report = ByteArray(wireBytes)
        report[0] = MAGIC.toByte()
        putLe16(report, 5, 17 + payload.size)
        putLe16(report, 15, command)
        payload.copyInto(report, 22)
        val crc = CRC32()
        // The CRC covers the length field and everything after it, up to the payload end.
        crc.update(report, 5, 17 + payload.size)
        putLe32(report, 1, crc.value)
        return report
    }

    /**
     * Parses one IN report. Returns null when the report belongs to another command or is
     * malformed in a way the device is known to emit (the driver sends unrelated reports, and
     * the PC tool counts them as `ignored_reports` instead of failing). A CRC mismatch on a
     * report that *is* ours is a hard error.
     */
    fun parse(raw: ByteArray, expectedCommand: Int): Reply? {
        var data = raw
        var from = 0
        if (data.size >= 2 && data[0] == 0.toByte() && data[1] == MAGIC.toByte()) {
            from = 1
        }
        if (data.size - from < 23) return null
        if (data[from].toInt() and 0xff != MAGIC) return null
        val length = le16(data, from + 5)
        val command = le16(data, from + 15)
        if (command != expectedCommand) return null
        if (length < 18 || from + 5 + length > data.size) {
            throw IllegalStateException("bad reply length $length for command $command")
        }
        val crc = le32(data, from + 1)
        val calc = CRC32()
        calc.update(data, from + 5, length)
        if (crc != calc.value) {
            throw IllegalStateException("reply CRC32 mismatch for command $command")
        }
        val payload = data.copyOfRange(from + 23, from + 5 + length)
        return Reply(command, data[from + 22].toInt() and 0xff, payload)
    }

    data class Reply(val command: Int, val status: Int, val payload: ByteArray) {
        fun text(): String = payload.toString(Charsets.UTF_8).trimEnd('\u0000')
    }

    private fun putLe16(dst: ByteArray, at: Int, value: Int) {
        dst[at] = (value and 0xff).toByte()
        dst[at + 1] = ((value ushr 8) and 0xff).toByte()
    }

    private fun putLe32(dst: ByteArray, at: Int, value: Long) {
        for (i in 0 until 4) dst[at + i] = ((value ushr (8 * i)) and 0xff).toByte()
    }

    fun le16(src: ByteArray, at: Int): Int =
        (src[at].toInt() and 0xff) or ((src[at + 1].toInt() and 0xff) shl 8)

    fun le32(src: ByteArray, at: Int): Long =
        (src[at].toLong() and 0xff) or
            ((src[at + 1].toLong() and 0xff) shl 8) or
            ((src[at + 2].toLong() and 0xff) shl 16) or
            ((src[at + 3].toLong() and 0xff) shl 24)
}
