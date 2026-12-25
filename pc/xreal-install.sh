#!/bin/sh
# xreal-install.sh - установщик и обновлятор программ для очков XREAL One Pro (macOS / Linux).
#
#   ./xreal-install.sh                 поставить/обновить всё, что положено по умолчанию
#   ./xreal-install.sh --with tts      плюс необязательные пакеты (через запятую)
#   ./xreal-install.sh --all           вообще всё, вместе с бета-программами
#   ./xreal-install.sh --only player,portal     только эти (с зависимостями)
#   ./xreal-install.sh --without torrent        всё, кроме этих
#   ./xreal-install.sh --status        показать, что стоит на очках и что новее
#   ./xreal-install.sh --host 169.254.2.1 --port 22   другой адрес очков
#   ./xreal-install.sh --reboot | --no-reboot   перезагрузить очки в конце без вопроса / не перезагружать
#   ./xreal-install.sh --force         переставить пакеты, даже если версия та же
#   ./xreal-install.sh --no-self-update         не обновлять сам установщик
#   ./xreal-install.sh --download-only DIR      только скачать и проверить архивы в DIR
#
# Всё скачивается ТОЛЬКО из релизов GitHub (github.com/<владелец>/<репо>/releases) и
# сверяется с SHA256SUMS.txt того же релиза. Нужны только штатные sh, curl, tar, ssh, scp.

set -eu
INSTALLER_VERSION=@INSTALLER_VERSION@
INSTALLER_REPO=davnozdu/xreal-installer
GH=${XREAL_GITHUB:-https://github.com}
HOST=""
PORT=22
USER_=root
KEY=${XREAL_KEY:-$HOME/.ssh/xreal_installer_rsa}
WITH=""; ONLY=""; WITHOUT=""; ALL=0
MODE=install
REBOOT=ask
FORCE=0
SELF_UPDATE=1
DL_DIR=""
SSH_EXTRA=${XREAL_SSH_OPTS:-}
ORIG_ARGS="$*"

say()  { printf '\033[1m==>\033[0m %s\n' "$*"; }
info() { printf '    %s\n' "$*"; }
die()  { printf '\033[31mОШИБКА:\033[0m %s\n' "$*" >&2; exit 1; }

while [ $# -gt 0 ]; do
    case "$1" in
        --host|-h) HOST=$2; shift 2 ;;
        --port|-p) PORT=$2; shift 2 ;;
        --key|-k) KEY=$2; shift 2 ;;
        --with) WITH=$2; shift 2 ;;
        --only) ONLY=$2; shift 2 ;;
        --without) WITHOUT=$2; shift 2 ;;
        --all) ALL=1; shift ;;
        --status) MODE=status; shift ;;
        --reboot) REBOOT=yes; shift ;;
        --no-reboot) REBOOT=no; shift ;;
        --force) FORCE=1; shift ;;
        --no-self-update) SELF_UPDATE=0; shift ;;
        --download-only) MODE=download; DL_DIR=$2; shift 2 ;;
        --help) sed -n '2,19p' "$0"; exit 0 ;;
        *) die "неизвестный параметр $1 (см. --help)" ;;
    esac
done

command -v curl >/dev/null 2>&1 || die "нужен curl"
command -v ssh >/dev/null 2>&1 || die "нужен ssh"
sha256() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }

TMP=$(mktemp -d "${TMPDIR:-/tmp}/xreal-install.XXXXXX")
trap 'rm -rf "$TMP"' EXIT INT TERM

latest_tag() {   # latest_tag owner/repo
    u=$(curl -fsS --retry 2 --connect-timeout 20 --max-time 40 -o /dev/null -w '%{redirect_url}' "$GH/$1/releases/latest" 2>/dev/null) || return 1
    case "$u" in */releases/tag/*) echo "${u##*/releases/tag/}" ;; *) return 1 ;; esac
}
# --speed-*: вставшая передача обрывается и повторяется, а не висит вечно
fetch() { curl -fsSL --retry 3 --connect-timeout 20 --speed-limit 1024 --speed-time 30 -o "$2" "$1"; }
sum_of() {   # sum_of <sums-file> <asset>
    awk -v a="$2" '$2 == a || $2 == "*"a { print $1; exit }' "$1"
}

# ---- 1. самообновление -----------------------------------------------------
# сборка подставляет версию вместо каждого @...@ в файле, поэтому сравниваем только с началом "@"
case "$INSTALLER_VERSION" in @*) SELF_UPDATE=0 ;; esac
if [ "$SELF_UPDATE" = 1 ] && [ "$MODE" != download ]; then
    if t=$(latest_tag "$INSTALLER_REPO") && [ "$t" != "$INSTALLER_VERSION" ]; then
        say "Есть новый установщик $t (у вас $INSTALLER_VERSION) - обновляюсь"
        if fetch "$GH/$INSTALLER_REPO/releases/download/$t/SHA256SUMS.txt" "$TMP/self.sums" &&
           fetch "$GH/$INSTALLER_REPO/releases/download/$t/xreal-install.sh" "$TMP/self.sh" &&
           [ "$(sum_of "$TMP/self.sums" xreal-install.sh)" = "$(sha256 "$TMP/self.sh")" ]; then
            cp "$TMP/self.sh" "$0.new" && chmod +x "$0.new" && mv -f "$0.new" "$0"
            exec "$0" --no-self-update $ORIG_ARGS
        else
            info "не удалось скачать или проверить новый установщик - продолжаю этой версией"
        fi
    fi
fi

# ---- 2. каталог пакетов (из последнего релиза xpkg) -----------------------------
say "Каталог пакетов"
XT=$(latest_tag "$INSTALLER_REPO") || die "нет связи с GitHub или у $INSTALLER_REPO нет релизов"
fetch "$GH/$INSTALLER_REPO/releases/download/$XT/SHA256SUMS.txt" "$TMP/xpkg.sums" || die "нет SHA256SUMS.txt в $INSTALLER_REPO $XT"
fetch "$GH/$INSTALLER_REPO/releases/download/$XT/xreal-xpkg.tar.gz" "$TMP/xreal-xpkg.tar.gz" || die "нет xreal-xpkg.tar.gz в $XT"
[ "$(sum_of "$TMP/xpkg.sums" xreal-xpkg.tar.gz)" = "$(sha256 "$TMP/xreal-xpkg.tar.gz")" ] || die "sha256 xreal-xpkg.tar.gz не совпал"
mkdir -p "$TMP/xpkg" && tar xzf "$TMP/xreal-xpkg.tar.gz" -C "$TMP/xpkg"
CAT=$TMP/xpkg/opt/share/xpkg/packages.tsv
[ -f "$CAT" ] || die "в xreal-xpkg.tar.gz нет каталога"
rows() { grep -v '^#' "$CAT" | grep -v '^[[:space:]]*$'; }
col() { rows | awk -F '\t' -v id="$1" -v c="$2" '$1 == id { print $c; exit }'; }
info "установщик $INSTALLER_VERSION, каталог $XT, пакетов: $(rows | wc -l | tr -d ' ')"

inlist() { echo ",$2," | grep -q ",$1,"; }
# выбор пакетов с зависимостями
want=""
add() {
    inlist "$1" "$want" && return 0
    d=$(col "$1" 4); [ "$d" = "-" ] && d=""
    for x in $(echo "$d" | tr ',' ' '); do add "$x"; done
    want="$want,$1"
}
for id in $(echo "$ONLY,$WITH,$WITHOUT" | tr ',' ' '); do [ -n "$(col "$id" 1)" ] || die "нет такого пакета: $id"; done
select_pkgs() {   # select_pkgs <id,id,...>  - эти пакеты уже стоят на очках: их тоже обновляем
    want=""
    for id in $(rows | cut -f1); do
        if [ -n "$ONLY" ]; then inlist "$id" "$ONLY" || continue
        else
            { [ "$ALL" = 1 ] || [ "$(col "$id" 3)" = 1 ] || inlist "$id" "$WITH" || inlist "$id" "$1"; } || continue
            inlist "$id" "$WITHOUT" && continue
        fi
        add "$id"
    done
    add xpkg
    # порядок установки = порядок каталога
    ORDER=""; for id in $(rows | cut -f1); do if inlist "$id" "$want"; then ORDER="$ORDER $id"; fi; done
}

# ---- 3. скачивание и проверка ------------------------------------------------------
download_all() {   # download_all <dir> <ids...>
    d=$1; shift
    for id in "$@"; do   # все репозитории спрашиваем сразу
        [ "$id" = xpkg ] || latest_tag "$(col "$id" 2)" > "$TMP/tag.$id" &
    done
    wait
    for id in "$@"; do
        repo=$(col "$id" 2)
        if [ "$id" = xpkg ]; then [ "$d" = "$TMP" ] || cp "$TMP/xreal-xpkg.tar.gz" "$d/"; echo "xpkg	$XT" >> "$d/versions.tsv"; continue; fi
        t=$(cat "$TMP/tag.$id"); if [ -z "$t" ]; then info "$id: у $repo ещё нет релиза - пропускаю"; continue; fi
        echo "$id	$t" >> "$d/versions.tsv"
    done
}
fetch_pkg() {   # fetch_pkg <dir> <id> <tag>
    repo=$(col "$2" 2); a=xreal-$2.tar.gz
    [ "$2" = xpkg ] && return 0
    if ! fetch "$GH/$repo/releases/download/$3/SHA256SUMS.txt" "$1/$2.sums" 2>/dev/null ||
       ! fetch "$GH/$repo/releases/download/$3/$a" "$1/$a" 2>/dev/null; then
        info "$2: в релизе $repo $3 нет $a или SHA256SUMS.txt - пропускаю"; rm -f "$1/$a"; return 1
    fi
    w=$(sum_of "$1/$2.sums" "$a"); h=$(sha256 "$1/$a")
    [ -n "$w" ] && [ "$w" = "$h" ] || die "$2: sha256 не совпал (релиз $3)"
    info "$2 $3 - sha256 ок ($(du -h "$1/$a" | cut -f1 | tr -d ' '))"
}

if [ "$MODE" = download ]; then
    mkdir -p "$DL_DIR"; : > "$DL_DIR/versions.tsv"
    select_pkgs ""
    download_all "$DL_DIR" $ORDER
    while IFS="	" read -r id t; do fetch_pkg "$DL_DIR" "$id" "$t" || true; done < "$DL_DIR/versions.tsv"
    say "Готово: $DL_DIR"; exit 0
fi

# ---- 4. связь с очками -----------------------------------------------------------
SSH_OPTS="-o HostKeyAlgorithms=+ssh-rsa -o PubkeyAcceptedAlgorithms=+ssh-rsa -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o LogLevel=ERROR -o ConnectTimeout=8 $SSH_EXTRA"
if [ -z "$HOST" ]; then
    say "Ищу очки по USB"
    for h in 169.254.1.1 169.254.2.1; do
        if ssh $SSH_OPTS -o BatchMode=yes -o PreferredAuthentications=publickey -p "$PORT" "$USER_@$h" true 2>/dev/null ||
           ssh $SSH_OPTS -o BatchMode=yes -o PreferredAuthentications=none -p "$PORT" "$USER_@$h" true 2>&1 | grep -qi "permission denied\|authentication"; then
            HOST=$h; break
        fi
    done
    [ -n "$HOST" ] || die "очки не найдены на 169.254.1.1 / 169.254.2.1.
    Проверьте: кабель с передачей данных, на очках прошивка с root (см. README), подождать 30 с после включения."
fi
info "очки: $USER_@$HOST:$PORT"

if [ ! -f "$KEY" ]; then
    mkdir -p "$(dirname "$KEY")"
    ssh-keygen -q -t rsa -b 3072 -N "" -C xreal-installer -f "$KEY" || die "не создать ключ $KEY"
fi
SSH="ssh $SSH_OPTS -i $KEY -p $PORT"
if ! $SSH -o BatchMode=yes -o PreferredAuthentications=publickey "$USER_@$HOST" true 2>/dev/null; then
    say "Первый вход: введите пароль root очков (по умолчанию Xreal#Root26)"
    pub=$(cat "$KEY.pub")
    ssh $SSH_OPTS -p "$PORT" -o PreferredAuthentications=password,keyboard-interactive "$USER_@$HOST" \
        "umask 077; mkdir -p /etc/dropbear /root/.ssh; for f in /etc/dropbear/authorized_keys /root/.ssh/authorized_keys; do grep -qF '$pub' \$f 2>/dev/null || echo '$pub' >> \$f; done; sync" \
        || die "вход по паролю не удался"
    $SSH -o BatchMode=yes "$USER_@$HOST" true || die "ключ не принят очками"
    info "ключ установлен - дальше без пароля"
fi
run() { $SSH "$USER_@$HOST" "$@"; }

# ---- 5. проверка очков ---------------------------------------------------------
say "Проверяю очки"
probe=$(run 'echo "uid=$(id -u)"; echo "usrdata=$([ -d /usrdata ] && echo yes || echo no)";
  echo "free=$(df -m /usrdata 2>/dev/null | tail -1 | awk "{print \$4}")";
  echo "pilot=$(cat /usrdata/pilot/pilot_version.txt 2>/dev/null | head -1)";
  echo "hook=$([ -f /usr/usrdata/run.sh ] && echo yes || echo no)";
  echo "sha=$(command -v sha256sum >/dev/null && echo yes || echo no)";
  echo "xpkg=$([ -x /usrdata/opt/bin/xreal-pkg ] && echo yes || echo no)"') || die "команда на очках не выполнилась"
pv() { echo "$probe" | sed -n "s/^$1=//p"; }
[ "$(pv uid)" = 0 ] || die "нужен root на очках"
[ "$(pv usrdata)" = yes ] || die "на устройстве нет /usrdata - это не XREAL One/One Pro?"
[ "$(pv sha)" = yes ] || die "на очках нет sha256sum"
[ "$(pv hook)" = yes ] || info "ВНИМАНИЕ: нет /usr/usrdata/run.sh - автозапуск после перезагрузки может не заработать"
info "Pilot $(pv pilot), свободно на /usrdata $(pv free) МБ"

remote_versions() {
    if [ "$(pv xpkg)" = yes ]; then run 'cd /usrdata/opt/var/pkg 2>/dev/null && for f in *.version; do [ -f "$f" ] && printf "%s\t%s\n" "${f%.version}" "$(cat $f)"; done' || true; fi
}
INST=$(remote_versions)
iv() { echo "$INST" | awk -F '\t' -v id="$1" '$1 == id { print $2; exit }'; }

INST_IDS=$(echo "$INST" | cut -f1 | tr '\n' ',')
: > "$TMP/versions.tsv"
if [ "$MODE" = status ]; then
    download_all "$TMP" $(rows | cut -f1) >/dev/null
elif [ -z "$ONLY$WITH" ] && [ "$ALL" = 0 ] && [ -t 0 ]; then
    # запуск двойным щелчком: предлагаем необязательные программы, которых ещё нет на очках
    opt=""
    for id in $(rows | cut -f1); do
        [ "$(col "$id" 3)" = 1 ] || inlist "$id" "$INST_IDS" || inlist "$id" "$WITHOUT" || ! latest_tag "$(col "$id" 2)" >/dev/null || opt="$opt $id"
    done
    if [ -n "$opt" ]; then
        say "Ещё можно поставить"
        for id in $opt; do printf '    %-12s %s - %s\n' "$id" "$(col "$id" 5)" "$(col "$id" 6)"; done
        printf 'Впишите нужные через пробел, all - все, Enter - ничего: '; read -r a || a=""
        for id in $a; do
            if [ "$id" = all ]; then WITH=$(echo $opt | tr ' ' ',')
            elif inlist "$id" "$(echo $opt | tr ' ' ',')"; then WITH="$WITH,$id"
            else info "$id: нет в списке - пропускаю"; fi
        done
    fi
fi
if [ "$MODE" != status ]; then select_pkgs "$INST_IDS"; download_all "$TMP" $ORDER; fi

if [ "$MODE" = status ]; then
    printf '%-14s %-18s %-18s\n' ПАКЕТ "НА ОЧКАХ" ПОСЛЕДНИЙ
    for id in $(rows | cut -f1); do
        lv=$(awk -F '\t' -v id="$id" '$1 == id { print $2 }' "$TMP/versions.tsv")
        printf '%-14s %-18s %-18s\n' "$id" "$(iv "$id" | sed 's/^$/-/')" "${lv:--}"
    done
    exit 0
fi

# что реально надо ставить
NEED=""
while IFS="	" read -r id t; do
    if [ "$FORCE" = 0 ] && [ "$(iv "$id")" = "$t" ]; then info "$id $t - уже стоит"; continue; fi
    NEED="$NEED $id"
done < "$TMP/versions.tsv"
if [ -z "$NEED" ]; then say "Всё актуально, ставить нечего"; exit 0; fi

say "Скачиваю:$NEED"
mkdir -p "$TMP/up"
GOT=""
for id in $NEED; do
    t=$(awk -F '\t' -v id="$id" '$1 == id { print $2 }' "$TMP/versions.tsv")
    if [ "$id" = xpkg ] || fetch_pkg "$TMP/up" "$id" "$t"; then GOT="$GOT $id"; fi
done
NEED=$GOT
cp "$TMP/xreal-xpkg.tar.gz" "$TMP/up/"
cp "$TMP/xpkg/opt/bin/xreal-pkg" "$TMP/up/xreal-pkg"

# ---- 6. загрузка и установка ------------------------------------------------------
total=$(du -sk "$TMP/up" | cut -f1)
# Сколько места нужно: архивы плюс распакованные пакеты; место прежних версий освобождается
# по ходу установки, поэтому считаем самый тесный момент.
OLD=$(run "cd /usrdata && for i in $(echo $NEED); do [ -f opt/var/pkg/\$i.list ] && echo \$i \$(tr '\\n' '\\0' < opt/var/pkg/\$i.list | xargs -0 ls -ln 2>/dev/null | awk '{ s += \$5 } END { print int(s / 1024) }'); done; true") || OLD=""
net=0; peak=0
for id in $NEED; do
    u=$(( $(gzip -dc "$TMP/up/xreal-$id.tar.gz" | wc -c) / 1024 + 2048 ))
    o=$(echo "$OLD" | awk -v id="$id" '$1 == id { print $2 + 0; exit }')
    [ $((net + u)) -le $peak ] || peak=$((net + u))
    net=$((net + u - ${o:-0}))
done
needmb=$(( (total + peak) / 1024 + 1 ))
free=$(pv free); [ -z "$free" ] || [ "$needmb" -lt "$free" ] || die "мало места на очках: нужно $needmb МБ, свободно $free МБ.
    Поставьте программы по частям (--only player,portal) или без больших (--without koreader,dictation)."
info "нужно $needmb МБ, свободно ${free:-?} МБ"
say "Передаю на очки ($((total / 1024)) МБ)"
INC=/usrdata/.xpkg/incoming
( cd "$TMP/up" && tar cf - . ) | run "rm -rf $INC && mkdir -p $INC && tar xf - -C $INC && sync" || die "передача не удалась"
args=""
for id in $NEED; do
    h=$(sha256 "$TMP/up/xreal-$id.tar.gz"); args="$args $INC/xreal-$id.tar.gz $h"
done
say "Устанавливаю"
run "sh $INC/xreal-pkg install-file $args; rc=\$?; rm -rf $INC; exit \$rc" || die "установка завершилась с ошибкой (журнал: /usrdata/opt/var/log/xpkg.log)"

need_reboot=$(run '[ -f /usrdata/.xpkg/reboot-required ] && echo yes || echo no')
say "Готово."
if [ "$need_reboot" = yes ]; then
    ans=$REBOOT
    if [ "$ans" = ask ]; then printf 'Нужна перезагрузка очков. Перезагрузить сейчас? [Y/n] '; read -r a || a=y; case "$a" in n*|N*) ans=no ;; *) ans=yes ;; esac; fi
    if [ "$ans" = yes ]; then
        run 'rm -f /usrdata/.xpkg/reboot-required; sync; if [ -x /usrdata/opt/xreboot.sh ]; then (setsid /usrdata/opt/xreboot.sh >/dev/null 2>&1 &); else (sleep 1; busybox reboot -f) >/dev/null 2>&1 & fi' || true
        info "очки перезагружаются (около минуты). Меню - 4 нажатия кнопки на дужке."
    else
        info "перезагрузите очки сами: отключите и подключите кабель."
    fi
fi
