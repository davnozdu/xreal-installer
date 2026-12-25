package org.xrealflash

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File

/**
 * Our programs for the phone itself, this app included: the latest GitHub release against the
 * installed version, the APK checked against SHA256SUMS.txt, then Android's own install dialog.
 */
object PhoneApps {

    data class App(val repo: String, val packageName: String, val title: String, val about: String, val asset: (String) -> String)

    /** A new entry also needs a line in <queries> of the manifest. */
    val ALL = listOf(
        App(Packages.INSTALLER_REPO, "org.xrealflash", "XREAL Прошивальщик", "это приложение") { "xreal-flasher-$it.apk" },
        App("davnozdu/xreal-android-companion", "org.xrealstream", "XREAL Stream", "видео и приложения с телефона на очки") { "xreal-stream-debug.apk" },
        App("davnozdu/xreal-boosteroid", "org.xrealboosteroid", "XREAL Boosteroid (бета)", "вход, игры и геймпад для Boosteroid на очках") { "xreal-boosteroid-phone.apk" },
    )

    data class State(val app: App, val installed: String?, val latest: String?) {
        /** Only a higher number counts: a newer build installed by hand is never replaced by an older one. */
        val outdated: Boolean get() = latest != null && (installed == null || compare(latest, installed) > 0)
    }

    fun states(context: Context): List<State> = ALL.map { app ->
        val installed = runCatching { context.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
        State(app, installed, runCatching { Packages.latestTag(app.repo) }.getOrNull())
    }

    /** v0.10.1 against 0.9: numbers, not letters. */
    fun compare(a: String, b: String): Int {
        fun numbers(s: String) = Regex("\\d+").findAll(s.substringBefore('-')).map { it.value.toLong() }.toList()
        val x = numbers(a)
        val y = numbers(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrNull(i) ?: 0L).compareTo(y.getOrNull(i) ?: 0L)
            if (c != 0) return c
        }
        return 0
    }

    fun download(context: Context, state: State, onProgress: (Long, Long) -> Unit): File {
        val tag = state.latest ?: throw IllegalStateException("У ${state.app.repo} нет релизов")
        val asset = state.app.asset(tag)
        val expected = Packages.sums(state.app.repo, tag)[asset]
            ?: throw IllegalStateException("В релизе ${state.app.repo} $tag нет $asset")
        val target = File(context.cacheDir, "phone-app.apk")
        val url = "https://github.com/${state.app.repo}/releases/download/$tag/$asset"
        val actual = FirmwareSource.download(url, target, onProgress)
        if (!actual.equals(expected, ignoreCase = true)) {
            target.delete()
            throw IllegalStateException("$asset: sha256 не совпал с релизом $tag")
        }
        return target
    }

    /** Hands the APK to Android; [done] gets null on success or the reason of the failure. */
    fun install(context: Context, apk: File, packageName: String, done: (String?) -> Unit) {
        val app = context.applicationContext
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(packageName)
        val id = installer.createSession(params)
        val action = "org.xrealflash.INSTALLED.$id"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return
                }
                runCatching { app.unregisterReceiver(this) }
                done(
                    when (status) {
                        PackageInstaller.STATUS_SUCCESS -> null
                        PackageInstaller.STATUS_FAILURE_ABORTED -> "установка отменена"
                        PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                            "стоит версия с другой подписью: удалите её и поставьте снова"
                        else -> intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "код $status"
                    },
                )
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            app.registerReceiver(receiver, IntentFilter(action))
        }
        try {
            installer.openSession(id).use { session ->
                session.openWrite("app.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val sender = PendingIntent.getBroadcast(app, id, Intent(action).setPackage(app.packageName), flags)
                session.commit(sender.intentSender)
            }
        } catch (t: Throwable) {
            runCatching { app.unregisterReceiver(receiver) }
            runCatching { installer.abandonSession(id) }
            throw t
        }
    }
}
