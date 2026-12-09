package org.xrealflash

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import com.jcraft.jsch.ChannelShell

/**
 * A real shell on the glasses: `shell` channel with a PTY over the USB ethernet link, so
 * `xreal-pkg status`, logs and anything else work from the phone without a computer.
 */
class TerminalActivity : Activity() {

    private lateinit var output: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var status: TextView

    private var ssh: Ssh? = null
    private var shell: ChannelShell? = null
    @Volatile private var alive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_terminal)
        findViewById<View>(R.id.root).applySystemBarInsets()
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
                val network = target.network
                val host = target.host
                val session = Ssh(host, target.port, settings.user, settings.password, network)
                try {
                    session.connect(8_000)
                    val channel = session.openShell()
                    channel.setPtySize(120, 40, 1200, 600)
                    channel.connect(15_000)
                    ssh = session
                    shell = channel
                    alive = true
                    ui { status.text = "Очки: ${settings.user}@$host:${target.port} через ${target.label} — можно вводить команды" }
                    val stream = channel.inputStream
                    val buffer = ByteArray(4096)
                    while (alive) {
                        val n = stream.read(buffer)
                        if (n < 0) break
                        if (n > 0) append(String(buffer, 0, n, Charsets.UTF_8))
                    }
                    ui { if (alive) status.text = "Сессия закрыта" }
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
        val text = input.text.toString()
        input.setText("")
        val channel = shell
        if (channel == null) {
            status.text = "Нет соединения"
            return
        }
        try {
            val out = channel.outputStream
            out.write((text + "\n").toByteArray())
            out.flush()
        } catch (t: Throwable) {
            status.text = "Запись не удалась: ${t.message}"
        }
    }

    private fun append(text: String) {
        ui {
            output.append(text.replace("\r\n", "\n").replace('\r', '\n'))
            if (output.length() > 200_000) {
                output.text = output.text.subSequence(output.length() - 100_000, output.length())
            }
            scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    private fun ui(block: () -> Unit) = runOnUiThread(block)

    override fun onDestroy() {
        alive = false
        runCatching { shell?.disconnect() }
        runCatching { ssh?.close() }
        super.onDestroy()
    }
}
