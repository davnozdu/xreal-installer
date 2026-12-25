#!/bin/sh
# e2e.sh - "new glasses" test: a container that looks like a freshly rooted One Pro
# (busybox ash + dropbear, root / Xreal#Root26, nothing installed) and a local mirror
# of the GitHub releases. The real installers (sh and PowerShell) install everything
# into it; then the on-glasses updater (xreal-pkg + xcurl) is exercised the way the
# portal uses it.
#
#   test/e2e.sh sh      run with pc/xreal-install.sh
#   test/e2e.sh pwsh    run with pc/xreal-install.ps1 (PowerShell 7 on Linux)
#
# Needs: docker, python3, curl, ssh, ssh-keygen (GitHub ubuntu-24.04-arm runner).
set -eu
FLAVOUR=${1:-sh}
HERE=$(cd "$(dirname "$0")/.." && pwd)
W=$(mktemp -d)
M=$W/mirror
PORT_HTTP=8765
PORT_SSH=2222
VER=v0.0.0-e2e
fail() { echo "E2E FAIL: $*"; docker logs glasses 2>&1 | tail -20; exit 1; }
ok() { echo "E2E ok: $*"; }
g() { docker exec glasses sh -c "$1"; }
sha() { sha256sum "$1" | cut -d' ' -f1; }

# 1. build the installer dist from this checkout, with a synthetic "demo" package in the catalog
cp -R "$HERE" "$W/src"
printf 'demo\tdemo/demo\t1\txpkg\tДемо\tтестовый пакет e2e\n' >> "$W/src/packages.tsv"
sh "$W/src/tools/build-dist.sh" "$VER" "$W/dist" >/dev/null
publish() {   # publish <owner/repo> <tag> <files...>
    r=$1; t=$2; shift 2
    d=$M/$r/releases/download/$t; mkdir -p "$d"
    for f in "$@"; do cp "$f" "$d/"; done
    ( cd "$d" && for f in *; do [ "$f" = SHA256SUMS.txt ] || echo "$(sha "$f")  $f"; done > SHA256SUMS.txt )
    echo "$t" > "$M/$r/LATEST"
}
publish davnozdu/xreal-installer "$VER" "$W/dist/xreal-xpkg.tar.gz" "$W/dist/xreal-install.sh" "$W/dist/xreal-install.ps1"

# demo package v1 / v2: conffile kept, stale file removed, normal file replaced
mkpkg() {   # mkpkg <ver> <out>
    p=$W/demo-$1; rm -rf "$p"; mkdir -p "$p/pkg" "$p/opt/demo" "$p/opt/var"
    echo demo > "$p/pkg/ID"; echo "$1" > "$p/pkg/VERSION"
    echo "opt/var/demo.conf" > "$p/pkg/conffiles"
    echo "a $1" > "$p/opt/demo/a.txt"; echo "conf $1" > "$p/opt/var/demo.conf"
    [ "$1" = v1 ] && echo old > "$p/opt/demo/old.txt"
    printf 'echo "postinst $VERSION old=$OLD_VERSION" > "$OPT/demo/postinst.log"\n' > "$p/pkg/postinst.sh"
    ( cd "$p" && tar czf "$2" pkg opt )
}
mkpkg v1 "$W/xreal-demo.tar.gz"; publish demo/demo v1 "$W/xreal-demo.tar.gz"

# real packages: mirror their latest public releases (those that exist)
grep -v '^#' "$HERE/packages.tsv" | grep -v '^[[:space:]]*$' | while IFS="	" read -r id repo def _; do
    [ "$id" = xpkg ] && continue
    u=$(curl -fsS -o /dev/null -w '%{redirect_url}' "https://github.com/$repo/releases/latest" || true)
    case "$u" in */releases/tag/*) t=${u##*/tag/} ;; *) echo "mirror: $id has no release yet"; continue ;; esac
    d=$W/real-$id; mkdir -p "$d"
    if curl -fsSL -o "$d/xreal-$id.tar.gz" "https://github.com/$repo/releases/download/$t/xreal-$id.tar.gz"; then
        publish "$repo" "$t" "$d/xreal-$id.tar.gz"; echo "mirror: $id $t"
    else
        echo "mirror: $id $t has no xreal-$id.tar.gz (old-style release) - skipped"
    fi
done
python3 "$HERE/test/mirror.py" "$M" $PORT_HTTP & MIRROR=$!
trap 'kill $MIRROR 2>/dev/null; docker rm -f glasses >/dev/null 2>&1; rm -rf "$W"' EXIT
GHURL=http://127.0.0.1:$PORT_HTTP

# 2. fresh glasses
docker build -t fake-glasses "$HERE/test/fake-glasses"
docker rm -f glasses >/dev/null 2>&1 || true
docker run -d --name glasses --network host fake-glasses >/dev/null
sleep 2

# the first login asks for the root password: answer it through SSH_ASKPASS
printf '#!/bin/sh\necho "Xreal#Root26"\n' > "$W/askpass"; chmod +x "$W/askpass"
export SSH_ASKPASS="$W/askpass" SSH_ASKPASS_REQUIRE=force DISPLAY=none
export XREAL_GITHUB=$GHURL HOME=$W/home; mkdir -p "$HOME"
run_installer() {
    if [ "$FLAVOUR" = pwsh ]; then
        pwsh -NoProfile -File "$W/dist/xreal-install.ps1" -Address 127.0.0.1 -Port $PORT_SSH -NoReboot -NoPause "$@"
    else
        sh "$W/dist/xreal-install.sh" --host 127.0.0.1 --port $PORT_SSH --no-reboot "$@"
    fi
}

# 3. first install onto the empty glasses
run_installer || fail "installer exited non-zero"
g 'test -x /usrdata/opt/bin/xreal-pkg && test -x /usrdata/opt/bin/xcurl' || fail "xpkg not installed"
g 'grep -q "Xreal\|xreal-installer" /etc/dropbear/authorized_keys' || fail "ssh key not installed"
g 'cat /usrdata/opt/var/pkg/demo.version' | grep -qx v1 || fail "demo v1 not recorded"
g 'cat /usrdata/opt/demo/postinst.log' | grep -q "postinst v1 old=" || fail "postinst not run"
g '/usrdata/opt/bin/xcurl --version' >/dev/null || fail "xcurl does not run on the glasses"
# every mirrored real package must be recorded with its version; the optional ones only when asked for
check_real() {   # check_real <0|1: optional ones too>
    for f in "$M"/*/*/LATEST; do
        r=${f%/LATEST}; r=${r#$M/}
        id=$(grep -v '^#' "$W/src/packages.tsv" | awk -F '\t' -v r="$r" '$2 == r { print $1; exit }')
        [ -n "$id" ] || continue
        def=$(awk -F '\t' -v id="$id" '$1 == id { print $3 }' "$W/src/packages.tsv")
        t=$(cat "$f"); v=$(g "cat /usrdata/opt/var/pkg/$id.version 2>/dev/null" || true)
        if [ "$def" = 1 ] || [ "$1" = 1 ]; then
            [ "$v" = "$t" ] || fail "$id: on glasses '$v', expected $t"
            ok "$id $t installed"
        else
            [ -z "$v" ] || fail "$id is optional but was installed without asking"
        fi
    done
}
check_real 0
if g 'test -f /usrdata/opt/var/pkg/launcher.version'; then
    g 'grep -q "/usrdata/run.sh" /usr/usrdata/run.sh' || fail "boot hook stub missing in /usr/usrdata/run.sh"
    g 'test -x /usrdata/run.sh && test -x /usrdata/opt/rc.unslung && test -x /usrdata/opt/bin/optctl' || fail "boot chain incomplete"
    g 'grep -q "^pilot_autostart=1" /usrdata/xreal_launcher.conf' || fail "fresh glasses must keep Pilot (no GDC tables)"
    g 'for f in /usrdata/run.sh /usrdata/opt/rc.unslung /usrdata/opt/init.d/S* /usrdata/opt/*.sh /usrdata/opt/bin/*.sh; do sh -n "$f" || exit 1; done' || fail "shell syntax on glasses"
    g 'test -f /usrdata/.xpkg/reboot-required' || fail "first install must ask for a reboot"
    ok "boot hook and launcher tree"
fi

# 4. second run: nothing to do
out=$(run_installer 2>&1) || fail "second run failed"
echo "$out" | grep -q "Всё актуально" || { echo "$out"; fail "second run reinstalled something"; }
ok "idempotent re-run"

# 4b. the optional programs: all at once, then an old one is updated without naming it again
if [ "$FLAVOUR" = pwsh ]; then run_installer -All || fail "-All"; else run_installer --all || fail "--all"; fi
check_real 1
if g 'test -f /usrdata/opt/var/pkg/boosteroid.version'; then
    g 'echo v0.0.1 > /usrdata/opt/var/pkg/boosteroid.version'
    run_installer || fail "update with optional packages"
    check_real 1
    ok "an installed optional package is updated by a plain run"
fi
# every program in the menu starts something that exists
g 'for f in /usrdata/opt/packages/*/app.conf; do x=$(sed -n "s/^exec=//p" $f); case "$x" in ""|@*) continue ;; esac; [ -x "$x" ] || { echo "$f: $x"; exit 1; }; done' || fail "app.conf points nowhere"
# too little room: refused before anything is touched
g 'mv /bin/df /bin/df.real; printf "#!/bin/sh\necho x; echo a 9 9 1 9 /usrdata\n" > /bin/df; chmod +x /bin/df'
if [ "$FLAVOUR" = pwsh ]; then run_installer -Force >"$W/full.txt" 2>&1 && fail "full disk accepted"; else run_installer --force >"$W/full.txt" 2>&1 && fail "full disk accepted"; fi
grep -q "мало места" "$W/full.txt" || { cat "$W/full.txt"; fail "no message about the full disk"; }
g 'mv -f /bin/df.real /bin/df'
ok "full disk refused"

# 4c. an old installer replaces itself with the released one and goes on with the same arguments
mkdir -p "$W/old"
for f in xreal-install.sh xreal-install.ps1; do sed "s/$VER/v0.0.0-old/" "$W/dist/$f" > "$W/old/$f"; done
if [ "$FLAVOUR" = pwsh ]; then
    pwsh -NoProfile -File "$W/old/xreal-install.ps1" -Address 127.0.0.1 -Port $PORT_SSH -NoReboot -NoPause -Only demo >"$W/self.txt" 2>&1 || { cat "$W/self.txt"; fail "self-update"; }
    cmp "$W/old/xreal-install.ps1" "$W/dist/xreal-install.ps1" || { cat "$W/self.txt"; fail "installer did not update itself"; }
else
    sh "$W/old/xreal-install.sh" --host 127.0.0.1 --port $PORT_SSH --no-reboot --only demo >"$W/self.txt" 2>&1 || { cat "$W/self.txt"; fail "self-update"; }
    cmp "$W/old/xreal-install.sh" "$W/dist/xreal-install.sh" || { cat "$W/self.txt"; fail "installer did not update itself"; }
fi
grep -q "установщик $VER" "$W/self.txt" || { cat "$W/self.txt"; fail "the new installer did not take over"; }
ok "installer updates itself"

# 5. user edits a config; demo v2 is released; the GLASSES update themselves (portal path)
g 'echo "my setting" > /usrdata/opt/var/demo.conf'
mkpkg v2 "$W/xreal-demo.tar.gz"; publish demo/demo v2 "$W/xreal-demo.tar.gz"
g "XPKG_GITHUB=$GHURL /usrdata/opt/bin/xreal-pkg status --tsv" | grep -q "^demo	" || fail "status --tsv"
g "XPKG_GITHUB=$GHURL /usrdata/opt/bin/xreal-pkg check --tsv" | grep -q "^demo	.*	v1	v2	update	" || fail "check did not see demo v2"
g "XPKG_GITHUB=$GHURL /usrdata/opt/bin/xreal-pkg update --bg" | grep -q started || fail "update --bg"
i=0; while ! g 'grep -q "^EXIT" /usrdata/opt/var/log/xpkg.log.run 2>/dev/null'; do i=$((i+1)); [ $i -lt 60 ] || fail "background update hung"; sleep 1; done
g 'tail -3 /usrdata/opt/var/log/xpkg.log.run'
g 'grep -q "^EXIT 0" /usrdata/opt/var/log/xpkg.log.run' || fail "background update failed"
g 'cat /usrdata/opt/var/pkg/demo.version' | grep -qx v2 || fail "demo not updated to v2"
g 'cat /usrdata/opt/demo/a.txt' | grep -qx "a v2" || fail "file not replaced"
g 'test ! -e /usrdata/opt/demo/old.txt' || fail "stale file not removed"
g 'cat /usrdata/opt/var/demo.conf' | grep -qx "my setting" || fail "user config overwritten"
g 'cat /usrdata/opt/demo/postinst.log' | grep -q "postinst v2 old=v1" || fail "postinst of update"
ok "on-glasses update (xcurl + TLS-less mirror), conffile kept, stale file removed"

# 6. a broken download must not touch the installed version
echo garbage > "$M/demo/demo/releases/download/v2/xreal-demo.tar.gz"
mkdir -p "$M/demo/demo/releases/download/v3"; cp "$M/demo/demo/releases/download/v2/"* "$M/demo/demo/releases/download/v3/"; echo v3 > "$M/demo/demo/LATEST"
g "XPKG_GITHUB=$GHURL /usrdata/opt/bin/xreal-pkg update demo" && fail "corrupt package accepted"
g 'cat /usrdata/opt/var/pkg/demo.version' | grep -qx v2 || fail "failed update changed the version"
ok "sha256 mismatch rejected"

# 7. remove
g '/usrdata/opt/bin/xreal-pkg remove demo' >/dev/null || fail "remove"
g 'test ! -e /usrdata/opt/demo/a.txt && test -f /usrdata/opt/var/demo.conf' || fail "remove: files/conf"
ok "remove keeps configs"
echo "E2E PASSED ($FLAVOUR)"
