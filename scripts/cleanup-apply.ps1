# cleanup-apply.ps1 - 清理执行脚本（先移动到项目内暂存位，不直接抹除）。
# 默认【预览模式】：只列出将移动的文件、体积、目标暂存路径，不做任何改动。
# 加 -Execute 才真正移动到 cleanup-staging\<时间戳>\，并写 manifest.csv；
# 观察无误后，由人工再清空暂存目录（脚本不提供永久删除）。
#
# 档位：
#   Conservative  仅 A1-build 可重建产物（最保守）
#   Medium        A1-build + B1 历史完整版 + B3 测试二进制 + B4 备份；保留 B2 旧 min 回滚链
#   Full          A1 + 全部 B（含 B2 旧精简包与配套 idsig）
param(
  [string]$Root = (Split-Path -Parent $PSScriptRoot),
  [ValidateSet('Conservative','Medium','Full')]
  [string]$Tier = 'Conservative',
  [string]$Csv = '',
  [switch]$Execute
)
$ErrorActionPreference = 'Stop'
if (-not $Csv) { $Csv = Join-Path $Root 'build\cleanup-candidates.csv' }
if (-not (Test-Path $Csv)) { throw "清单不存在，先运行 cleanup-dryrun.ps1: $Csv" }

$tierMap = @{
  Conservative = @('A1-build')
  Medium       = @('A1-build','B1-full-apk','B1-full-idsig','B3-sample-hap','B3-bulk-zip','B3-couplet-shots','B4-backup')
  Full         = @('A1-build','B1-full-apk','B1-full-idsig','B2-old-min-apk','B2-old-min-idsig','B3-sample-hap','B3-bulk-zip','B3-couplet-shots','B4-backup')
}
$cats = $tierMap[$Tier]

$rows = Import-Csv -LiteralPath $Csv | Where-Object { $cats -contains $_.Category }
$totalMB = [math]::Round((($rows | Measure-Object MB -Sum).Sum), 2)

"档位: $Tier  候选: $($rows.Count) 个  $totalMB MB"
"模式: $(if ($Execute) { 'EXECUTE（移动到暂存位）' } else { '预览（不改动）' })"
$rows | Group-Object Category | Sort-Object Name | ForEach-Object {
  [PSCustomObject]@{ Category=$_.Name; Count=$_.Count; MB=[math]::Round((($_.Group|Measure-Object MB -Sum).Sum),2) }
} | Format-Table -AutoSize

if (-not $Execute) {
  "预览结束：未移动/删除任何文件。确认档位后加 -Execute 执行暂存移动。"
  return
}

$stamp    = Get-Date -Format 'yyyyMMdd-HHmmss'
$staging  = Join-Path $Root ("cleanup-staging\{0}" -f $stamp)
New-Item -ItemType Directory -Path $staging -Force | Out-Null

$manifest = New-Object System.Collections.ArrayList
$moved = 0
foreach ($r in $rows) {
  $src = Join-Path $Root $r.RelPath
  if (-not (Test-Path -LiteralPath $src)) { continue }
  $dst = Join-Path $staging $r.RelPath
  $dstDir = Split-Path $dst -Parent
  if (-not (Test-Path $dstDir)) { New-Item -ItemType Directory -Path $dstDir -Force | Out-Null }
  Move-Item -LiteralPath $src -Destination $dst -Force
  [void]$manifest.Add([PSCustomObject]@{ Category=$r.Category; RelPath=$r.RelPath; MB=$r.MB; Staged=$dst })
  $moved++
}
$manifest | Export-Csv -LiteralPath (Join-Path $staging 'manifest.csv') -NoTypeInformation -Encoding UTF8
"已移动 $moved 个文件到暂存位: $staging"
"清单: $(Join-Path $staging 'manifest.csv')"
"复核无误后，再人工清空该暂存目录；源码/配置/签名/当前与上一版本地产物均未触碰。"
