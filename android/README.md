# XREAL Прошивальщик для Android

Приложение для телефона: прошивает очки XREAL One Pro и не требует ни компьютера, ни root на телефоне.

## Что делает

1. Находит очки на USB (VID `3318`, PID `0436`), просит у Android разрешение на доступ к устройству
   и забирает HID-интерфейс OTA себе (`claimInterface(force = true)` отцепляет системный `usbhid`).
2. Читает у очков SoC, версию Pilot и SKU командами `38`, `4627`, `204` — только чтение.
3. Проверяет, что это наши очки: One Pro, SoC `15.1.03.603_20260914`, Pilot из поддерживаемых,
   SKU `X1112010`/`X1112011`.
4. Сама скачивает прошивку из последнего релиза
   [davnozdu/xreal-one-pro-russian](https://github.com/davnozdu/xreal-one-pro-russian) — выбрать чужой
   файл нельзя, — сверяет SHA256 с `SHA256SUMS.txt` того же релиза, затем проверяет контейнер:
   заголовок, CRC, `pilot/checksums.sha256` по каждому файлу, профиль сборки `one-pro-603`.
5. Только когда все проверки зелёные, по кнопке пишет прошивку: `4628` (64 байта), `4629` (куски по
   490 байт), `4630` (применение). Ждёт перезагрузку и подтверждает, что очки запустили новую версию,
   после чего **сам** проверяет root по SSH и переходит к установке программ — второй раз нажимать
   ничего не нужно.
6. **Установка программ** — через SSH внутри приложения: каталог `packages.tsv`, архивы из
   релизов их репозиториев с проверкой SHA256, передача на очки в `/usrdata/.xpkg/incoming` и
   `xreal-pkg install-file` — те же шаги, что делает `pc/xreal-install.sh`, только качает телефон.
   Вход подтверждается как root (`id -u` = 0); если пакеты попросили перезагрузку, приложение её делает.
7. **Терминал** — настоящий shell на очках (`shell` + PTY по USB-сети): `xreal-pkg status`, логи,
   любые команды. SSH-клиент вшит в APK, ставить на телефон ничего не нужно.
8. **Настройки SSH** — пароль root (по умолчанию `Xreal#Root26` из прошивки) можно заменить на свой,
   если вы сменили его на очках командой `passwd`; там же адрес и порт.

Любая непройденная проверка блокирует запись: кнопка «Прошить» не активируется, а при попытке
показать список причин.

## Сборка

Собирается только в GitHub Actions — локальный Android SDK не нужен:

```
Actions → android → Run workflow
```

APK лежит в артефакте `xreal-flasher-apk` (debug и release, подписаны одним постоянным ключом,
поэтому новая сборка ставится поверх предыдущей).

## Установка

```
adb install -r xreal-flasher-<sha>-debug.apk
```

Или скачать APK на телефон и открыть. Кабель — с передачей данных, очки должны быть включены.

## Как это устроено

| Файл | Что внутри |
|---|---|
| `src/org/xrealflash/Frames.kt` | кадры HID (512 байт + report id, CRC32), порт `xreal_usb_probe.py` |
| `src/org/xrealflash/Container.kt` | разбор и проверка BIN, порт `installer/package_format.py` |
| `src/org/xrealflash/ModelGate.kt` | правила «только One Pro», порт `identity()`/`validate_build()` |
| `src/org/xrealflash/FirmwareSource.kt` | релизы GitHub, SHA256SUMS, загрузка с проверкой на лету |
| `src/org/xrealflash/XrealHid.kt` | USB: разрешение, интерфейс, `UsbRequest`, запись прошивки |
| `src/org/xrealflash/Net.kt` | USB-сеть очков (`TRANSPORT_ETHERNET`) без root |
| `src/org/xrealflash/Ssh.kt` | JSch: вход по паролю, `exec`, передача файлов, shell с PTY |
| `src/org/xrealflash/Installer.kt` | установка программ: каталог, релизы, SHA256, `xreal-pkg` |
| `src/org/xrealflash/Packages.kt` | `packages.tsv`, порядок с зависимостями, загрузка с GitHub |
| `src/org/xrealflash/Settings.kt` | пароль/адрес/порт SSH в SharedPreferences |
| `src/org/xrealflash/TerminalActivity.kt` | терминал очков |
| `src/org/xrealflash/MainActivity.kt` | экран: проверка, скачивание, подтверждение, запись, установка |

Проверка логики (кадры, контейнер, модель) сверена с питоновским установщиком на реальном BIN:
совпадают sha256 контейнера, список 71 файла и CRC кадров.
