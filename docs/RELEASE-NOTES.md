**Установщик программ для XREAL One Pro.** Скачайте `xreal-installer-*.zip`, распакуйте и запустите:

- **macOS:** `install-macos.command`
- **Linux:** `sh install-linux.sh`
- **Windows:** `install-windows.bat`

Нужна прошивка с root из релиза [root-shell-v1](https://github.com/davnozdu/xreal-one-pro-russian/releases/tag/root-shell-v1).
Логин `root`, пароль `Xreal#Root26`. Пошаговая инструкция: [README](https://github.com/davnozdu/xreal-installer#readme).

Ставит: лаунчер и систему, видеоплеер, FFmpeg 6.1, распознавание речи, файловый менеджер, Plex/YouTube Cloud/Torsher,
YouTube Local, IPTV, торренты и WEB-портал (настройки и обновления из браузера). Всё качается только из
GitHub-релизов и проверяется по SHA256. Установщик обновляет себя сам.

Docker-образы домашнего сервера (YouTube Cloud, xreal-bridge, облачный Android) не входят: их ставят
отдельно, ссылки в README.

Ссылки на все проекты (программы на очках, прошивка, телефон, сервер, сторонние библиотеки) собраны в
[README → «Все проекты»](https://github.com/davnozdu/xreal-installer#все-проекты). Подробности каждой программы
хранятся в её репозитории.
