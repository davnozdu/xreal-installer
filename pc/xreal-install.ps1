# xreal-install.ps1 - установщик и обновлятор программ для очков XREAL One Pro (Windows 10/11).
#
#   powershell -ExecutionPolicy Bypass -File xreal-install.ps1
#   ... -With tts           необязательные пакеты (через запятую)
#   ... -Only player,portal только эти (с зависимостями)
#   ... -Without torrent    всё, кроме этих
#   ... -All                вообще всё, вместе с бета-программами
#   ... -Status             что стоит на очках и что новее
#   ... -Address 169.254.2.1  другой адрес очков
#   ... -Reboot / -NoReboot -Force -NoSelfUpdate
#
# Всё скачивается только из релизов GitHub и сверяется с SHA256SUMS.txt.
# Нужны штатные компоненты Windows 10/11: OpenSSH-клиент (ssh, scp) и tar.

param(
    [Alias("Address")][string]$Host_ = "", [int]$Port = 22, [string]$Key = "",
    [string]$With = "", [string]$Only = "", [string]$Without = "",
    [switch]$All, [switch]$Status, [switch]$Reboot, [switch]$NoReboot, [switch]$Force, [switch]$NoSelfUpdate, [switch]$NoPause
)
$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$InstallerVersion = "@INSTALLER_VERSION@"
$InstallerRepo = "davnozdu/xreal-installer"
$GH = if ($env:XREAL_GITHUB) { $env:XREAL_GITHUB } else { "https://github.com" }
$OnWindows = ($env:OS -eq "Windows_NT")
$HomeDir = if ($env:USERPROFILE) { $env:USERPROFILE } else { $env:HOME }
if (-not $Key) { $Key = Join-Path (Join-Path $HomeDir ".ssh") "xreal_installer_rsa" }
$NullFile = if ($OnWindows) { "NUL" } else { "/dev/null" }
function Pause-End { if (-not $NoPause) { Read-Host "Enter - закрыть" | Out-Null } }
function Say($m) { Write-Host "==> $m" -ForegroundColor Cyan }
function Info($m) { Write-Host "    $m" }
function Die($m) { Write-Host "ОШИБКА: $m" -ForegroundColor Red; Pause-End; exit 1 }

foreach ($t in "ssh", "scp", "tar") { if (-not (Get-Command $t -ErrorAction SilentlyContinue)) { Die "нет $t. Включите 'Клиент OpenSSH' в Параметры -> Приложения -> Дополнительные компоненты" } }

$Tmp = Join-Path ([IO.Path]::GetTempPath()) ("xreal-install-" + [guid]::NewGuid().ToString("N").Substring(0, 8))
New-Item -ItemType Directory -Path $Tmp | Out-Null

function LatestTag($repo) {
    try {
        $req = [Net.HttpWebRequest]::Create("$GH/$repo/releases/latest")
        $req.AllowAutoRedirect = $false; $req.UserAgent = "xreal-installer"; $req.Timeout = 20000
        $resp = $req.GetResponse(); $loc = $resp.Headers["Location"]; $resp.Close()
        if ($loc -match "/releases/tag/(.+)$") { return $Matches[1] }
    } catch { }
    return $null
}
function Fetch($url, $dest) { Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $dest -UserAgent "xreal-installer" }
function SumOf($sums, $asset) {
    foreach ($l in Get-Content $sums) { $p = $l -split '\s+'; if ($p.Count -ge 2 -and ($p[1] -eq $asset -or $p[1] -eq "*$asset")) { return $p[0].ToLower() } }
    return $null
}
function Sha($f) { (Get-FileHash -Algorithm SHA256 $f).Hash.ToLower() }

# 1. самообновление
if (-not $NoSelfUpdate -and $InstallerVersion -notlike "@*") {
    $t = LatestTag $InstallerRepo
    if ($t -and $t -ne $InstallerVersion) {
        Say "Есть новый установщик $t (у вас $InstallerVersion) - обновляюсь"
        try {
            Fetch "$GH/$InstallerRepo/releases/download/$t/SHA256SUMS.txt" "$Tmp/self.sums"
            Fetch "$GH/$InstallerRepo/releases/download/$t/xreal-install.ps1" "$Tmp/self.ps1"
            if ((SumOf "$Tmp/self.sums" "xreal-install.ps1") -eq (Sha "$Tmp/self.ps1")) {
                Copy-Item "$Tmp/self.ps1" $PSCommandPath -Force
                $pass = @("-NoSelfUpdate"); foreach ($k in $PSBoundParameters.Keys) { $v = $PSBoundParameters[$k]; if ($v -is [switch]) { if ($v) { $pass += "-$k" } } else { $pass += "-$k"; $pass += "$v" } }
                & (Get-Process -Id $PID).Path -NoProfile -ExecutionPolicy Bypass -File $PSCommandPath @pass; exit $LASTEXITCODE
            } else { Info "проверка нового установщика не прошла - продолжаю этой версией" }
        } catch { Info "не удалось обновить установщик: $_" }
    }
}

# 2. каталог
Say "Каталог пакетов"
$XT = LatestTag $InstallerRepo; if (-not $XT) { Die "нет связи с GitHub" }
Fetch "$GH/$InstallerRepo/releases/download/$XT/SHA256SUMS.txt" "$Tmp/xpkg.sums"
Fetch "$GH/$InstallerRepo/releases/download/$XT/xreal-xpkg.tar.gz" "$Tmp/xreal-xpkg.tar.gz"
if ((SumOf "$Tmp/xpkg.sums" "xreal-xpkg.tar.gz") -ne (Sha "$Tmp/xreal-xpkg.tar.gz")) { Die "sha256 xreal-xpkg.tar.gz не совпал" }
New-Item -ItemType Directory "$Tmp/xpkg" | Out-Null
tar -xzf "$Tmp/xreal-xpkg.tar.gz" -C "$Tmp/xpkg"
$rows = @(Get-Content -Encoding UTF8 "$Tmp/xpkg/opt/share/xpkg/packages.tsv" | Where-Object { $_ -and -not $_.StartsWith("#") } | ForEach-Object {
    $c = $_ -split "`t"; [pscustomobject]@{ Id = $c[0]; Repo = $c[1]; Def = $c[2]; Deps = $c[3]; Name = $c[4]; Desc = $c[5] } })
$byId = @{}; foreach ($r in $rows) { $byId[$r.Id] = $r }
Info "установщик $InstallerVersion, каталог $XT, пакетов: $($rows.Count)"
function Split($s) { if ($s) { return @($s -split ',' | Where-Object { $_ }) } else { return @() } }
$want = New-Object System.Collections.Generic.List[string]
function Add($id) {
    if (-not $byId.ContainsKey($id)) { Die "нет такого пакета: $id" }
    if ($want.Contains($id)) { return }
    if ($byId[$id].Deps -ne "-") { foreach ($d in Split $byId[$id].Deps) { Add $d } }
    $want.Add($id)
}
foreach ($id in (Split "$Only,$With,$Without")) { if (-not $byId.ContainsKey($id)) { Die "нет такого пакета: $id" } }
# $have - что уже стоит на очках: необязательные программы оттуда тоже обновляем
function SelectPkgs($have) {
    $want.Clear()
    foreach ($r in $rows) {
        if ($Only) { if ((Split $Only) -notcontains $r.Id) { continue } }
        else {
            if (-not ($All -or $r.Def -eq "1" -or (Split $script:With) -contains $r.Id -or $have -contains $r.Id)) { continue }
            if ((Split $Without) -contains $r.Id) { continue }
        }
        Add $r.Id
    }
    Add "xpkg"
    return @($rows | Where-Object { $want.Contains($_.Id) } | ForEach-Object { $_.Id })
}

# 3. очки
$sshOpts = @("-o", "HostKeyAlgorithms=+ssh-rsa", "-o", "PubkeyAcceptedAlgorithms=+ssh-rsa", "-o", "StrictHostKeyChecking=no",
             "-o", "UserKnownHostsFile=$NullFile", "-o", "LogLevel=ERROR", "-o", "ConnectTimeout=8")
if (-not $Host_) {
    Say "Ищу очки по USB"
    foreach ($h in "169.254.1.1", "169.254.2.1") {
        $c = New-Object Net.Sockets.TcpClient
        try { $ar = $c.BeginConnect($h, $Port, $null, $null); if ($ar.AsyncWaitHandle.WaitOne(3000) -and $c.Connected) { $Host_ = $h } } catch { } finally { $c.Close() }
        if ($Host_) { break }
    }
    if (-not $Host_) { Die "очки не найдены (169.254.1.1 / 169.254.2.1). Кабель с данными, прошивка с root (см. README), подождите 30 с после включения" }
}
Info "очки: root@$Host_`:$Port"
if (-not (Test-Path $Key)) {
    New-Item -ItemType Directory -Force (Split-Path $Key) | Out-Null
    # Windows PowerShell 5 drops an empty argument, so the empty passphrase is passed as '""' there
    $emptyPass = if ($OnWindows -and $PSVersionTable.PSVersion.Major -lt 7) { '""' } else { "" }
    & ssh-keygen -q -t rsa -b 3072 -N $emptyPass -C xreal-installer -f $Key | Out-Null
    if (-not (Test-Path $Key)) { Die "не создать ключ $Key" }
}
function Run([string]$cmd) { & ssh @sshOpts -i $Key -p $Port "root@$Host_" $cmd; if ($LASTEXITCODE -ne 0) { throw "ssh: код $LASTEXITCODE" } }
& ssh @sshOpts -i $Key -p $Port -o BatchMode=yes -o PreferredAuthentications=publickey "root@$Host_" true 2>$null
if ($LASTEXITCODE -ne 0) {
    Say "Первый вход: введите пароль root очков (по умолчанию Xreal#Root26)"
    $pub = (Get-Content "$Key.pub" -Raw).Trim()
    & ssh @sshOpts -p $Port -o PreferredAuthentications=password,keyboard-interactive "root@$Host_" "umask 077; mkdir -p /etc/dropbear /root/.ssh; for f in /etc/dropbear/authorized_keys /root/.ssh/authorized_keys; do grep -qF '$pub' `$f 2>/dev/null || echo '$pub' >> `$f; done; sync"
    if ($LASTEXITCODE -ne 0) { Die "вход по паролю не удался" }
}

Say "Проверяю очки"
$probe = Run 'echo "uid=$(id -u)"; echo "free=$(df -m /usrdata | tail -1 | awk ''{print $4}'')"; echo "pilot=$(head -1 /usrdata/pilot/pilot_version.txt 2>/dev/null)"; echo "xpkg=$([ -x /usrdata/opt/bin/xreal-pkg ] && echo yes || echo no)"'
function PV($k) { foreach ($l in $probe) { if ($l -like "$k=*") { return $l.Substring($k.Length + 1) } } }
if ((PV "uid") -ne "0") { Die "нужен root на очках" }
Info "Pilot $(PV 'pilot'), свободно на /usrdata $(PV 'free') МБ"
$inst = @{}
if ((PV "xpkg") -eq "yes") {
    foreach ($l in (Run 'cd /usrdata/opt/var/pkg 2>/dev/null && for f in *.version; do [ -f "$f" ] && echo "${f%.version}=$(cat $f)"; done; true')) { $p = $l -split '=', 2; if ($p.Count -eq 2) { $inst[$p[0]] = $p[1] } }
}
if (-not $Status -and -not $Only -and -not $With -and -not $All -and -not $NoPause -and -not [Console]::IsInputRedirected) {
    # запуск двойным щелчком: предлагаем необязательные программы, которых ещё нет на очках
    $opt = @($rows | Where-Object { $_.Def -ne "1" -and -not $inst[$_.Id] -and (Split $Without) -notcontains $_.Id -and (LatestTag $_.Repo) })
    if ($opt.Count) {
        Say "Ещё можно поставить"
        foreach ($r in $opt) { Info ("{0,-12} {1} - {2}" -f $r.Id, $r.Name, $r.Desc) }
        $a = @((Read-Host "Впишите нужные через пробел, all - все, Enter - ничего") -split '[ ,]+' | Where-Object { $_ })
        $pick = @(foreach ($r in $opt) { if ($a -contains "all" -or $a -contains $r.Id) { $r.Id } })
        foreach ($x in $a) { if ($x -ne "all" -and $pick -notcontains $x) { Info "$x`: нет в списке - пропускаю" } }
        $With = $pick -join ","
    }
}
$order = if ($Status) { @($rows | ForEach-Object { $_.Id }) } else { SelectPkgs @($inst.Keys) }
$latest = [ordered]@{}
foreach ($id in $order) {
    if ($id -eq "xpkg") { $latest[$id] = $XT; continue }
    $t = LatestTag $byId[$id].Repo
    if ($t) { $latest[$id] = $t } else { Info "$id`: у $($byId[$id].Repo) ещё нет релиза - пропускаю" }
}
if ($Status) {
    foreach ($r in $rows) { "{0,-14} {1,-18} {2,-18}" -f $r.Id, $(if ($inst[$r.Id]) { $inst[$r.Id] } else { "-" }), $(if ($latest[$r.Id]) { $latest[$r.Id] } else { "-" }) }
    exit 0
}
$need = @($latest.Keys | Where-Object { $Force -or $inst[$_] -ne $latest[$_] })
foreach ($id in $latest.Keys) { if ($need -notcontains $id) { Info "$id $($latest[$id]) - уже стоит" } }
if ($need.Count -eq 0) { Say "Всё актуально, ставить нечего"; Pause-End; exit 0 }

Say "Скачиваю: $($need -join ' ')"
$skip = @(); $up = "$Tmp/up"; New-Item -ItemType Directory $up | Out-Null
Copy-Item "$Tmp/xreal-xpkg.tar.gz" $up; Copy-Item "$Tmp/xpkg/opt/bin/xreal-pkg" "$up/xreal-pkg"
foreach ($id in $need) {
    if ($id -eq "xpkg") { continue }
    $repo = $byId[$id].Repo; $t = $latest[$id]; $a = "xreal-$id.tar.gz"
    try { Fetch "$GH/$repo/releases/download/$t/SHA256SUMS.txt" "$up/$id.sums"; Fetch "$GH/$repo/releases/download/$t/$a" "$up/$a" }
    catch { Info "$id`: в релизе $repo $t нет $a - пропускаю"; Remove-Item -Force "$up/$a" -ErrorAction SilentlyContinue; $skip += $id; continue }
    if ((SumOf "$up/$id.sums" $a) -ne (Sha "$up/$a")) { Die "$id`: sha256 не совпал" }
    Info "$id $t - sha256 ок"
}
$need = @($need | Where-Object { $skip -notcontains $_ })

# Сколько места нужно: архивы плюс распакованные пакеты; место прежних версий освобождается по ходу
function UnpackedBytes($f) {
    $n = [long]0; $buf = New-Object byte[] 1048576
    $in = [IO.File]::OpenRead($f); $gz = New-Object IO.Compression.GZipStream($in, [IO.Compression.CompressionMode]::Decompress)
    try { while (($k = $gz.Read($buf, 0, $buf.Length)) -gt 0) { $n += $k } } finally { $gz.Close(); $in.Close() }
    return $n
}
$old = @{}
foreach ($l in (Run ('cd /usrdata && for i in ' + ($need -join ' ') + '; do [ -f opt/var/pkg/$i.list ] && echo $i=$(tr ''\n'' ''\0'' < opt/var/pkg/$i.list | xargs -0 ls -ln 2>/dev/null | awk ''{ s += $5 } END { print int(s / 1024) }''); done; true'))) { $p = $l -split '=', 2; if ($p.Count -eq 2) { $old[$p[0]] = [long]("0" + $p[1]) } }
$net = [long]0; $peak = [long]0
foreach ($id in $need) {
    $u = [long]((UnpackedBytes "$up/xreal-$id.tar.gz") / 1024) + 2048
    if ($net + $u -gt $peak) { $peak = $net + $u }
    $net += $u; if ($old[$id]) { $net -= $old[$id] }
}
$needMb = [int](((Get-ChildItem $up -File | Measure-Object Length -Sum).Sum / 1024 + $peak) / 1024) + 1
$freeMb = 0
if ([int]::TryParse((PV "free"), [ref]$freeMb) -and $needMb -ge $freeMb) {
    Die "мало места на очках: нужно $needMb МБ, свободно $freeMb МБ. Поставьте по частям (-Only player,portal) или без больших (-Without koreader,dictation)"
}
Info "нужно $needMb МБ, свободно $freeMb МБ"

Say "Передаю на очки"
$inc = "/usrdata/.xpkg/incoming"
Run "rm -rf $inc && mkdir -p $inc"
foreach ($f in Get-ChildItem $up -File) {
    & scp -O @sshOpts -i $Key -P $Port $f.FullName "root@$Host_`:$inc/" 2>$null
    if ($LASTEXITCODE -ne 0) { & scp @sshOpts -i $Key -P $Port $f.FullName "root@$Host_`:$inc/"; if ($LASTEXITCODE -ne 0) { Die "не передался $($f.Name)" } }
}
$argsList = ($need | ForEach-Object { "$inc/xreal-$_.tar.gz $(Sha "$up/xreal-$_.tar.gz")" }) -join " "
Say "Устанавливаю"
try { Run "sh $inc/xreal-pkg install-file $argsList; rc=`$?; rm -rf $inc; exit `$rc" } catch { Die "установка завершилась с ошибкой (журнал: /usrdata/opt/var/log/xpkg.log)" }
$rr = Run '[ -f /usrdata/.xpkg/reboot-required ] && echo yes || echo no'
Say "Готово."
if ($rr -eq "yes") {
    $do = $Reboot
    if (-not $Reboot -and -not $NoReboot) { $a = Read-Host "Нужна перезагрузка очков. Перезагрузить сейчас? [Y/n]"; $do = -not ($a -like "n*") }
    if ($do) {
        try { Run 'rm -f /usrdata/.xpkg/reboot-required; sync; if [ -x /usrdata/opt/xreboot.sh ]; then (setsid /usrdata/opt/xreboot.sh >/dev/null 2>&1 &); else (sleep 1; busybox reboot -f) >/dev/null 2>&1 & fi' } catch { }
        Info "очки перезагружаются (около минуты). Меню - 4 нажатия кнопки на дужке."
    } else { Info "перезагрузите очки сами: отключите и подключите кабель." }
}
Remove-Item -Recurse -Force $Tmp -ErrorAction SilentlyContinue
Pause-End
