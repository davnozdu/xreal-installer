#!/bin/sh
# build-dist.sh VERSION OUTDIR - собирает ассеты релиза xreal-installer:
#   xreal-xpkg.tar.gz          пакет для очков: xreal-pkg + xcurl (curl с TLS) + CA + каталог
#   xreal-install.sh / .ps1    установщики (обновляются сами)
#   xreal-installer-VERSION.zip  всё для компьютера + документация
#   SHA256SUMS.txt
set -eu
VER=${1:?version}; OUT=${2:?outdir}
HERE=$(cd "$(dirname "$0")/.." && pwd)
CURL_VER=8.23.0-1
CURL_SHA=e20f26e5b87c1883608f286f86bdabf39d3b8556e8a8e75dfe205e14bd206199
CACHE=${XREAL_CACHE:-$HERE/.cache}
mkdir -p "$OUT" "$CACHE"; OUT=$(cd "$OUT" && pwd)   # absolute: the steps below cd elsewhere
sha() { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }

# static curl (aarch64, musl, OpenSSL inside) - pinned by hash
c=$CACHE/curl-$CURL_VER.tar.xz
[ -f "$c" ] || curl -fsSL -o "$c" "https://github.com/stunnel/static-curl/releases/download/$CURL_VER/curl-linux-aarch64-musl-$CURL_VER.tar.xz"
[ "$(sha "$c")" = "$CURL_SHA" ] || { echo "curl sha256 mismatch"; exit 1; }
# Mozilla CA bundle, checked against curl.se's published hash
curl -fsSL -o "$CACHE/cacert.pem" https://curl.se/ca/cacert.pem
want=$(curl -fsSL https://curl.se/ca/cacert.pem.sha256 | cut -d' ' -f1)
[ "$(sha "$CACHE/cacert.pem")" = "$want" ] || { echo "cacert sha256 mismatch"; exit 1; }

S=$(mktemp -d)
P=$S/pkg-root
mkdir -p "$P/pkg" "$P/opt/bin" "$P/opt/share/xpkg" "$P/bin"
echo xpkg > "$P/pkg/ID"; echo "$VER" > "$P/pkg/VERSION"
sed "s/@XPKG_VERSION@/$VER/" "$HERE/device/xreal-pkg" > "$P/opt/bin/xreal-pkg"
cp "$HERE/device/postinst-xpkg.sh" "$P/pkg/postinst.sh"
tar xJf "$c" -C "$S" curl
cp "$S/curl" "$P/opt/bin/xcurl"
cp "$HERE/packages.tsv" "$P/opt/share/xpkg/packages.tsv"
cp "$CACHE/cacert.pem" "$P/opt/share/xpkg/cacert.pem"
ln -s ../opt/bin/xreal-pkg "$P/bin/xreal-pkg"
chmod 755 "$P/opt/bin/xreal-pkg" "$P/opt/bin/xcurl"
( cd "$P" && tar czf "$OUT/xreal-xpkg.tar.gz" --owner=0 --group=0 pkg opt bin 2>/dev/null || tar czf "$OUT/xreal-xpkg.tar.gz" pkg opt bin )

sed "s/@INSTALLER_VERSION@/$VER/" "$HERE/pc/xreal-install.sh" > "$OUT/xreal-install.sh"
# the .ps1 keeps its UTF-8 BOM: Windows PowerShell 5.1 reads BOM-less files as ANSI
sed "s/@INSTALLER_VERSION@/$VER/" "$HERE/pc/xreal-install.ps1" > "$OUT/xreal-install.ps1"
chmod 755 "$OUT/xreal-install.sh"

Z=$S/xreal-installer-$VER
mkdir -p "$Z"
cp "$OUT/xreal-install.sh" "$OUT/xreal-install.ps1" "$HERE/pc/install-macos.command" "$HERE/pc/install-linux.sh" "$HERE/pc/install-windows.bat" "$Z/"
cp "$HERE/README.md" "$Z/README.md"; cp -R "$HERE/docs" "$Z/docs"
chmod 755 "$Z"/*.sh "$Z"/*.command
( cd "$S" && rm -f "$OUT/xreal-installer-$VER.zip" && zip -qr "$OUT/xreal-installer-$VER.zip" "xreal-installer-$VER" )
( cd "$OUT" && for f in xreal-xpkg.tar.gz xreal-install.sh xreal-install.ps1 "xreal-installer-$VER.zip"; do echo "$(sha "$f")  $f"; done > SHA256SUMS.txt )
rm -rf "$S"
cat "$OUT/SHA256SUMS.txt"
