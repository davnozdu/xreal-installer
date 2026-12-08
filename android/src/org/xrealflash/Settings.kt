package org.xrealflash

import android.content.Context

/**
 * SSH-доступ к очкам. Пароль по умолчанию совпадает с прошивкой (`Xreal#Root26`), но его можно
 * сменить на очках — тогда новый вводится в настройках приложения и запоминается.
 */
class Settings(context: Context) {

    private val prefs = context.getSharedPreferences("xrealflash", Context.MODE_PRIVATE)

    var password: String
        get() = prefs.getString(KEY_PASSWORD, DEFAULT_PASSWORD) ?: DEFAULT_PASSWORD
        set(value) = prefs.edit().putString(KEY_PASSWORD, value).apply()

    var host: String
        get() = prefs.getString(KEY_HOST, DEFAULT_HOST) ?: DEFAULT_HOST
        set(value) = prefs.edit().putString(KEY_HOST, value).apply()

    var port: Int
        get() = prefs.getInt(KEY_PORT, DEFAULT_PORT)
        set(value) = prefs.edit().putInt(KEY_PORT, value).apply()

    var user: String
        get() = prefs.getString(KEY_USER, DEFAULT_USER) ?: DEFAULT_USER
        set(value) = prefs.edit().putString(KEY_USER, value).apply()

    val isDefaultPassword: Boolean get() = password == DEFAULT_PASSWORD

    companion object {
        const val DEFAULT_PASSWORD = "Xreal#Root26"
        const val DEFAULT_HOST = "169.254.1.1"
        const val DEFAULT_PORT = 22
        const val DEFAULT_USER = "root"
        private const val KEY_PASSWORD = "ssh.password"
        private const val KEY_HOST = "ssh.host"
        private const val KEY_PORT = "ssh.port"
        private const val KEY_USER = "ssh.user"
    }
}
