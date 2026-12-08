package org.xrealflash

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.WindowManager
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import java.io.RandomAccessFile

/**
 * One screen: check the glasses, fetch our firmware from the release, write it, then install
 * the programs over SSH — plus the terminal and the SSH settings.
 */
class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var checksView: TextView
    private lateinit var logView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var btnCheck: Button
    private lateinit var btnDownload: Button
    private lateinit var btnFlash: Button
    private lateinit var btnInstall: Button
    private lateinit var btnTerminal: Button
    private lateinit var btnSettingsBtn: Button

    private lateinit var hid: XrealHid
    private val main = Handler(Looper.getMainLooper())

    private var release: FirmwareSource.Release? = null
    private var firmware: File? = null
    private var expectedSha: String? = null
    private var pkg: Container.Package? = null
    private var identity: ModelGate.Identity? = null
    private var verdict: ModelGate.Verdict? = null
    private var wake: PowerManager.WakeLock? = null

    @Volatile private var cancelled = false
    @Volatile private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        statusView = findViewById(R.id.status)
        checksView = findViewById(R.id.checks)
        logView = findViewById(R.id.log)
        progress = findViewById(R.id.progress)
        btnCheck = findViewById(R.id.btnCheck)
        btnDownload = findViewById(R.id.btnDownload)
        btnFlash = findViewById(R.id.btnFlash)
        btnInstall = findViewById(R.id.btnInstall)
        btnTerminal = findViewById(R.id.btnTerminal)
        btnSettingsBtn = findViewById(R.id.btnSettings)

        hid = XrealHid(this)
        btnCheck.setOnClickListener { checkDevice() }
        btnDownload.setOnClickListener { fetchFirmware() }
        btnFlash.setOnClickListener { confirmFlash() }
        btnInstall.setOnClickListener { installPackages() }
        btnTerminal.setOnClickListener { startActivity(Intent(this, TerminalActivity::class.java)) }
        btnSettingsBtn.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }

        if (hid.device() == null) {
            statusView.text = "Очки не найдены. Подключите их кабелем с передачей данных."
        } else {
            statusView.text = "Очки подключены. Нажмите «Проверить очки»."
        }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        cancelled = true
        hid.close()
        releaseWake()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- checks

    private fun checkDevice() {
        val device = hid.device()
        if (device == null) {
            statusView.text = "Очки не найдены. Подключите их кабелем с передачей данных."
            return
        }
        if (!hid.hasPermission(device)) {
            statusView.text = "Ждём разрешение Android на доступ к USB…"
            hid.requestPermission(device) { granted ->
                if (granted) readIdentity() else {
                    statusView.text = "Без разрешения на USB прошивку не начать."
                }
            }
            return
        }
        readIdentity()
    }

    private fun readIdentity() {
        statusView.text = "Читаю модель и версию очков…"
        work {
            try {
                val device = hid.device() ?: throw IllegalStateException("Очки отключились")
                hid.open(device)
                val id = hid.identity()
                ui {
                    identity = id
                    log("модель: ${ModelGate.modelName(id.pid)}, SoC ${id.soc}, Pilot ${id.pilot}, SKU ${id.sku}")
                    evaluate()
                    statusView.text = "Очки прочитаны."
                }
            } catch (t: Throwable) {
                ui { fail("Не удалось прочитать очки", t) }
            } finally {
                runCatching { hid.close() }
            }
        }
    }

    private fun evaluate() {
        val id = identity ?: return
        val result = ModelGate.verify(id, pkg, expectedSha)
        verdict = result
        val text = StringBuilder()
        text.append("МОДЕЛЬ  ").append(ModelGate.modelName(id.pid)).append('\n')
        for (check in result.checks) {
            text.append(if (check.ok) "OK   " else "НЕТ  ")
                .append(check.name).append(": ").append(check.detail).append('\n')
        }
        checksView.text = text.toString()
        refresh()
    }

    // ------------------------------------------------------------- firmware

    private fun fetchFirmware() {
        if (firmware != null && pkg != null) {
            statusView.text = "Прошивка уже скачана и проверена."
            return
        }
        cancelled = false
        statusView.text = "Ищу последний релиз прошивки…"
        progress.progress = 0
        work {
            try {
                val rel = FirmwareSource.latest()
                ui {
                    release = rel
                    statusView.text = "Релиз ${rel.tag}: ${rel.bin.name}"
                    log("релиз ${rel.tag}, файл ${rel.bin.name}")
                }
                val sha = FirmwareSource.expectedSha(rel)
                val target = File(cacheDir, "firmware.bin")
                if (target.exists() && !target.delete()) throw IllegalStateException("Не удалось перезаписать файл прошивки")
                val actual = FirmwareSource.download(rel.bin.url, target, { done, total ->
                    ui {
                        progress.progress = if (total > 0) (done * 100 / total).toInt() else 0
                        statusView.text = "Скачано ${done / (1024 * 1024)} МБ из ${if (total > 0) "${total / (1024 * 1024)} МБ" else "?"}"
                    }
                }, { cancelled })
                if (!actual.equals(sha, ignoreCase = true)) {
                    target.delete()
                    throw IllegalStateException("SHA256 файла не совпал с релизом")
                }
                ui {
                    expectedSha = sha
                    statusView.text = "Проверяю контейнер прошивки…"
                    progress.progress = 0
                }
                val zip = File(cacheDir, "firmware.zip")
                val parsed = Container.read(target, xorKeyFor(headerPilot(target)), zip)
                ui {
                    firmware = target
                    pkg = parsed
                    log("прошивка ${parsed.pilot}, файлов ${parsed.files.size}, sha256 ${parsed.sha256}")
                    evaluate()
                    statusView.text = if (verdict?.flashable == true) {
                        "Прошивка проверена. Можно прошивать."
                    } else {
                        "Прошивка проверена, но проверки модели не пройдены."
                    }
                }
            } catch (t: Throwable) {
                ui { fail("Не удалось получить прошивку", t) }
            }
        }
    }

    private fun headerPilot(file: File): String {
        RandomAccessFile(file, "r").use { handle ->
            val header = ByteArray(64)
            handle.readFully(header)
            return String(header, 16, 20, Charsets.US_ASCII)
        }
    }

    /** XOR key of the zip inside the container, per firmware line (see package_format.py). */
    private fun xorKeyFor(pilot: String): Int = when (pilot) {
        "2.0.0.20260920102250" -> 0x66
        "1.9.1.20260914175625" -> 0x69
        else -> throw IllegalStateException("Неизвестная версия Pilot в прошивке: $pilot")
    }

    // ---------------------------------------------------------------- flash

    private fun confirmFlash() {
        val result = verdict ?: return
        if (!result.flashable) {
            AlertDialog.Builder(this)
                .setTitle("Прошивка не подходит")
                .setMessage(result.failed.joinToString("\n") { "${it.name}: ${it.detail}" })
                .setPositiveButton("Понятно", null)
                .show()
            return
        }
        val id = identity ?: return
        val pack = pkg ?: return
        val message = buildString {
            append("Модель: ").append(ModelGate.modelName(id.pid)).append('\n')
            append("Сейчас: Pilot ").append(id.pilot).append(", SKU ").append(id.sku).append('\n')
            append("Будет: Pilot ").append(pack.pilot).append('\n')
            append("Файл: ").append(release?.bin?.name ?: pack.file.name).append('\n')
            append("SHA256: ").append(pack.sha256.take(16)).append("…\n\n")
            append("Не отключайте кабель до конца записи (5–10 минут).")
        }
        AlertDialog.Builder(this)
            .setTitle("Прошить очки?")
            .setMessage(message)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Прошить") { _, _ -> flash() }
            .show()
    }

    private fun flash() {
        val file = firmware ?: return
        cancelled = false
        acquireWake()
        work {
            try {
                ui {
                    statusView.text = "Проверяю очки перед записью…"
                    progress.progress = 0
                    setBusy(true)
                }
                val device = hid.device() ?: throw IllegalStateException("Очки отключились")
                if (!hid.hasPermission(device)) throw IllegalStateException("Нет разрешения на USB")
                hid.open(device)
                val id = hid.identity()
                val gate = ModelGate.verify(id, pkg, expectedSha)
                if (!gate.flashable) {
                    throw IllegalStateException("Проверки не пройдены: " +
                        gate.failed.joinToString("; ") { "${it.name} — ${it.detail}" })
                }
                ui {
                    identity = id
                    statusView.text = "Запись прошивки. Не отключайте кабель!"
                }
                hid.transmit(file, { percent ->
                    ui {
                        progress.progress = percent
                        statusView.text = "Запись прошивки: $percent%"
                    }
                }, { cancelled })
                ui {
                    progress.progress = 88
                    statusView.text = "Очки применяют прошивку и перезагружаются…"
                }
                runCatching { hid.close() }
                awaitReboot(pkg?.pilot ?: return@work)
            } catch (t: Throwable) {
                ui { fail("Запись прошивки прервана", t) }
            } finally {
                ui {
                    setBusy(false)
                    releaseWake()
                }
            }
        }
    }

    /**
     * Waits for the glasses to come back after the write and confirms they run the new Pilot.
     * Android may ask for USB permission again after re-enumeration.
     */
    private fun awaitReboot(expectedPilot: String) {
        val deadline = System.currentTimeMillis() + 120_000
        var device: UsbDevice? = null
        while (System.currentTimeMillis() < deadline) {
            device = hid.device()
            if (device != null) break
            Thread.sleep(2_000)
        }
        val found = device ?: run {
            ui {
                progress.progress = 100
                statusView.text = "Очки не вернулись за 2 минуты. Переподключите кабель и нажмите «Проверить очки»."
            }
            return
        }
        ui { statusView.text = "Очки вернулись, проверяю версию…" }
        if (!hid.hasPermission(found)) {
            ui {
                hid.requestPermission(found) { granted ->
                    if (granted) verifyAfterReboot(expectedPilot) else {
                        statusView.text = "Нужно разрешение на USB, чтобы проверить прошивку."
                    }
                }
            }
            return
        }
        verifyAfterReboot(expectedPilot)
    }

    private fun verifyAfterReboot(expectedPilot: String) {
        work {
            var last: Throwable? = null
            for (attempt in 1..15) {
                try {
                    val device = hid.device() ?: throw IllegalStateException("Очки отключились")
                    if (!hid.hasPermission(device)) throw IllegalStateException("Нет разрешения на USB")
                    hid.open(device)
                    val id = hid.identity()
                    ui {
                        identity = id
                        log("после прошивки: Pilot ${id.pilot}")
                        evaluate()
                    }
                    if (id.pilot == expectedPilot) {
                        ui {
                            progress.progress = 100
                            statusView.text = "Готово. Очки на прошивке $expectedPilot."
                        }
                        return@work
                    }
                    last = IllegalStateException("Очки ещё на Pilot ${id.pilot}, ждём $expectedPilot")
                } catch (t: Throwable) {
                    last = t
                } finally {
                    runCatching { hid.close() }
                }
                Thread.sleep(4_000)
            }
            ui {
                progress.progress = 100
                statusView.text = "Прошивка передана, но версия не подтверждена: ${last?.message}"
            }
        }
    }

    // -------------------------------------------------------------- packages

    private fun installPackages() {
        if (!Net.hasEthernet(this)) {
            AlertDialog.Builder(this)
                .setTitle("Нет USB-сети очков")
                .setMessage(
                    "Кабель должен передавать данные, очки — быть прошиты нашей прошивкой (root-shell) и " +
                        "успеть загрузиться. Проверить связь можно в «Терминале».",
                )
                .setPositiveButton("Понятно", null)
                .show()
            return
        }
        val settings = Settings(this)
        AlertDialog.Builder(this)
            .setTitle("Установить программы?")
            .setMessage(
                "Будут поставлены все программы по умолчанию с их зависимостями.\n\n" +
                    "Очки: ${settings.user}@${settings.host}:${settings.port}, пароль " +
                    (if (settings.isDefaultPassword) "стандартный (Xreal#Root26)" else "свой из настроек") +
                    ".\n\nСкачивание идёт с GitHub на телефон, передача — по USB-кабелю на очки.",
            )
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Установить") { _, _ -> runInstall(settings) }
            .show()
    }

    private fun runInstall(settings: Settings) {
        acquireWake()
        setBusy(true)
        statusView.text = "Готовлю SSH к очкам…"
        progress.progress = 0
        work {
            var ssh: Ssh? = null
            try {
                val network = Net.ethernet(this) ?: throw IllegalStateException("Нет USB-сети очков")
                val session = Ssh(settings.host, settings.port, settings.user, settings.password, network)
                ssh = session
                ui { statusView.text = "Вход на очки…" }
                session.connect()
                ui { log("SSH: ${settings.user}@${settings.host}:${settings.port} — вход выполнен") }
                val installer = Installer(session, cacheDir, { line -> ui { log(line) } }, { percent ->
                    ui {
                        progress.progress = percent
                        statusView.text = "Установка программ: $percent%"
                    }
                })
                val result = installer.run()
                ui {
                    progress.progress = 100
                    statusView.text = if (result.rebootNeeded) {
                        "Установлено: ${result.installed.joinToString(", ")}. Нужна перезагрузка очков."
                    } else {
                        "Установлено: ${result.installed.joinToString(", ")}."
                    }
                    log("готово: ${result.installed.joinToString(", ")}")
                    if (result.rebootNeeded) askReboot(installer) else refresh()
                }
            } catch (t: Throwable) {
                ui { fail("Установка не удалась", t) }
            } finally {
                ui {
                    setBusy(false)
                    releaseWake()
                }
                runCatching { ssh?.close() }
            }
        }
    }

    private fun askReboot(installer: Installer) {
        AlertDialog.Builder(this)
            .setTitle("Перезагрузить очки?")
            .setMessage("Программы установлены. Перезагрузить сейчас, чтобы меню заработало?")
            .setNegativeButton("Позже", null)
            .setPositiveButton("Перезагрузить") { _, _ ->
                work {
                    try {
                        installer.reboot()
                        ui { statusView.text = "Очки перезагружаются. Меню — 4 нажатия кнопки на дужке." }
                    } catch (t: Throwable) {
                        ui { fail("Перезагрузка не удалась", t) }
                    }
                }
            }
            .show()
    }

    // ------------------------------------------------------------------ ui

    private fun setBusy(value: Boolean) {
        busy = value
        btnCheck.isEnabled = !value
        btnDownload.isEnabled = !value && (firmware == null || pkg == null)
        btnInstall.isEnabled = !value
        btnTerminal.isEnabled = !value
        btnSettingsBtn.isEnabled = !value
        btnFlash.isEnabled = !value && verdict?.flashable == true && firmware != null && hid.device() != null
    }

    private fun refresh() {
        setBusy(busy)
    }

    private fun fail(prefix: String, t: Throwable) {
        statusView.text = "$prefix: ${t.message ?: t.javaClass.simpleName}"
        log("ОШИБКА $prefix: ${t.message ?: t.javaClass.name}")
    }

    private fun ui(block: () -> Unit) = main.post(block)

    private fun work(block: () -> Unit) {
        Thread(block, "xreal-work").start()
    }

    private fun log(line: String) {
        ui {
            logView.append(line + "\n")
        }
    }

    private fun acquireWake() {
        if (wake?.isHeld == true) return
        val manager = getSystemService(POWER_SERVICE) as PowerManager
        wake = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xrealflash:flash").also {
            it.acquire(30 * 60 * 1000L)
        }
    }

    private fun releaseWake() {
        runCatching { if (wake?.isHeld == true) wake?.release() }
        wake = null
    }
}
