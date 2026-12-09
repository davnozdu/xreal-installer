package org.xrealflash

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView

/**
 * Shell on the glasses from the phone.
 *
 * Every line is one `exec` channel, not a long-lived `shell` session: dropbear on this image
 * closes an interactive session right after printing the prompt (the session count on the
 * glasses goes 2 -> 3 -> 2 within a second), so a PTY terminal showed the prompt and died.
 * Exec channels answer reliably, and the login profile's noisy `getprop` line never runs.
 *
 * The directory is kept between commands: a bare `cd` prefix is remembered and prepended.
 */
class TerminalActivity : Activity() {

    private lateinit var output: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var status: TextView

    private var ssh: Ssh? = null
    private var cwd = "/root"
    @Volatile private var busy = false
    @Volatile private var alive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_terminal)
        findViewById<View>(R.id.root).applySystemBarAndImeInsets()
        actionBar?.title = "Терминал очков"

        output = findViewById(R.id.terminalOut)
        scroll = findViewById(R.id.terminalScroll)
        input = findViewById(R.id.terminalIn)
        status = findViewById(R.id.terminalStatus)

        findViewById<Button>(R.id.terminalSend).setOnClickListener { send() }
        input.setOnEditorActionListener { _, _, _ ->
            send()
            true
        }
        connect()
    }

    private fun connect() {
        val settings = Settings(this)
        val targets = Net.targets(this, settings.host, settings.port)
        status.text = "Подключение к очкам по SSH…"
        Thread {
            val errors = ArrayList<String>()
            for (target in targets) {
                val session = Ssh(target.host, target.port, settings.user, settings.password, target.network)
                try {
                    session.connect(8_000)
                    val (code, out) = session.run("pwd; id -u", 15_000)
                    if (code != 0 || out.trim().lines().lastOrNull()?.trim() != "0") {
                        throw IllegalStateException("SSH отвечает, но root не подтверждён: ${out.trim()}")
                    }
                    cwd = out.lineSequence().firstOrNull()?.trim().orEmpty().ifEmpty { "/root" }
                    ssh = session
                    alive = true
                    ui {
                        status.text = "Очки: ${settings.user}@${target.host}:${target.port} через ${target.label}" +
                            " — введите команду"
                        append("root@очки:$cwd # ")
                    }
                    return@Thread
                } catch (t: Throwable) {
                    errors += "${target.label}: ${t.message ?: t.javaClass.simpleName}"
                    runCatching { session.close() }
                }
            }
            val text = errors.joinToString("; ").ifEmpty { "нет сети очков" }
            ui {
                status.text = "Не удалось подключиться: $text"
                append("\n[ошибка] $text\n")
            }
        }.start()
    }

    private fun send() {
        val line = input.text.toString().trim()
        input.setText("")
        val session = ssh
        if (session == null || !alive) {
            status.text = "Нет соединения с очками"
            return
        }
        if (line.isEmpty()) return
        if (busy) return
        busy = true
        status.text = "Выполняю: $line"
        append(line + "\n")
        Thread {
            try {
                if (line == "cd" || line.startsWith("cd ")) {
                    val target = line.removePrefix("cd").trim().ifEmpty { "/root" }
                    val (code, out) = session.run("cd ${quote(target)} && pwd", 15_000)
                    val dir = out.trim().lines().lastOrNull()?.trim().orEmpty()
                    if (code == 0 && dir.startsWith("/")) {
                        cwd = dir
                        append("")
                    } else {
                        append((out.trim().ifEmpty { "cd: $target" }) + "\n")
                    }
                    append("\nroot@очки:$cwd # ")
                    return@Thread
                }
                val (code, out) = session.run("cd ${quote(cwd)} && " + line, 120_000)
                append(out.replace("\r\n", "\n"))
                if (code != 0) append("[код $code]\n")
                append("\nroot@очки:$cwd # ")
            } catch (t: Throwable) {
                append("[ошибка] ${t.message ?: t.javaClass.simpleName}\n")
                if (!(session.isConnected)) {
                    alive = false
                    status.text = "Соединение потеряно — откройте терминал заново"
                }
            } finally {
                busy = false
                ui { status.text = "Очки подключены — введите команду" }
            }
        }.start()
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun append(text: String) {
        if (text.isEmpty()) return
        ui {
            output.append(text)
            if (output.length() > 200_000) {
                output.text = output.text.subSequence(output.length() - 100_000, output.length())
            }
            scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    private fun ui(block: () -> Unit) = runOnUiThread(block)

    override fun onDestroy() {
        alive = false
        runCatching { ssh?.close() }
        super.onDestroy()
    }
}
