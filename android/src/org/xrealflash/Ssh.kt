package org.xrealflash

import android.net.Network
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import java.io.File
import java.net.Socket
import javax.net.SocketFactory

/**
 * SSH to the glasses, in-process: JSch inside the APK, so nothing has to be installed on the
 * phone. The glasses run dropbear 2019.78, which only offers `ssh-rsa` host keys and password
 * auth — both are enabled explicitly, otherwise the handshake dies with
 * "no matching host key type".
 *
 * The socket goes through the ethernet network of the USB link (`Network.getSocketFactory()`),
 * which is what makes this work without root.
 */
class Ssh(
    private val host: String,
    private val port: Int,
    private val user: String,
    private val password: String,
    private val network: Network?,
    private val keyPath: File? = null,
) {

    private var session: Session? = null

    val isConnected: Boolean get() = session?.isConnected == true

    fun connect(timeoutMs: Int = 12_000): Session {
        session?.let { if (it.isConnected) return it else it.disconnect() }
        val jsch = JSch()
        if (keyPath != null && keyPath.exists() && keyPath.length() > 0) {
            jsch.addIdentity(keyPath.absolutePath)
        }
        val created = jsch.getSession(user, host, port)
        created.setPassword(password)
        created.setConfig("StrictHostKeyChecking", "no")
        created.setConfig("PreferredAuthentications", "publickey,password,keyboard-interactive")
        // Only algorithms JSch 0.1.55 actually implements. Listing curve25519-sha256 or
        // rsa-sha2-* makes receive_kexinit() look up a null class name and the login dies
        // with a bare NullPointerException instead of a negotiation error.
        created.setConfig("server_host_key", "ssh-rsa,ssh-dss")
        created.setConfig(
            "kex",
            "ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521," +
                "diffie-hellman-group14-sha256,diffie-hellman-group14-sha1",
        )
        if (network != null) created.setSocketFactory(NetworkSocketFactory(network.socketFactory))
        // dropbear falls back to keyboard-interactive when a key is rejected; without a
        // UserInfo JSch dereferences null there and the caller only ever sees an NPE.
        created.userInfo = object : com.jcraft.jsch.UserInfo {
            override fun getPassphrase(): String? = null
            override fun getPassword(): String = password
            override fun promptPassword(message: String?): Boolean = true
            override fun promptPassphrase(message: String?): Boolean = false
            override fun promptYesNo(message: String?): Boolean = false
            override fun showMessage(message: String?) = Unit
        }
        created.connect(timeoutMs)
        session = created
        return created
    }

    /** Runs one command, returns merged stdout+stderr. Throws on a non-zero exit status. */
    fun exec(command: String, timeoutMs: Int = 120_000): String {
        val (status, output) = run(command, timeoutMs)
        if (status != 0) {
            throw IllegalStateException(
                "Команда на очках завершилась с кодом $status: $command\n${output.trim()}",
            )
        }
        return output
    }

    /**
     * Runs one command and returns (exit status, merged stdout+stderr) without throwing.
     *
     * The terminal on the phone uses this instead of an interactive shell channel: dropbear
     * closes a `shell` session here right after the prompt (measured from the glasses: the
     * session count goes 2 -> 3 -> 2 within a second), while `exec` channels answer reliably.
     */
    fun run(command: String, timeoutMs: Int = 120_000): Pair<Int, String> {
        val current = session ?: throw IllegalStateException("Нет SSH-соединения с очками")
        val channel = current.openChannel("exec") as ChannelExec
        channel.setCommand(command)
        channel.setInputStream(null)
        val output = StringBuilder()
        try {
            val stream = channel.inputStream
            channel.connect(10_000)
            val buffer = ByteArray(8 * 1024)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                while (stream.available() > 0) {
                    val n = stream.read(buffer)
                    if (n > 0) output.append(String(buffer, 0, n, Charsets.UTF_8))
                }
                if (channel.isClosed) break
                if (System.currentTimeMillis() > deadline) {
                    throw IllegalStateException("Команда не завершилась за ${timeoutMs / 1000} с: $command")
                }
                Thread.sleep(30)
            }
            while (stream.available() > 0) {
                val n = stream.read(buffer)
                if (n > 0) output.append(String(buffer, 0, n, Charsets.UTF_8))
            }
            return channel.exitStatus to output.toString()
        } finally {
            runCatching { channel.disconnect() }
        }
    }

    /** `cat > remotePath`, streaming the file; returns nothing, throws when the write fails. */
    fun push(file: File, remotePath: String, onProgress: (Long) -> Unit = {}) {
        val current = session ?: throw IllegalStateException("Нет SSH-соединения с очками")
        val channel = current.openChannel("exec") as ChannelExec
        channel.setCommand("cat > " + quote(remotePath))
        channel.connect(15_000)
        try {
            val out = channel.outputStream
            var sent = 0L
            file.inputStream().use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    out.write(buffer, 0, n)
                    out.flush()
                    sent += n
                    onProgress(sent)
                }
            }
            out.close()
            val deadline = System.currentTimeMillis() + 60_000
            while (!channel.isClosed) {
                if (System.currentTimeMillis() > deadline) throw IllegalStateException("Очки не приняли $remotePath")
                Thread.sleep(50)
            }
            if (channel.exitStatus != 0) throw IllegalStateException("Очки не приняли $remotePath (код ${channel.exitStatus})")
        } finally {
            runCatching { channel.disconnect() }
        }
    }

    fun openShell(): ChannelShell {
        val current = session ?: throw IllegalStateException("Нет SSH-соединения с очками")
        val channel = current.openChannel("shell") as ChannelShell
        channel.setPtyType("xterm")
        return channel
    }

    fun close() {
        runCatching { session?.disconnect() }
        session = null
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** JSch wants its own SocketFactory; Android gives us a network-bound javax one. */
    private class NetworkSocketFactory(private val delegate: SocketFactory) :
        com.jcraft.jsch.SocketFactory {
        override fun createSocket(host: String, port: Int): Socket = delegate.createSocket(host, port)
        override fun getInputStream(socket: Socket) = socket.getInputStream()
        override fun getOutputStream(socket: Socket) = socket.getOutputStream()
    }
}
