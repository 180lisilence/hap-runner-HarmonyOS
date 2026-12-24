param(
  [Parameter(Mandatory=$true)][ValidateSet('haprunner','heimamusic')][string]$App,
  [Parameter(Mandatory=$true)][string]$No,
  [Parameter(Mandatory=$true)][string]$Pkg,
  [string]$Artifact,
  [switch]$NoClean,          # 跳过旧包清理
  [switch]$SkipBuild         # 用现成产物，只上传
)

# One-shot release: build -> rename to {No}_{Pkg}_{code}_{ver}.{apk|hap} -> push to inbox -> rebuild registry
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
# pwsh 解析：优先 PATH 上的 pwsh，其次当前 PSHOME，避免写死 sandbox 哈希目录。
$pw = (Get-Command pwsh -ErrorAction SilentlyContinue).Source
if (-not $pw) { $pw = Join-Path $PSHOME 'pwsh.exe' }
if (-not (Test-Path $pw)) { $pw = Join-Path $PSHOME 'powershell.exe' }
$py   = 'E:\tool\pythonpath\python.exe'
$out  = Join-Path $root 'out'

if (-not (Test-Path $out)) { New-Item -ItemType Directory -Path $out | Out-Null }

function Read-Version([string]$path, [string]$kind) {
  $t = [IO.File]::ReadAllText($path)
  if ($kind -eq 'apk') {
    $c = [regex]::Match($t, 'android:versionCode="(\d+)"').Groups[1].Value
    $v = [regex]::Match($t, 'android:versionName="([^"]+)"').Groups[1].Value
  } else {
    $c = [regex]::Match($t, '"versionCode"\s*:\s*(\d+)').Groups[1].Value
    $v = [regex]::Match($t, '"versionName"\s*:\s*"([^"]+)"').Groups[1].Value
  }
  if (-not $c -or -not $v) { throw "version not found in $path" }
  return @{ code = $c; ver = $v }
}

if ($App -eq 'haprunner') {
  $proj = $root
  $ext  = 'apk'
  $ver  = Read-Version (Join-Path $proj 'AndroidManifest.xml') 'apk'
  if (-not $Artifact) {
    if (-not $SkipBuild) {
      & $pw -NoProfile -File (Join-Path $proj 'build.ps1') -ArkuiXSdk 'E:\tool\DevEco StudioArk\26.0.0\arkui-x' -Minimal
    }
    $Artifact = (Get-ChildItem (Join-Path $proj 'dist') -Filter 'HapRunner-*-min.apk' |
                 Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
  }
} else {
  $proj = 'E:\new-address\qishui-music4\HeimaMusic-Complete'
  $ext  = 'hap'
  $ver  = Read-Version (Join-Path $proj 'AppScope\app.json5') 'hap'
  if (-not $Artifact) {
    if (-not $SkipBuild) { & $pw -NoProfile -File (Join-Path $proj 'tools\build.ps1') -Mode release }
    $Artifact = (Get-ChildItem (Join-Path $proj 'dist') -Filter '*.hap' |
                 Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
  }
}

if (-not (Test-Path $Artifact)) { throw "artifact not found: $Artifact" }

$name = '{0}_{1}_{2}_{3}.{4}' -f $No, $Pkg, $ver.code, $ver.ver, $ext
$copy = Join-Path $out $name
Copy-Item $Artifact $copy -Force
Write-Host ("artifact: {0} -> {1} ({2:N0} B)" -f (Split-Path $Artifact -Leaf), $name, (Get-Item $copy).Length)

$pyArgs = @((Join-Path $root 'scripts\upload_inbox.py'), $copy, '--no', $No, '--pkg', $Pkg,
          '--code', $ver.code, '--ver', $ver.ver)
if (-not $NoClean) { $pyArgs += '--clean' }
& $py @pyArgs
