# Пакеты

Каталог: [packages.tsv](../packages.tsv). Колонки: id, репозиторий, ставить по умолчанию, зависимости,
название, описание. Установщик и `xreal-pkg` берут каталог из последнего релиза этого репозитория.

| id | Репозиторий | По умолчанию | Зависит от | Что ставится на очки |
|---|---|---|---|---|
| `xpkg` | [xreal-installer](https://github.com/davnozdu/xreal-installer) | да | – | `opt/bin/xreal-pkg` (менеджер пакетов), `opt/bin/xcurl` (статический curl с TLS: у прошивки TLS нет), корневые сертификаты, каталог |
| `launcher` | [xreal-launcher](https://github.com/davnozdu/xreal-launcher) | да | xpkg | цепочка загрузки (`/usrdata/run.sh` → `opt/rc.unslung` → `opt/init.d/S*`), лаунчер, сеть/часы/звук/частота CPU, AirMouse, авто-яркость (ALS), DP-хост без Pilot (`dpgdc`, `phost`), USB-клавиатура, `nano`/`mc` |
| `ffmpeg60` | [xreal-ffmpeg60](https://github.com/davnozdu/xreal-ffmpeg60) | да | – | `opt/ffmpeg60/lib`: FFmpeg 6.1 с VP9/HEVC/Opus и NEON |
| `player` | [xreal-one-pro-player](https://github.com/davnozdu/xreal-one-pro-player) | да | launcher, ffmpeg60 | `opt/packages/player`: MiniPlay |
| `dictation` | [xreal-dictation](https://github.com/davnozdu/xreal-dictation) | да | launcher | `opt/bin/xrealdict` + `opt/var/asr/` (модель tinyasr en-ru-uk 38 МБ, Silero VAD, пунктуация) |
| `filemanager` | [xreal-filemanager](https://github.com/davnozdu/xreal-filemanager) | да | player | `opt/packages/filemanager`, NFS/SMB, пульт `xreal_rc_glass` |
| `plex` | [xreal-plex](https://github.com/davnozdu/xreal-plex) | да | player | `opt/packages/plex` (клиент Plex), пункты YouTube Cloud и Torsher |
| `youtube-local` | [xreal-youtube-lite](https://github.com/davnozdu/xreal-youtube-lite) | да | plex | `opt/packages/youtube-local`: YouTube без сервера |
| `iptv` | [xreal-iptv](https://github.com/davnozdu/xreal-iptv) | да | plex | `/usrdata/iptv`, `opt/packages/iptv` |
| `torrent` | [xreal-torrent](https://github.com/davnozdu/xreal-torrent) | да | player | `/usrdata/xtorr`, `opt/packages/torrent` |
| `portal` | [xreal-portal](https://github.com/davnozdu/xreal-portal) | да | launcher | `opt/bin/xreal-portal`, `dufs`, `files.sh`, страница портала |
| `tts` | [xreal-tts](https://github.com/davnozdu/xreal-tts) | нет | launcher | озвучка текста Silero (бета) |
| `steamlink` | [xreal-steamlink](https://github.com/davnozdu/xreal-steamlink) | нет | player | `opt/bin/xreal-steamlink`, `opt/packages/steamlink`. HEVC включается сам, если плеер его умеет, иначе H.264 |
| `boosteroid` | [xreal-boosteroid](https://github.com/davnozdu/xreal-boosteroid) | нет | player | `opt/bin/xreal-boosteroid`, `opt/packages/boosteroid`; на телефон нужен `xreal-boosteroid-phone.apk` |
| `telegram` | [oxigram](https://github.com/davnozdu/oxigram) | нет | player | `opt/packages/telegram`; аккаунт хранится в `home/` и при обновлении не трогается |
| `koreader` | [xreal-koreader](https://github.com/davnozdu/xreal-koreader) | нет | launcher | `opt/packages/koreader`, около 75 МБ; книги в `/media_data/books` |
| `retro` | [xreal-retro](https://github.com/davnozdu/xreal-retro) | нет | launcher | `opt/packages/retro`; игры в `/media_data/roms`. Геймпад с телефона требует XREAL Stream 0.7 |
| `ilook` | [xreal-ilook](https://github.com/davnozdu/xreal-ilook) | нет | player | `/usrdata/ilook`, `opt/packages/ilook`; ссылка на портал в `/media_data/ilook.txt`, обновления её не трогают |

Если у репозитория ещё нет релиза с архивом `xreal-<id>.tar.gz`, установщик пишет об этом и пропускает
пакет, остальные ставятся.

Необязательный пакет ставится по просьбе (`--with`, `--all`, список в установщике, галочка в приложении для
телефона). Дальше он обновляется вместе со всеми, называть его снова не нужно.

## Настройки, которые обновления не трогают

Пакет перечисляет такие файлы в `pkg/conffiles`. Они кладутся, только если их ещё нет:

| Файл | Пакет |
|---|---|
| `/usrdata/xreal_launcher.conf` | launcher |
| `/usrdata/opt/cpufreq.conf`, `opt/var/airmouse.conf`, `opt/var/portal/cards.tsv` | launcher |
| `/usrdata/opt/var/dictation.conf` | dictation |
| `/usrdata/opt/var/nfs.conf` | filemanager |
| `/usrdata/opt/var/youtube.conf`, `opt/var/torsher.conf` | plex |
| `/usrdata/opt/var/iptv.conf` | iptv |
| `/usrdata/opt/packages/steamlink/app.conf` | steamlink |
| `/usrdata/opt/var/actions.tsv`, `opt/var/files.conf` | portal |

## Новые очки

На только что прошитых очках установщик ставит всё с нуля: цепочку загрузки (дописывает одну строку в
`/usr/usrdata/run.sh`, копия оригинала сохраняется в `/usrdata/opt/var/vendor-run.sh.orig`), программы
и настройки по умолчанию. **Pilot остаётся включённым** (`pilot_autostart=1`): режиму «DP без Pilot» нужны
таблицы калибровки GDC конкретных очков (`/usrdata/opt/var/gdc/*.bin`). Пока их нет, лаунчер сам
держит штатный Pilot, даже если в настройках выбрано иное.
