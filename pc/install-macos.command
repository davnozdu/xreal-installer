#!/bin/sh
# Двойной щелчок в Finder: установка/обновление программ на очках XREAL One Pro.
cd "$(dirname "$0")" || exit 1
sh ./xreal-install.sh "$@"
echo; printf 'Нажмите Enter, чтобы закрыть окно '; read -r _
