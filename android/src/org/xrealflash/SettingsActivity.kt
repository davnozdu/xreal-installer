package org.xrealflash

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

/** Password/address of the glasses' SSH: the default comes from the firmware, and a user who
 *  ran `passwd` on the glasses enters their own here. */
class SettingsActivity : Activity() {

    private lateinit var password: EditText
    private lateinit var host: EditText
    private lateinit var port: EditText
    private lateinit var user: EditText
    private lateinit var note: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<View>(R.id.root).applySystemBarInsets()
        actionBar?.title = "Настройки"

        password = findViewById(R.id.settingsPassword)
        host = findViewById(R.id.settingsHost)
        port = findViewById(R.id.settingsPort)
        user = findViewById(R.id.settingsUser)
        note = findViewById(R.id.settingsNote)

        val settings = Settings(this)
        password.setText(settings.password)
        host.setText(settings.host)
        port.setText(settings.port.toString())
        user.setText(settings.user)
        showNote(settings)

        findViewById<Button>(R.id.settingsSave).setOnClickListener {
            val newPort = port.text.toString().toIntOrNull()
            if (newPort == null || newPort !in 1..65535) {
                note.text = "Порт должен быть числом 1..65535"
                return@setOnClickListener
            }
            val newPassword = password.text.toString()
            if (newPassword.isEmpty()) {
                note.text = "Пароль не может быть пустым"
                return@setOnClickListener
            }
            settings.password = newPassword
            settings.host = host.text.toString().ifBlank { Settings.DEFAULT_HOST }
            settings.port = newPort
            settings.user = user.text.toString().ifBlank { Settings.DEFAULT_USER }
            note.text = "Сохранено."
            showNote(settings)
        }

        findViewById<Button>(R.id.settingsReset).setOnClickListener {
            password.setText(Settings.DEFAULT_PASSWORD)
            host.setText(Settings.DEFAULT_HOST)
            port.setText(Settings.DEFAULT_PORT.toString())
            user.setText(Settings.DEFAULT_USER)
            settings.password = Settings.DEFAULT_PASSWORD
            settings.host = Settings.DEFAULT_HOST
            settings.port = Settings.DEFAULT_PORT
            settings.user = Settings.DEFAULT_USER
            note.text = "Вернули стандартные значения."
            showNote(settings)
        }
    }

    private fun showNote(settings: Settings) {
        val state = if (settings.isDefaultPassword) "стандартный (как в прошивке)" else "свой"
        note.text = "Пароль: $state · ${settings.user}@${settings.host}:${settings.port}"
    }
}
