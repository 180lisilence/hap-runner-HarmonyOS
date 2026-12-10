# cleanup-dryrun.ps1 - 只读扫描工程可清理候选，生成清单 CSV。
# 不移动、不删除任何文件；正式清理见 cleanup-apply.ps1（需先复核本清单）。
# 分级：
#   A1-build        可重建构建中间产物（build.ps1 下次出包自动再生成）
#   B1-full-*       历史完整版 APK / 配套 idsig（远端已归档，本地冗余）
#   B2-old-min-*    旧版精简包（排除当前 1.3.11、上一版 1.3.10）/ 配套 idsig
#   B3-sample-hap   analysis/samples 下测试样本 .hap（说明文档 csv/md/txt 保留）
#   B3-bulk-zip     analysis 下样本压缩归档（已解压到 samples）
#   B3-couplet-shots 专题临时截图（host-couplet/runner-couplet）；通用 home/settings/about 截图保留
#   B4-backup       本地源码备份目录
param(
  [string]$Root = (Split-Path -Parent $PSScriptRoot),
  [string]$OutCsv = ''
)
$ErrorActionPreference = 'Stop'
if (-not $OutCsv) { $OutCsv = Join-Path $Root 'build\cleanup-candidates.csv' }

$cands = New-Object System.Collections.ArrayList

function Add-Candidate([string]$Category, [System.IO.FileInfo]$File) {
  [void]$cands.Add([PSCustomObject]@{
    Category  = $Category
    RelPath   = $File.FullName.Substring($Root.Length + 1)
    MB        = [math]::Round($File.Length / 1MB, 2)
    LastWrite = $File.LastWriteTime.ToString('yyyy-MM-dd HH:mm')
  })
}

# A1 build 全量
$build = Join-Path $Root 'build'
if (Test-Path $build) {
  Get-ChildItem -LiteralPath $build -Recurse -File -Force | ForEach-Object { Add-Candidate 'A1-build' $_ }
}

# dist 分组（保留 1.3.10 / 1.3.11）
$dist = Join-Path $Root 'dist'
if (Test-Path $dist) {
  Get-ChildItem -LiteralPath $dist -File -Force | ForEach-Object {
    $n = $_.Name
    if ($n -match '1\.3\.10|1\.3\.11') { return }
    $isMinApk  = $n.EndsWith('-min.apk')
    $isMinSig  = $n.EndsWith('-min.apk.idsig')
    $isFullApk = $n.EndsWith('.apk') -and -not $isMinApk
    $isFullSig = $n.EndsWith('.apk.idsig') -and -not $isMinSig
    if ($isFullApk)      { Add-Candidate 'B1-full-apk'    $_ }
    elseif ($isFullSig)  { Add-Candidate 'B1-full-idsig'  $_ }
    elseif ($isMinApk)   { Add-Candidate 'B2-old-min-apk' $_ }
    elseif ($isMinSig)   { Add-Candidate 'B2-old-min-idsig' $_ }
  }
}

# B3 analysis 测试二进制
$samples = Join-Path $Root 'analysis\samples'
if (Test-Path $samples) {
  Get-ChildItem -LiteralPath $samples -Recurse -File -Force -Filter *.hap |
    ForEach-Object { Add-Candidate 'B3-sample-hap' $_ }
}
$analysis = Join-Path $Root 'analysis'
Get-ChildItem -LiteralPath $analysis -File -Force -Filter *.zip |
  ForEach-Object { Add-Candidate 'B3-bulk-zip' $_ }
$shots = Join-Path $Root 'analysis\ui-shots'
if (Test-Path $shots) {
  Get-ChildItem -LiteralPath $shots -File -Force |
    Where-Object { $_.Name -match '^(host-couplet|runner-couplet)' } |
    ForEach-Object { Add-Candidate 'B3-couplet-shots' $_ }
}

# B4 backup 全量
$backup = Join-Path $Root 'backup'
if (Test-Path $backup) {
  Get-ChildItem -LiteralPath $backup -Recurse -File -Force |
    ForEach-Object { Add-Candidate 'B4-backup' $_ }
}

# 分组汇总
$cands | Group-Object Category | Sort-Object Name | ForEach-Object {
  [PSCustomObject]@{
    Category = $_.Name
    Count    = $_.Count
    MB       = [math]::Round((($_.Group | Measure-Object MB -Sum).Sum), 2)
  }
} | Format-Table -AutoSize

function Sum-MB([string[]]$cats) {
  [math]::Round((($cands | Where-Object { $cats -contains $_.Category } | Measure-Object MB -Sum).Sum), 2)
}

$保守   = Sum-MB @('A1-build')
$中等   = Sum-MB @('A1-build','B1-full-apk','B1-full-idsig','B3-sample-hap','B3-bulk-zip','B3-couplet-shots','B4-backup')
$彻底   = Sum-MB @($cands.Category | Select-Object -Unique)

"候选合计: $($cands.Count) 个  {0} MB" -f [math]::Round((($cands | Measure-Object MB -Sum).Sum), 2)
"预计释放 - 保守(仅 A1 可重建):        $保守 MB"
"预计释放 - 中等(A1+B1+B3+B4，留旧 min 回滚链): $中等 MB"
"预计释放 - 彻底(A1+全部 B):          $彻底 MB"

# 写明细 CSV（报告产物，不影响工程）
$csvDir = Split-Path $OutCsv -Parent
if (-not (Test-Path $csvDir)) { New-Item -ItemType Directory -Path $csvDir -Force | Out-Null }
$cands | Export-Csv -LiteralPath $OutCsv -NoTypeInformation -Encoding UTF8
"清单已写入: $OutCsv"
