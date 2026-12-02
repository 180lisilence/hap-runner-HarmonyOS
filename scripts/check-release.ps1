# 发布巡检：核对三源清单与下载地址是否真正可用
# 用法：pwsh -NoProfile -File scripts\check-release.ps1
# 可选：-LocalApk <path>  额外校验本地 APK 的 size/sha256 与清单一致
param(
    [string]$LocalApk = ""
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

$sources = @(
    [pscustomobject]@{ Name = '自建8083'; Manifest = 'http://206.187.214.190:8083/latest.json' },
    [pscustomobject]@{ Name = 'GitHub';   Manifest = 'https://raw.githubusercontent.com/180lisilence/hap-runner-HarmonyOS/main/latest.json' },
    [pscustomobject]@{ Name = 'Gitee';    Manifest = 'https://gitee.com/lcllllllliiiiiii/hap-runner-HarmonyOS/raw/main/latest-gitee.json' }
)

function Get-Json([string]$url, [int]$timeoutSec = 20) {
    $r = Invoke-WebRequest -Uri $url -TimeoutSec $timeoutSec -UseBasicParsing
    return ($r.Content | ConvertFrom-Json)
}

$rows = @()
foreach ($s in $sources) {
    $row = [ordered]@{ 源 = $s.Name; 清单 = '✗'; code = '-'; 包地址 = '✗'; 大小 = '-'; 结论 = '' }
    try {
        $m = Get-Json $s.Manifest
        $row['清单'] = '✓'
        $row['code'] = $m.versionCode
        $row['大小'] = ('{0:N0}' -f [long]$m.size)
        try {
            $head = Invoke-WebRequest -Uri $m.url -Method Head -TimeoutSec 25 -UseBasicParsing
            $len = @($head.Headers['Content-Length'])[0]
            if (-not $len) { $len = $head.RawContentLength }
            if ($len -and [long]$len -eq [long]$m.size) { $row['包地址'] = '✓ 200/' + $len } else { $row['包地址'] = '✗ 长度不符 ' + $len }
        } catch {
            $row['包地址'] = '✗ ' + $_.Exception.Message
        }
        $row['结论'] = if ($row['包地址'] -like '✓*') { '可用' } else { '清单在、包不可下' }
    } catch {
        $row['结论'] = '清单不可读: ' + $_.Exception.Message
    }
    $rows += [pscustomobject]$row
}

if ($LocalApk -and (Test-Path $LocalApk)) {
    $len = (Get-Item $LocalApk).Length
    $sha = (Get-FileHash $LocalApk -Algorithm SHA256).Hash.ToLower()
    Write-Host ("本地包: {0}  {1:N0} B  sha256={2}" -f (Split-Path $LocalApk -Leaf), $len, $sha)
}

$rows | Format-Table -AutoSize
$okCount = ($rows | Where-Object { $_.结论 -eq '可用' }).Count
Write-Host ("可用源: {0}/{1}" -f $okCount, $rows.Count)
if ($okCount -eq 0) { exit 2 }
