# Как устроено (для разработчиков)

## Части

| Где | Что |
|---|---|
| `pc/xreal-install.sh` | установщик для macOS и Linux (POSIX sh: curl, ssh, scp, tar) |
| `pc/xreal-install.ps1` | установщик для Windows (PowerShell 5.1+, встроенные OpenSSH и tar). Файл в UTF-8 **с BOM**, иначе PS 5.1 портит кириллицу |
| `pc/install-*.{command,sh,bat}` | ярлыки для двойного клика |
| `device/xreal-pkg` | менеджер пакетов на очках (busybox ash) |
| `packages.tsv` | каталог пакетов |
| `tools/build-dist.sh` | сборка релиза |
| `test/` | e2e-тест на «новых очках» в контейнере |

## Откуда что качается

Только из GitHub-релизов, без API и без токенов:

- последний релиз: редирект `https://github.com/<repo>/releases/latest` → `/releases/tag/<tag>`
  (лимитов API нет);
- файлы: `https://github.com/<repo>/releases/download/<tag>/<файл>`;
- проверка: `SHA256SUMS.txt` того же релиза; при несовпадении пакет не ставится.

Самообновление установщика: он сравнивает свою версию со свежим тегом этого репозитория, качает
`xreal-install.sh` или `.ps1` из релиза, сверяет SHA256 и перезапускает себя с теми же параметрами.

На очках TLS нет (busybox wget), поэтому пакет `xpkg` привозит статический `xcurl`
(stunnel/static-curl, aarch64 musl, SHA256 зафиксирован в `tools/build-dist.sh`) и `cacert.pem` с curl.se.

## Формат пакета

Архив `xreal-<id>.tar.gz`, корень архива = `/usrdata`:

```
pkg/ID            id пакета
pkg/VERSION       тег релиза (v1.2.3)
pkg/conffiles     пути настроек: кладутся, только если файла нет
pkg/postinst.sh   необязательно; env: XPKG_ROOT U OPT ID VERSION OLD_VERSION WORK
opt/...           файлы
```

Установка (`xreal-pkg install-file`):

1. распаковка во временный каталог `/usrdata/.xpkg/`;
2. проверяется место: пакет должен поместиться целиком, иначе ничего не меняется;
   каждый файл переносится рядом и переименовывается (`mv`): работающий бинарник не портится, место не занято дважды;
3. файлы прошлой версии, которых нет в новой, удаляются (кроме conffiles);
4. запускается `postinst.sh`;
5. записывается база `/usrdata/opt/var/pkg/<id>.{version,list,conffiles}`.

Пакету нужна перезагрузка: `touch "$XPKG_ROOT/usrdata/.xpkg/reboot-required"` в postinst.
Установщик и портал предложат перезагрузить очки.

## Как выпустить новую версию программы

1. В репозитории программы есть `xpkg/make.sh VERSION ... OUT.tar.gz` и workflow на тег `v*`.
2. `git tag v1.2.3 && git push origin v1.2.3`.
3. CI собирает программу, кладёт в релиз `xreal-<id>.tar.gz` и `SHA256SUMS.txt`.
4. Готово: `xreal-pkg check` на очках и установщик увидят новую версию сами.

Новый пакет: строка в `packages.tsv` (зависимости раньше зависящих) и релиз этого репозитория,
чтобы каталог попал в `xpkg`.

## Релиз установщика

`git tag v0.2.0 && git push origin v0.2.0`. Workflow `release.yml` прогоняет e2e, собирает `tools/build-dist.sh`
и публикует:

- `xreal-xpkg.tar.gz` — пакет `xpkg`;
- `xreal-install.sh`, `xreal-install.ps1` — для самообновления;
- `xreal-installer-<версия>.zip` — скрипты, README и docs для людей;
- `xreal-flasher-<версия>.apk` — приложение для телефона, версия берётся из тега;
- `SHA256SUMS.txt`.

Текст релиза берётся из `docs/RELEASE-NOTES.md`.

Приложения для телефона, которые обновляет «XREAL Прошивальщик», перечислены в `PhoneApps.kt` (и в `<queries>`
манифеста). Меньшую версию поверх большей оно не предлагает.

## Тесты (GitHub Actions, `test.yml`)

- **lint:** `sh -n` в dash, busybox и bash, shellcheck, разбор PowerShell;
- **e2e (sh / pwsh):** контейнер Alpine, похожий на свежие очки (busybox ash, dropbear, `root` / `Xreal#Root26`,
  штатный `/usr/usrdata/run.sh`), и локальное зеркало GitHub-релизов. Настоящий установщик ставит всё,
  потом проверяются: цепочка загрузки, `pilot_autostart=1`, синтаксис скриптов на очках, повторный запуск
  («Всё актуально»), обновление с очков (`xreal-pkg check/update --bg` через `xcurl`), сохранение настроек,
  удаление лишних файлов, отказ при неверном SHA256, удаление пакета;
- **windows:** разбор скрипта в Windows PowerShell 5.1, наличие ssh/scp/tar/ssh-keygen;
- **macos:** сборка релиза и `--download-only`;
- раз в сутки, чтобы ловить сломанные релизы программ.

Контейнер не настоящие очки: бинарники aarch64 в нём не запускаются, кроме `xcurl`. Проверяется
раскладка, скрипты и логика установки.
