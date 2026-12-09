package org.xrealflash

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.Build
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * The vendor OTA channel of the glasses: a HID collection (usage_page 0xff00, 1024-byte
 * reports) whose first interface carries one interrupt IN and one interrupt OUT endpoint.
 *
 * No root: the app asks the user for USB permission once, then detaches the kernel HID
 * driver with `claimInterface(iface, force = true)` and talks to the endpoints directly.
 * Frames are identical to what hidapi writes on a PC (see [Frames]).
 *
 * `UsbRequest` is used instead of `bulkTransfer()` because the endpoints are interrupt
 * endpoints — that is the supported way to queue a non-bulk URB, and it keeps the transfer
 * type, the report size and the timeout under our control.
 */
class XrealHid(private val context: Context) {

    companion object {
        const val VENDOR_ID = 0x3318
        val PRODUCT_IDS = intArrayOf(ModelGate.PID_ONE_PRO, ModelGate.PID_ONE, ModelGate.PID_ONE_S)
        const val ACTION_PERMISSION = "org.xrealflash.USB_PERMISSION"
        const val TAG = "xrealflash"
        const val CMD_SOC = 38
        const val CMD_PILOT = 4627
        const val CMD_SKU = 204
        const val CMD_WRITE_BEGIN = 4628
        const val CMD_WRITE_CHUNK = 4629
        const val CMD_WRITE_APPLY = 4630
        /**
         * Exactly the HID report size (1024). The glasses answer with one full 1024-byte report;
         * with an IN URB of 2048 the packet is not short (it equals the endpoint's max packet),
         * so the host keeps waiting for a second packet that never comes and the transfer hangs.
         */
        private const val READ_BYTES = 1024
    }

    private val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "xreal-hid").apply { isDaemon = true }
    }

    private var wireBytes = Frames.WIRE_BYTES
    private var connection: UsbDeviceConnection? = null
    private var intf: UsbInterface? = null
    private var outRequest: UsbRequest? = null
    private var inRequest: UsbRequest? = null

    val isOpen: Boolean get() = connection != null

    /** Attached glasses, if any. */
    fun device(): UsbDevice? = manager.deviceList.values.firstOrNull {
        it.vendorId == VENDOR_ID && it.productId in PRODUCT_IDS
    }

    fun hasPermission(device: UsbDevice): Boolean = manager.hasPermission(device)

    /**
     * Asks for USB permission and calls [onResult] once. Android remembers the grant per
     * device, so the dialog normally appears only on the first run.
     */
    fun requestPermission(device: UsbDevice, onResult: (Boolean) -> Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != ACTION_PERMISSION) return
                runCatching { context.unregisterReceiver(this) }
                @Suppress("DEPRECATION")
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                onResult(granted)
            }
        }
        val filter = IntentFilter(ACTION_PERMISSION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val intent = Intent(ACTION_PERMISSION).setPackage(context.packageName)
        val pending = PendingIntent.getBroadcast(context, 0, intent, flags)
        manager.requestPermission(device, pending)
    }

    /** Opens the OTA interface. Throws with a human-readable reason when the channel is unusable. */
    fun open(device: UsbDevice) {
        close()
        val opened = manager.openDevice(device)
            ?: throw IllegalStateException("Система не дала доступ к USB-устройству")
        val target = (0 until device.interfaceCount)
            .map { device.getInterface(it) }
            .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_HID }
            ?: run {
                opened.close()
                throw IllegalStateException("У очков нет HID-интерфейса OTA")
            }
        if (!opened.claimInterface(target, true)) {
            opened.close()
            throw IllegalStateException("Не удалось занять HID-интерфейс очков")
        }
        var endpointOut: UsbEndpoint? = null
        var endpointIn: UsbEndpoint? = null
        for (i in 0 until target.endpointCount) {
            val endpoint = target.getEndpoint(i)
            val interrupt = endpoint.type == UsbConstants.USB_ENDPOINT_XFER_INT
            val bulk = endpoint.type == UsbConstants.USB_ENDPOINT_XFER_BULK
            if (!interrupt && !bulk) continue
            if (endpoint.direction == UsbConstants.USB_DIR_OUT && endpointOut == null) endpointOut = endpoint
            if (endpoint.direction == UsbConstants.USB_DIR_IN && endpointIn == null) endpointIn = endpoint
        }
        if (endpointOut == null || endpointIn == null) {
            opened.releaseInterface(target)
            opened.close()
            throw IllegalStateException("У HID-интерфейса нет пары endpoint'ов")
        }
        Log.i(TAG, "claimed HID iface #" + target.id + ": out 0x" + "%02x".format(endpointOut.address) + " in 0x" + "%02x".format(endpointIn.address) + " maxp " + endpointOut.maxPacketSize + "/" + endpointIn.maxPacketSize)
        connection = opened
        intf = target
        outRequest = UsbRequest().also { it.initialize(opened, endpointOut) }
        inRequest = UsbRequest().also { it.initialize(opened, endpointIn) }
    }

    fun close() {
        runCatching { outRequest?.close() }
        runCatching { inRequest?.close() }
        outRequest = null
        inRequest = null
        val opened = connection ?: return
        val target = intf
        runCatching { if (target != null) opened.releaseInterface(target) }
        runCatching { opened.close() }
        connection = null
        intf = null
    }

    /** Identity the model gate needs: SoC, Pilot, SKU. */
    fun identity(): ModelGate.Identity {
        val soc = checked(CMD_SOC)
        val pilot = checked(CMD_PILOT, byteArrayOf(0x02))
        val sku = checked(CMD_SKU)
        val device = device() ?: throw IllegalStateException("Очки отключились")
        return ModelGate.Identity(device.productId, soc, pilot, sku)
    }

    fun checked(command: Int, payload: ByteArray = ByteArray(0), timeoutMs: Int = 8_000): String {
        val reply = query(command, payload, timeoutMs)
        if (reply.status != 0) {
            throw IllegalStateException("Очки отклонили команду $command: код ${reply.status}")
        }
        return reply.text()
    }

    /** One request/response round trip, exactly as `Probe.query()` does it. */
    fun query(command: Int, payload: ByteArray = ByteArray(0), timeoutMs: Int = 8_000): Frames.Reply {
        val sizes = if (wireBytes == Frames.WIRE_BYTES) {
            intArrayOf(Frames.WIRE_BYTES, Frames.COMPACT_BYTES)
        } else {
            intArrayOf(Frames.COMPACT_BYTES, Frames.WIRE_BYTES)
        }
        var lastError: Exception? = null
        for ((index, size) in sizes.withIndex()) {
            val budget = if (index == 0) minOf(timeoutMs, 3_500) else timeoutMs
            try {
                val reply = queryWith(command, payload, budget, size)
                if (size != wireBytes) {
                    Log.i(TAG, "reports of $wireBytes bytes get no answer; switched to $size")
                    wireBytes = size
                }
                return reply
            } catch (e: TimeoutException) {
                lastError = e
                Log.i(TAG, "command $command: no reply with $size-byte report in $budget ms")
                // A URB that never completed keeps this connection's requestWait() blocked, so
                // the next size would be queued behind a dead transfer and time out as well.
                // A fresh connection starts with clean pipes.
                reopen()
            }
        }
        throw lastError ?: TimeoutException("Очки не ответили на команду $command")
    }

    /** Drops the current USB connection and opens the same device again. */
    private fun reopen() {
        val attached = device() ?: return
        close()
        runCatching { open(attached) }
            .onFailure { Log.w(TAG, "reopen failed: ${it.message}") }
    }

    private fun queryWith(command: Int, payload: ByteArray, timeoutMs: Int, wire: Int): Frames.Reply {
        val frame = Frames.build(command, payload, wire)
        val head = frame.copyOfRange(0, 8).joinToString("") { "%02x".format(it) }
        Log.i(TAG, "command " + command + ": out " + wire + " bytes, head " + head)
        transfer(ByteBuffer.wrap(frame), true, timeoutMs)

        val deadline = System.currentTimeMillis() + timeoutMs
        var ignored = 0
        while (System.currentTimeMillis() < deadline) {
            val buffer = ByteBuffer.allocate(READ_BYTES)
            transfer(buffer, false, maxOf(1, (deadline - System.currentTimeMillis()).toInt()))
            // UsbRequest advances the buffer position by the number of bytes it received.
            val filled = buffer.position()
            if (filled <= 0) continue
            val data = ByteArray(filled)
            buffer.rewind()
            buffer.get(data, 0, filled)
            Log.i(TAG, "command $command: read $filled bytes (ignored $ignored)")
            val reply = try {
                Frames.parse(data, command)
            } catch (e: IllegalStateException) {
                throw IllegalStateException("Ответ очков повреждён: ${e.message}")
            }
            if (reply == null) {
                ignored++
                continue
            }
            return reply
        }
        throw TimeoutException("Очки не ответили на команду $command (пропущено отчётов: $ignored)")
    }

    /**
     * Queues one URB on the dedicated thread and waits for it with a timeout.
     *
     * `bulkTransfer()` is not an option here: the kernels build a *bulk* pipe for it, which
     * does not match these interrupt endpoints and the URB is rejected. `UsbRequest` keeps
     * the endpoint's own transfer type, and on completion the buffer position carries the
     * number of bytes transferred.
     */
    private fun transfer(buffer: ByteBuffer, outgoing: Boolean, timeoutMs: Int) {
        val request = (if (outgoing) outRequest else inRequest)
            ?: throw IllegalStateException("HID-канал закрыт")
        val future = io.submit(java.util.concurrent.Callable {
            if (!request.queue(buffer)) throw IllegalStateException("USB не принял запрос")
            val done = connection?.requestWait() ?: throw IllegalStateException("HID-канал закрыт")
            if (done !== request) throw IllegalStateException("Пришёл ответ на чужой запрос")
            1
        })
        try {
            future.get(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            runCatching { request.cancel() }
            Log.w(TAG, "USB ${if (outgoing) "OUT" else "IN"} transfer did not complete in $timeoutMs ms")
            throw TimeoutException("USB-передача не завершилась за $timeoutMs мс")
        } catch (e: ExecutionException) {
            throw (e.cause as? Exception) ?: IllegalStateException("USB-передача сорвалась")
        }
    }

    /** Sends the whole container file: 64 bytes with 4628, then 490-byte chunks with 4629. */
    fun transmit(
        file: File,
        onProgress: (Int) -> Unit,
        cancelled: () -> Boolean,
    ) {
        val total = file.length()
        if (total < 64) throw IllegalStateException("Прошивка короче заголовка")
        var offset = 0L
        FileInputStream(file).use { input ->
            val header = ByteArray(64)
            readFully(input, header, 64)
            checked(CMD_WRITE_BEGIN, header, 8_000)
            val buffer = ByteArray(Frames.MAX_PAYLOAD)
            offset = 64
            while (offset < total) {
                if (cancelled()) throw InterruptedException("Прошивка отменена")
                val want = minOf(Frames.MAX_PAYLOAD.toLong(), total - offset).toInt()
                readFully(input, buffer, want)
                checked(CMD_WRITE_CHUNK, if (want == buffer.size) buffer else buffer.copyOf(want), 16_000)
                offset += want
                onProgress((offset * 85 / total).toInt())
            }
        }
        onProgress(86)
        // The device applies, reboots and re-enumerates; this call can take ~55 s. A missing
        // answer here is normal — the glasses restart before they can reply.
        try {
            checked(CMD_WRITE_APPLY, ByteArray(0), 55_000)
        } catch (e: TimeoutException) {
            Log.i(TAG, "4630 got no reply — the glasses rebooted straight away, that is expected")
        }
    }

    private fun readFully(input: java.io.InputStream, dst: ByteArray, length: Int) {
        var read = 0
        while (read < length) {
            val n = input.read(dst, read, length - read)
            if (n <= 0) throw IllegalStateException("Прошивка обрезана")
            read += n
        }
    }
}
