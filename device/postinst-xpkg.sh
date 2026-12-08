#!/bin/sh
# postinst пакета xpkg: xreal-pkg уже на месте; убираем следы старых запусков.
rm -rf "$WORK/stage."* "$WORK/dl" 2>/dev/null
mkdir -p "$OPT/var/pkg"
exit 0
