# XREAL One Pro: установщик программ

[![GitHub Sponsors](https://img.shields.io/badge/GitHub%20Sponsors-%D0%BE%D1%82%20%245-EA4AAA?labelColor=24292f&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/davnozdu) [![PayPal](https://img.shields.io/badge/PayPal-%D0%BF%D0%BE%D0%B4%D0%B4%D0%B5%D1%80%D0%B6%D0%B0%D1%82%D1%8C%20%D0%BF%D1%80%D0%BE%D0%B5%D0%BA%D1%82-00457C?labelColor=0070ba&logo=paypal&logoColor=white)](https://paypal.me/davnozdu) [![ЮMoney](https://davnozdu.github.io/support/badges/yoomoney.svg)](https://yoomoney.ru/to/41001241988579)

Ставит на очки **XREAL One Pro** все наши программы одной командой с компьютера (macOS, Linux или Windows)
и дальше обновляет их, с компьютера или прямо с очков через WEB-портал. Всё качается **только из
GitHub-релизов** этих репозиториев, каждый файл сверяется по SHA256.

Что ставится:

| Пакет | Что это |
|---|---|
| Лаунчер и система | меню по 4 нажатиям, сеть, часы, звук, частота CPU, AirMouse, авто-яркость и линзы, DP без Pilot |
| Видеоплеер | файлы, потоки с телефона, HLS, аппаратное декодирование |
| FFmpeg 6.1 | VP9/HEVC/Opus для плеера |
| Распознавание речи | офлайн-диктовка RU/EN/UK в экранной клавиатуре |
| Файлы | файловый менеджер, NFS/SMB, позиции просмотра |
| Plex, YouTube Cloud, Torsher | клиенты для домашнего сервера, экранная клавиатура |
| YouTube Local | YouTube прямо с очков, без сервера |
| IPTV | плейлист, телепрограмма, избранное |
| Торренты | magnet, поиск, просмотр во время загрузки |
| WEB-портал | файлы, терминал, **настройки очков и обновления** из браузера телефона или ПК |
| Озвучка текста (бета) | не ставится по умолчанию, только `--with tts` |
| Модули ядра | tun, cifs, zram: проверка ABI ядра перед загрузкой |
| **Steam Link (бета)** | игры с компьютера или приставки со Steam: 1080p60, звук, вход по PIN |
| **Boosteroid (бета)** | облачные игры; вход и геймпад через приложение на телефоне |
| **Telegram (бета)** | каналы и чаты, фото, видео в плеере очков |
| **KOReader (бета)** | книги и комиксы, автопрокрутка; нужно около 75 МБ места |
| **Retro Games (бета)** | старые приставки: Dendy, Sega, SNES, Game Boy и другие; игры кладёте сами |
| USB-туннель | видео, управление и интернет очков через телефон без раздачи; включается в настройках очков; телефонная часть — модуль cast_cancel (root) или XREAL Stream |

Бета-программы сами не ставятся: установщик предложит их списком. Те, что уже стоят, обновляются вместе со
всем остальным. KOReader и Retro Games на живых очках ещё не проверены.

Подробно о каждом пакете: [docs/PACKAGES.md](docs/PACKAGES.md). Кнопки во всех программах:
[docs/BUTTONS.md](docs/BUTTONS.md).

---

## Шаг 1. Прошивка с root-доступом (один раз)

На заводской прошивке войти в очки нельзя: пароль root неизвестен. Нужна русская прошивка
из релиза **[root-shell-v1](https://github.com/davnozdu/xreal-one-pro-russian/releases/tag/root-shell-v1)**,
она при загрузке включает вход `root` по USB.

1. Скачайте из релиза один BIN-файл для **One Pro**:
   - `XREAL-one-pro-Pilot2-RU-0.7.0-perf-c9052cf-UI90-HDR70.bin` — **рекомендуется** (кино, AI HDR);
   - `...-perf-c9052cf.bin` — без экспериментальных правок;
   - `...-perf-c9052cf-HDR60-UI.bin` — источник 60 Гц для AI HDR и «Чтения».
2. Прошейте его:
   - **Windows:** `XREAL-Russian-Updater-0.7.2.exe` из релиза
     [apps-0.7.2](https://github.com/Skiters/xreal-one-pro-russian/releases/tag/apps-0.7.2).
     Подключите очки кабелем **с передачей данных**, нажмите «Обновить список», выберите очки,
     затем «Выбрать BIN…» и «Установить выбранную прошивку». Не отключайте кабель до сообщения об успехе.
   - **macOS (Apple Silicon):** приложение из релиза
     [macos-app-0.7.1](https://github.com/davnozdu/xreal-one-pro-russian/releases/tag/macos-app-0.7.1)
     (первый запуск: правый клик → «Открыть») или `XREAL-Updater-Native-arm64.dmg` из
     [apps-0.7.2](https://github.com/Skiters/xreal-one-pro-russian/releases/tag/apps-0.7.2).
3. После перезагрузки очки доступны по кабелю как сеть `169.254.1.1`.

**Логин и пароль очков:** пользователь `root`, пароль `Xreal#Root26`.

Пароль общий для всех, кто ставил эту прошивку. Установщик спросит его один раз, положит на очки
свой SSH-ключ (`~/.ssh/xreal_installer_rsa`), и дальше пароль не нужен. Сменить его можно командой
`passwd` на очках.

Прошивки для **One** и **1S** лежат в релизе
[v0.7.0](https://github.com/Skiters/xreal-one-pro-russian/releases/tag/v0.7.0), но наши программы
проверялись только на **One Pro**.

## Прошивка прямо с телефона (Android, без root)

Тем, у кого нет компьютера: APK **XREAL Прошивальщик** (`xreal-flasher-<версия>.apk` в
[последнем релизе](https://github.com/davnozdu/xreal-installer/releases/latest)) ставит и обновляет программы на очках
с телефона по USB. Запись самой прошивки с телефона пока выключена: она не проверена на живых очках.

- компьютер и root на телефоне не нужны, только разрешение Android на доступ к USB;
- прошивку приложение скачивает **само** из последнего релиза
  [xreal-one-pro-russian](https://github.com/davnozdu/xreal-one-pro-russian) и сверяет SHA256 с
  `SHA256SUMS.txt` — подсунуть чужой BIN нельзя;
- перед записью проверяется модель: One Pro, SoC `15.1.03.603_20260914`, поддерживаемый Pilot и SKU
  `X1112010`/`X1112011`. Для One и 1S приложение откажется писать;
- программы ставятся из этого же приложения: кнопка «Поставить приложения» показывает список с галочками,
  «Обновить приложения» обновляет всё, что уже стоит, есть терминал очков;
- кнопка «Приложения на телефоне» ставит и обновляет само приложение, XREAL Stream и XREAL Boosteroid. Пароль по умолчанию `Xreal#Root26`, свой можно вписать в настройках.

Подробности: [android/README.md](android/README.md).

## Шаг 2. Установщик

Скачайте `xreal-installer-<версия>.zip` из
**[последнего релиза](https://github.com/davnozdu/xreal-installer/releases/latest)** и распакуйте.
Подключите очки кабелем с передачей данных, подождите 30 секунд после включения.

| Система | Что запустить | Что нужно |
|---|---|---|
| **macOS** | `install-macos.command`, двойной клик. Если macOS не даёт открыть: правый клик → «Открыть» | ничего, всё уже есть в системе |
| **Linux** | `sh install-linux.sh` в терминале | `ssh`, `curl`, `tar`: есть почти везде |
| **Windows 10/11** | `install-windows.bat`, двойной клик | ничего: OpenSSH и tar встроены в Windows |

Установщик:

1. сам обновляется до последней версии с GitHub;
2. находит очки (`169.254.1.1` или `169.254.2.1`);
3. при первом входе спрашивает пароль root (`Xreal#Root26`) и кладёт ключ;
4. скачивает только то, что изменилось, проверяет SHA256;
5. передаёт пакеты на очки и ставит их (ваши настройки не перезаписываются);
6. предлагает перезагрузить очки.

Первая установка занимает несколько минут: пакеты весят около 45 МБ, из них 36 МБ распознавание речи.

### Параметры

```
sh xreal-install.sh                    # поставить/обновить всё по умолчанию
sh xreal-install.sh --status           # что стоит на очках и что вышло
sh xreal-install.sh --only player      # только плеер (и то, без чего он не работает)
sh xreal-install.sh --with telegram,steamlink   # плюс необязательные пакеты
sh xreal-install.sh --all              # вообще всё, вместе с бета-программами
sh xreal-install.sh --without torrent  # всё, кроме торрентов
sh xreal-install.sh --force            # переставить, даже если версии совпадают
sh xreal-install.sh --download-only DIR  # только скачать и проверить архивы
```

В Windows те же параметры у `xreal-install.ps1`: `-Status`, `-Only player`, `-With telegram,steamlink`, `-All`, `-Without torrent`,
`-Force`, `-Reboot`, `-NoReboot`, `-Address 169.254.2.1`.

## Шаг 3. Пользоваться

- **Меню программ:** 4 быстрых нажатия центральной кнопки на дужке. Все кнопки: [docs/BUTTONS.md](docs/BUTTONS.md).
- **WEB-портал:** в меню очков откройте «WEB server», затем в браузере телефона или компьютера, подключённого
  к очкам, откройте `http://169.254.1.1:8080`. При первом входе задаётся пароль портала. Там есть файлы,
  терминал, вкладка **«Очки»** (все настройки) и вкладка **«Обновления»**. Подробно: [docs/PORTAL.md](docs/PORTAL.md).

## Обновления

- **С компьютера:** запустите установщик ещё раз. Он поставит только новое.
- **С очков:** WEB-портал → «Обновления» → «Проверить обновление пакетов» → «Обновить всё». Очкам нужен
  интернет: раздача с телефона по USB или общий доступ к интернету на компьютере.
- Вручную на очках: `xreal-pkg check`, `xreal-pkg update`, `xreal-pkg status`.

## Домашний сервер (Docker), по желанию

Очкам он не нужен, установщик его **не ставит**. Он нужен только для YouTube Cloud, Torsher и облачного
Android. Кто хочет, ставит на NAS или компьютер сам:

| Образ | Зачем | Где описан |
|---|---|---|
| `ghcr.io/davnozdu/xreal-youtube` | YouTube Cloud: вход по коду, рекомендации, перекодирование, порт 27200 | [xreal-youtube](https://github.com/davnozdu/xreal-youtube) |
| `ghcr.io/davnozdu/xreal-bridge` | мост к официальным Torsher и Plex, веб-админка `:27300/admin`, готовые конфиги для очков | [xreal-bridge](https://github.com/davnozdu/xreal-bridge) |
| `ghcr.io/davnozdu/xreal-cloud-android` | Android с Google Play в Docker с трансляцией на очки (нужны KVM и iGPU) | [xreal-cloud-android](https://github.com/davnozdu/xreal-cloud-android) |

В каждом репозитории лежит готовый `docker-compose.yml`. Адрес сервера потом вводится в портале,
вкладка «Очки», разделы YouTube Cloud и Torsher.

## Все проекты

У каждой программы свой репозиторий. **Все подробности хранятся там:** как устроена программа, настройки,
кнопки, сборка, известные ограничения, история изменений. Кому интересно, читайте README нужного проекта.

**Программы на очках** (ставит этот установщик):

| Проект | Что это |
|---|---|
| [xreal-installer](https://github.com/davnozdu/xreal-installer) | этот установщик и менеджер пакетов `xreal-pkg` |
| [xreal-launcher](https://github.com/davnozdu/xreal-launcher) | лаунчер, загрузка, сеть, звук, ALS, AirMouse, DP без Pilot |
| [xreal-one-pro-player](https://github.com/davnozdu/xreal-one-pro-player) | видеоплеер MiniPlay |
| [xreal-ffmpeg60](https://github.com/davnozdu/xreal-ffmpeg60) | FFmpeg 6.1 для плеера |
| [xreal-dictation](https://github.com/davnozdu/xreal-dictation) | офлайн-распознавание речи |
| [xreal-kbd](https://github.com/davnozdu/xreal-kbd) | общая экранная клавиатура (входит в программы, отдельно не ставится) |
| [xreal-filemanager](https://github.com/davnozdu/xreal-filemanager) | файловый менеджер |
| [xreal-plex](https://github.com/davnozdu/xreal-plex) | Plex, YouTube Cloud, Torsher |
| [xreal-youtube-lite](https://github.com/davnozdu/xreal-youtube-lite) | YouTube Local |
| [xreal-iptv](https://github.com/davnozdu/xreal-iptv) | IPTV |
| [xreal-torrent](https://github.com/davnozdu/xreal-torrent) | торренты |
| [xreal-portal](https://github.com/davnozdu/xreal-portal) | WEB-портал |
| [xreal-tts](https://github.com/davnozdu/xreal-tts) | озвучка текста (бета) |
| [xreal-kmods](https://github.com/davnozdu/xreal-kmods) | модули ядра |
| [xreal-xbulk](https://github.com/davnozdu/xreal-xbulk) | USB-туннель к телефону |
| [xreal-steamlink](https://github.com/davnozdu/xreal-steamlink) | Steam Link (бета) |
| [xreal-boosteroid](https://github.com/davnozdu/xreal-boosteroid) | Boosteroid (бета) и приложение для телефона |
| [oxigram](https://github.com/davnozdu/oxigram/tree/device) | Telegram (бета), ветка `device` |
| [xreal-koreader](https://github.com/davnozdu/xreal-koreader) | KOReader (бета) |
| [xreal-retro](https://github.com/davnozdu/xreal-retro) | старые приставки (бета) |
| [xreal-ilook](https://github.com/davnozdu/xreal-ilook) | видеопортал iLook (бета), нужна своя подписка |

**Прошивка:**
[xreal-one-pro-russian](https://github.com/davnozdu/xreal-one-pro-russian) (наш форк с root и ускорениями)
и исходный проект русификации [Skiters/xreal-one-pro-russian](https://github.com/Skiters/xreal-one-pro-russian).

**Телефон и компьютер** (ставятся отдельно, по желанию):

| Проект | Что это |
|---|---|
| [xreal-android-companion](https://github.com/davnozdu/xreal-android-companion) | XREAL Stream: видео и приложения с Android-телефона на очки |
| [cast-cancel](https://github.com/davnozdu/cast-cancel) | модуль Magisk/KernelSU: убирает диалог «внешний дисплей» и включает USB-модем |
| [streamtube](https://github.com/davnozdu/streamtube) | YouTube для Android-телефона с передачей видео на очки |
| [xreal-kodi](https://github.com/davnozdu/xreal-kodi) | дополнение Kodi: фильмы и ТВ из Kodi в плеер очков |

**Домашний сервер (Docker):** [xreal-youtube](https://github.com/davnozdu/xreal-youtube),
[xreal-bridge](https://github.com/davnozdu/xreal-bridge), [xreal-cloud-android](https://github.com/davnozdu/xreal-cloud-android)
(см. раздел выше).

**Чужие проекты внутри:** [tinyasr](https://github.com/dkaraush/tinyasr) (распознавание речи, GPL-3.0),
[Silero VAD](https://github.com/snakers4/silero-vad), [FFmpeg](https://ffmpeg.org),
[static-curl](https://github.com/stunnel/static-curl) (curl с TLS для очков),
[dufs](https://github.com/sigoden/dufs) (файловый сервер портала), [KOReader](https://github.com/koreader/koreader),
[Oxigram](https://github.com/davnozdu/oxigram) (клиент Telegram), [ihslib](https://github.com/davnozdu/ihslib) (протокол Steam Link),
ядра [libretro](https://www.libretro.com) (Retro Games).

## Если что-то не так

| Проблема | Что делать |
|---|---|
| «очки не найдены» | кабель должен передавать данные; подождите 30 с после включения; `ping 169.254.1.1`. Если очки на `169.254.2.1`, запустите с `--host 169.254.2.1` |
| «мало места на очках» | установщик считает место заранее и ничего не трогает: ставьте по частям (`--only`) или без больших (`--without koreader,dictation`) |
| пароль не подходит | на очках не та прошивка: прошейте BIN из шага 1 |
| «Permission denied (publickey)» после смены очков | удалите `~/.ssh/xreal_installer_rsa*` и запустите снова |
| нет картинки по DP после установки | новые очки работают со штатным Pilot (`pilot_autostart=1`). Режим «DP без Pilot» требует таблиц калибровки этих очков; без них лаунчер сам оставляет Pilot |
| что-то сломалось | перепрошейте BIN из шага 1 (программы в `/usrdata` останутся), или удалите пакет: `xreal-pkg remove <пакет>` |
| журнал | на очках: `/usrdata/opt/var/log/xpkg.log` |

## Для разработчиков

Формат пакетов, каталог, как выпустить новую версию программы, тесты: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

Лицензии: у каждого пакета своя, в его репозитории. Распознавание речи под GPL-3.0 (tinyasr).

## Поддержать проект

Проект делается в свободное время и бесплатно. Если он сэкономил вам время — можно отблагодарить:

[![GitHub Sponsors](https://img.shields.io/badge/GitHub%20Sponsors-%D0%BE%D1%82%20%245-EA4AAA?labelColor=24292f&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/davnozdu) [![PayPal](https://img.shields.io/badge/PayPal-%D0%BF%D0%BE%D0%B4%D0%B4%D0%B5%D1%80%D0%B6%D0%B0%D1%82%D1%8C%20%D0%BF%D1%80%D0%BE%D0%B5%D0%BA%D1%82-00457C?labelColor=0070ba&logo=paypal&logoColor=white)](https://paypal.me/davnozdu) [![ЮMoney](https://davnozdu.github.io/support/badges/yoomoney.svg)](https://yoomoney.ru/to/41001241988579)

Спонсорство по желанию: код и релизы остаются открытыми для всех.
