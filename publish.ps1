# 生成三份清单：GitHub / Gitee / 自建服务器 8083
# 三个源的清单各自指向自己的下载地址，任一源挂了还能从另外两个拿包
param(
    [string]$Notes = "",
    [string]$Apk = "",
    [string]$Tag = "",
    [string]$GhOwner = "180lisilence",
    [string]$GhRepo = "hap-runner-HarmonyOS",
    [string]$GeOwner = "lcllllllliiiiiii",
    [string]$GeRepo = "hap-runner-HarmonyOS",
    [string]$ServerBase = "http://206.187.214.190:8083"
)

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$mfPath = Join-Path $root 'AndroidManifest.xml'
$dist = Join-Path $root 'dist'
$pub = Join-Path $root 'publish'

$mf = Get-Content $mfPath -Raw
$versionCode = [regex]::Match($mf, 'android:versionCode="(\d+)"').Groups[1].Value
$versionName = [regex]::Match($mf, 'android:versionName="([^"]+)"').Groups[1].Value
if (-not $versionCode -or -not $versionName) { throw 'AndroidManifest.xml 里没读到 versionCode/versionName' }

if (-not $Apk) {
    $Apk = Get-ChildItem $dist -Filter "HapRunner-$versionName-*.apk" |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName
}
if (-not $Apk -or -not (Test-Path $Apk)) { throw "找不到 $versionName 对应的 APK，先跑 build.ps1" }

if (-not $Tag) { $Tag = "v$versionName" }
$apkName = Split-Path $Apk -Leaf
$len = (Get-Item $Apk).Length
$sha = (Get-FileHash $Apk -Algorithm SHA256).Hash.ToLower()

function New-Manifest([string]$url) {
    [ordered]@{
        schemaVersion = 1
        versionCode   = [long]$versionCode
        versionName   = $versionName
        url           = $url
        size          = $len
        sha256        = $sha
        notes         = $Notes
        publishedAt   = (Get-Date).ToString('s') + '+08:00'
    } | ConvertTo-Json -Depth 4
}

New-Item -ItemType Directory -Force -Path $pub | Out-Null

$ghUrl = "https://github.com/$GhOwner/$GhRepo/releases/download/$Tag/$apkName"
$geUrl = "https://gitee.com/$GeOwner/$GeRepo/releases/download/$Tag/$apkName"
$svUrl = "$ServerBase/$apkName"

Set-Content -Path (Join-Path $root 'latest.json') -Value (New-Manifest $ghUrl) -Encoding UTF8
Set-Content -Path (Join-Path $root 'latest-gitee.json') -Value (New-Manifest $geUrl) -Encoding UTF8
Set-Content -Path (Join-Path $pub 'latest-server.json') -Value (New-Manifest $svUrl) -Encoding UTF8

Write-Host "[OK] 三份清单已生成"
Write-Host ("  code {0} / name {1} / {2:N0} bytes" -f $versionCode, $versionName, $len)
Write-Host ("  sha256 {0}" -f $sha)
Write-Host ("  latest.json        -> {0}" -f $ghUrl)
Write-Host ("  latest-gitee.json  -> {0}" -f $geUrl)
Write-Host ("  latest-server.json -> {0}" -f $svUrl)
