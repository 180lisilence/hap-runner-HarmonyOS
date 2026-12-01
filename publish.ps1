# 生成本地发布目录：publish/ 里放 latest.json（APK 走 Gitee Release 附件，不塞进 git）
# 用法：pwsh -File publish.ps1 -Notes "本次更新说明"
param(
    [string]$Notes = "",
    [string]$Apk = "",
    [string]$Owner = "lcllllllliiiiiii",
    [string]$Repo = "hap-runner-HarmonyOS",
    [string]$Tag = "",
    [string]$BaseUrl = ""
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

$url = if ($BaseUrl) {
    "$BaseUrl/$apkName"
} else {
    "https://gitee.com/$Owner/$Repo/releases/download/$Tag/$apkName"
}

New-Item -ItemType Directory -Force -Path $pub | Out-Null
$manifest = [ordered]@{
    schemaVersion = 1
    versionCode   = [long]$versionCode
    versionName   = $versionName
    url           = $url
    size          = $len
    sha256        = $sha
    notes         = $Notes
    publishedAt   = (Get-Date).ToString('s') + '+08:00'
}
$json = $manifest | ConvertTo-Json -Depth 4
# 清单必须落在仓库根目录，运行器读的是 /raw/main/latest.json
$outFile = Join-Path $root 'latest.json'
Set-Content -Path $outFile -Value $json -Encoding UTF8

Write-Host "[OK] latest.json 已生成（仓库根）"
Write-Host ("  code   : {0}  name: {1}" -f $versionCode, $versionName)
Write-Host ("  apk    : {0} ({1:N0} bytes)" -f $apkName, $len)
Write-Host ("  sha256 : {0}" -f $sha)
Write-Host ("  url    : {0}" -f $url)
Write-Host ""
Write-Host "发布步骤："
Write-Host ("  1) Gitee 仓库 Releases 新建标签 {0}，把 {1} 作为附件上传" -f $Tag, $apkName)
Write-Host "  2) publish/latest.json 推到仓库根（main 分支）"
Write-Host ("  3) 手机端运行器会读：https://gitee.com/$Owner/$Repo/raw/main/latest.json")
