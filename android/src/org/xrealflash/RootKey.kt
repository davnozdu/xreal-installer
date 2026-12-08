package org.xrealflash

import android.content.Context
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import java.io.File

/**
 * Our own SSH key, generated once in the app and written into the glasses' `authorized_keys`
 * exactly as `pc/xreal-install.sh` does it. After that the root password is not needed:
 * the phone logs in by key, even if someone changed `passwd` on the glasses.
 */
object RootKey {

    class Material(val privateFile: File, val publicLine: String)

    fun ensure(context: Context, comment: String = "xreal-flasher"): Material {
        val privateFile = File(context.filesDir, "id_rsa_xrealflash")
        val publicFile = File(context.filesDir, "id_rsa_xrealflash.pub")
        if (!privateFile.exists() || privateFile.length() == 0L) {
            val jsch = JSch()
            val pair = KeyPair.genKeyPair(jsch, KeyPair.RSA, 3072)
            try {
                pair.writePrivateKey(privateFile.absolutePath)
                pair.writePublicKey(publicFile.absolutePath, comment)
            } finally {
                pair.dispose()
            }
            privateFile.setReadable(false, false)
            privateFile.setReadable(true, true)
        }
        val line = publicFile.readText().trim()
        if (line.isEmpty()) throw IllegalStateException("Не удалось прочитать открытый ключ")
        return Material(privateFile, line)
    }

    /** Adds the key to both places dropbear looks at, then syncs. */
    fun install(ssh: Ssh, material: Material) {
        val pub = material.publicLine.replace("'", "")
        ssh.exec(
            "umask 077; mkdir -p /etc/dropbear /root/.ssh; " +
                "for f in /etc/dropbear/authorized_keys /root/.ssh/authorized_keys; do " +
                "grep -qF '$pub' \$f 2>/dev/null || echo '$pub' >> \$f; done; sync; echo ok",
        )
    }
}
