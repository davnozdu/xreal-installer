package org.xrealflash

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.os.Bundle
import android.view.View
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.WindowManager
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.SynchronousQueue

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
    private lateinit var btnUpdate: Button
    private lateinit var btnPhone: Button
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

    private companion object {
        /** Прошивка с root по SSH: BIN и апдейтер для компьютера. */
        const val FLASH_URL = "https://github.com/davnozdu/xreal-one-pro-russian/releases/tag/root-shell-v1"

        /** Установщик программ для macOS, Linux и Windows. */
        const val PC_URL = "https://github.com/davnozdu/xreal-installer/releases/latest"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.root).applySystemBarInsets()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        statusView = findViewById(R.id.status)
        checksView = findViewById(R.id.checks)
        logView = findViewById(R.id.log)
        progress = findViewById(R.id.progress)
        btnCheck = findViewById(R.id.btnCheck)
        btnDownload = findViewById(R.id.btnDownload)
        btnFlash = findViewById(R.id.btnFlash)
        btnInstall = findViewById(R.id.btnInstall)
        btnUpdate = findViewById(R.id.btnUpdate)
        btnPhone = findViewById(R.id.btnPhone)
        btnTerminal = findViewById(R.id.btnTerminal)
        btnSettingsBtn = findViewById(R.id.btnSettings)

        hid = XrealHid(this)
        btnCheck.setOnClickListener { checkDevice() }
        btnDownload.setOnClickListener { fetchFirmware() }
        btnFlash.setOnClickListener { rootStep() }
        btnInstall.setOnClickListener { startInstall(ask = true) }
        btnUpdate.setOnClickListener { startInstall(ask = false) }
        btnPhone.setOnClickListener { phoneApps(quiet = false) }
        btnTerminal.setOnClickListener { startActivity(Intent(this, TerminalActivity::class.java)) }
        btnSettingsBtn.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }

        if (hid.device() == null) {
            statusView.text = "Очки не найдены. Подключите их кабелем с передачей данных."
        } else {
            statusView.text = "Очки подключены. Нажмите «Проверить очки»."
        }
        refresh()
        if (savedInstanceState == null) phoneApps(quiet = true)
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
                    Log.i("xrealflash", "identity pid=${id.pid} soc=${id.soc} pilot=${id.pilot} sku=${id.sku}")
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
        setBusy(true)
        work {
            try {
                prepareFirmware()
                ui {
                    statusView.text = if (verdict?.flashable == true) {
                        "Прошивка проверена. Можно прошивать."
                    } else {
                        "Прошивка проверена, но проверки модели не пройдены."
                    }
                }
            } catch (t: Throwable) {
                ui { fail("Не удалось получить прошивку", t) }
            } finally {
                ui { setBusy(false) }
            }
        }
    }

    /** Downloads and validates the release BIN; safe to call from a worker thread. */
    private fun prepareFirmware() {
        if (firmware != null && pkg != null) return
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
        val parsed = Container.read(target, xorKeyFor(headerPilot(target)), File(cacheDir, "firmware.zip"))
        ui {
            firmware = target
            pkg = parsed
            log("прошивка ${parsed.pilot}, файлов ${parsed.files.size}, sha256 ${parsed.sha256}")
            evaluate()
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
            append("Не отключайте кабель до конца записи (5–10 минут). После записи приложение проверит " +
                "root по SSH и поставит свой ключ — программы ставятся кнопкой «2».")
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
                            progress.progress = 88
                            statusView.text = "Прошивка $expectedPilot записана. Проверяю root по SSH…"
                            log("прошивка подтверждена: $expectedPilot")
                        }
                        finishRoot()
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

    /** Button 2/3: install every program (force) or only the newer versions. */
    private fun startInstall(ask: Boolean) {
        if (busy) return
        if (!Net.hasEthernet(this) && !Net.tunnelOpen()) {
            AlertDialog.Builder(this)
                .setTitle("Нет сети очков")
                .setMessage(
                    "Кабель должен передавать данные, очки — быть прошиты нашей прошивкой (root-shell) и " +
                        "успеть загрузиться. Проверить связь можно в «Терминале».",
                )
                .setPositiveButton("Понятно", null)
                .show()
            return
        }
        acquireWake()
        setBusy(true)
        progress.progress = 0
        statusView.text = if (ask) "Смотрю, что есть на очках…" else "Проверяю обновления программ…"
        work {
            var ssh: Ssh? = null
            try {
                val settings = Settings(this)
                ssh = connectForRoot(settings)
                runInstaller(ssh, ask)
            } catch (t: Throwable) {
                ui { fail(if (ask) "Установка не удалась" else "Обновление не удалось", t) }
            } finally {
                runCatching { ssh?.close() }
                ui {
                    setBusy(false)
                    releaseWake()
                }
            }
        }
    }

    /**
     * Step 1: root.
     *
     * Запись прошивки с телефона ещё не проверена на живых очках, поэтому кнопка только
     * объясняет, что делать: прошивать с компьютера, а сюда возвращаться за установкой и
     * обновлением программ. Сам код записи остаётся рядом ([confirmFlash]) и включится,
     * когда канал будет проверен.
     */
    private fun rootStep() {
        if (busy) return
        AlertDialog.Builder(this)
            .setTitle("Прошивка с телефона не проверена")
            .setMessage(
                "Запись прошивки с телефона ещё не проверена на живых очках — кнопка этого не делает.\n\n" +
                    "Прошейте очки с компьютера по кабелю: страница прошивки " + FLASH_URL + "\n" +
                    "и установщик программ " + PC_URL + "\n\n" +
                    "После перезагрузки очки пускают по SSH как root. Здесь уже работают: чтение модели, " +
                    "проверка прошивки, установка и обновление программ, терминал.",
            )
            .setPositiveButton("Открыть прошивку") { _, _ -> openUrl(FLASH_URL) }
            .setNeutralButton("Установщик для ПК") { _, _ -> openUrl(PC_URL) }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun openUrl(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }.onFailure { fail("Не нашлось браузера", it) }
    }

    /** Runs after the flash has been confirmed: SSH as root, then our key. */
    private fun finishRoot() {
        val settings = Settings(this)
        var session: Ssh? = null
        try {
            ui { statusView.text = "Прошивка с root записана. Жду SSH и проверяю root…" }
            session = waitForRoot(settings)
            installKey(session)
            ui {
                progress.progress = 100
                statusView.text = "Готово: прошивка с root, ключ установлен. Дальше — «2. Поставить приложения»."
                log("root подтверждён, ключ в authorized_keys")
            }
        } catch (t: Throwable) {
            ui {
                progress.progress = 100
                fail("Root не подтвердился — нажмите «1. Прошить и поставить root» ещё раз", t)
            }
        } finally {
            runCatching { session?.close() }
        }
    }

    /**
     * Login that must end as root. Both USB-ethernet links are tried (NCM 169.254.1.1 first,
     * then ECM 169.254.2.1) — the two networks are separate, so the right address has to be
     * matched with the right link. Key first, password as fallback.
     */
    private fun connectForRoot(settings: Settings, timeoutMs: Int = 12_000): Ssh {
        val key = runCatching { RootKey.ensure(this) }.getOrNull()
        val errors = ArrayList<String>()
        for (target in Net.targets(this, settings.host, settings.port)) {
            val network = target.network
            val host = target.host
            val ssh = Ssh(host, target.port, settings.user, settings.password, network, key?.privateFile)
            try {
                ssh.connect(timeoutMs)
                val uid = ssh.exec("id -u").trim()
                if (uid == "0") {
                    log("SSH: $host:${target.port} через ${target.label}")
                    return ssh
                }
                errors += "${target.label}: uid=$uid вместо 0"
            } catch (t: Throwable) {
                errors += "${target.label}: ${t.message ?: t.javaClass.simpleName}"
                Log.i("xrealflash", "SSH ${target.label} (${target.host}:${target.port}) не удался", t)
            }
            runCatching { ssh.close() }
        }
        throw IllegalStateException(errors.joinToString("; ").ifEmpty { "Нет сети очков" })
    }

    /** Same, but silence instead of an error when the glasses are not rooted yet. */
    private fun tryConnectRoot(settings: Settings): Ssh? = runCatching { connectForRoot(settings) }.getOrNull()

    /**
     * After a flash the glasses need up to a minute to boot and bring the ethernet function
     * back; the login is retried until the shell answers as root.
     */
    private fun waitForRoot(settings: Settings): Ssh {
        val deadline = System.currentTimeMillis() + 300_000
        val key = runCatching { RootKey.ensure(this) }.getOrNull()
        var last: Throwable? = null
        while (System.currentTimeMillis() < deadline) {
            for (target in Net.targets(this, settings.host, settings.port)) {
                if (System.currentTimeMillis() > deadline) break
                val ssh = Ssh(target.host, target.port, settings.user, settings.password, target.network, key?.privateFile)
                try {
                    ssh.connect(8_000)
                    val uid = ssh.exec("id -u").trim()
                    if (uid == "0") return ssh
                    last = IllegalStateException("uid=$uid вместо 0")
                } catch (t: Throwable) {
                    last = t
                }
                runCatching { ssh.close() }
            }
            Thread.sleep(3_000)
        }
        throw IllegalStateException(
            "Очки не пустили по SSH за 5 минут: ${last?.message ?: "нет сети"}. " +
                "Если пароль меняли на очках — впишите его в «Настройки SSH».",
        )
    }

    /** Writes our public key into both authorized_keys files and proves a key-only login works. */
    private fun installKey(session: Ssh) {
        val material = RootKey.ensure(this)
        RootKey.install(session, material)
        val settings = Settings(this)
        var last: Throwable? = null
        for (target in Net.targets(this, settings.host, settings.port)) {
            val check = Ssh(target.host, target.port, settings.user, "", target.network, material.privateFile)
            try {
                check.connect(8_000)
                if (check.exec("id -u").trim() == "0") return
                last = IllegalStateException("Ключ не принят на ${target.host}")
            } catch (t: Throwable) {
                last = t
            } finally {
                runCatching { check.close() }
            }
        }
        throw IllegalStateException("Ключ записан, но вход по ключу не сработал: ${last?.message}")
    }

    /** The list with ticks; called from a worker thread, returns when the user has answered. */
    private fun askPackages(catalog: List<Packages.Entry>, installed: Map<String, String>): Installer.Choice? {
        val shown = catalog.filter { it.id != "xpkg" }
        val ticks = BooleanArray(shown.size) { shown[it].byDefault || shown[it].id in installed }
        val names = shown.map { entry ->
            val version = installed[entry.id]?.let { " · стоит $it" } ?: ""
            "${entry.title}$version\n${entry.about}"
        }.toTypedArray<CharSequence>()
        val answer = SynchronousQueue<List<Installer.Choice>>()
        fun reply(force: Boolean?) {
            val ids = shown.filterIndexed { i, _ -> ticks[i] }.map { it.id }.toSet()
            val value = if (force == null) emptyList() else listOf(Installer.Choice(ids, force))
            work { answer.put(value) }
        }
        ui {
            if (isFinishing || isDestroyed) {
                reply(null)
                return@ui
            }
            AlertDialog.Builder(this)
                .setTitle("Что поставить на очки")
                .setMultiChoiceItems(names, ticks) { _, i, on -> ticks[i] = on }
                .setPositiveButton("Поставить") { _, _ -> reply(false) }
                .setNeutralButton("Переставить заново") { _, _ -> reply(true) }
                .setNegativeButton("Отмена") { _, _ -> reply(null) }
                .setOnCancelListener { reply(null) }
                .show()
        }
        return answer.take().firstOrNull()
    }

    /** Our apps on this phone. [quiet] = the check at start: speaks up only about an update. */
    private fun phoneApps(quiet: Boolean) {
        if (busy) return
        if (!quiet) statusView.text = "Смотрю релизы приложений…"
        work {
            val states = PhoneApps.states(this)
            ui {
                if (isFinishing || isDestroyed || busy) return@ui
                if (quiet) {
                    val names = states.filter { it.installed != null && it.outdated }.map { "${it.app.title} ${it.latest}" }
                    if (names.isNotEmpty()) log("есть обновления: ${names.joinToString(", ")} — кнопка «Приложения на телефоне»")
                    return@ui
                }
                statusView.text = "Приложения на телефоне"
                val names = states.map { state ->
                    val now = when {
                        state.latest == null -> if (state.installed == null) "релиз не найден" else "стоит ${state.installed}, релиз не найден"
                        state.installed == null -> "поставить ${state.latest}"
                        state.outdated -> "обновить ${state.installed} → ${state.latest}"
                        else -> "стоит ${state.installed}, новее нет"
                    }
                    "${state.app.title}: $now\n${state.app.about}"
                }.toTypedArray<CharSequence>()
                AlertDialog.Builder(this)
                    .setTitle("Приложения на телефоне")
                    .setItems(names) { _, i -> if (states[i].outdated) installPhoneApp(states[i]) }
                    .setNegativeButton("Закрыть", null)
                    .show()
            }
        }
    }

    private fun installPhoneApp(state: PhoneApps.State) {
        if (busy) return
        setBusy(true)
        progress.progress = 0
        statusView.text = "Скачиваю ${state.app.title} ${state.latest}…"
        work {
            try {
                val apk = PhoneApps.download(this, state) { done, total ->
                    ui { progress.progress = if (total > 0) (done * 100 / total).toInt() else 0 }
                }
                ui { statusView.text = "Подтвердите установку в окне Android" }
                PhoneApps.install(this, apk, state.app.packageName) { error ->
                    ui {
                        statusView.text = if (error == null) "${state.app.title} ${state.latest}: установлено"
                        else "${state.app.title}: $error"
                        log(statusView.text.toString())
                    }
                }
            } catch (t: Throwable) {
                ui { fail("${state.app.title} не поставить", t) }
            } finally {
                ui { setBusy(false) }
            }
        }
    }

    private fun runInstaller(session: Ssh, ask: Boolean) {
        val installer = Installer(
            session,
            cacheDir,
            { line -> ui { log(line) } },
            { percent ->
                ui {
                    progress.progress = percent
                    statusView.text = "Программы: $percent%"
                }
            },
            if (ask) ::askPackages else null,
        )
        val result = installer.run()
        ui {
            if (result.cancelled) {
                statusView.text = "Установка отменена."
                return@ui
            }
            progress.progress = 100
            val names = result.installed.joinToString(", ")
            statusView.text = when {
                result.installed.isEmpty() -> "Всё актуально: обновлять нечего."
                result.rebootNeeded -> "Поставлено: $names. Очки перезагружаются — меню по 4 нажатиям кнопки на дужке."
                else -> "Поставлено: $names."
            }
            log("итог: поставлено ${result.installed.size}, пропущено ${result.skipped.size}")
        }
        if (result.rebootNeeded) installer.reboot()
    }

    private fun showFlashDialog() {
        confirmFlash()
    }

    // ------------------------------------------------------------------ ui

    private fun setBusy(value: Boolean) {
        busy = value
        btnCheck.isEnabled = !value
        btnDownload.isEnabled = !value && (firmware == null || pkg == null)
        btnInstall.isEnabled = !value
        btnUpdate.isEnabled = !value
        btnPhone.isEnabled = !value
        btnTerminal.isEnabled = !value
        btnSettingsBtn.isEnabled = !value
        btnFlash.isEnabled = !value
    }

    private fun refresh() {
        setBusy(busy)
    }

    private fun fail(prefix: String, t: Throwable) {
        Log.e("xrealflash", "$prefix: ${t.javaClass.name}: ${t.message}", t)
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
