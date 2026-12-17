# run-matrix: 兼容矩阵离线复跑（解析 → 判定 → 解包审计）
# 读 tools/compat-matrix.json 的样本清单，逐个走 tools/hapcheck.ps1 离线预言机，
# 写出 tools/compat-matrix-result.json，并与上一次结果 diff（判定码回退/样本缺失/新增）。
# 本脚本不接触真机/模拟器；crash 字段由真机回填，离线不写。
#
# 用法:
#   pwsh -File scripts/run-matrix.ps1
#   pwsh -File scripts/run-matrix.ps1 -Matrix tools/compat-matrix.json -Out tools/compat-matrix-result.json
param(
    [string]$Matrix = "tools/compat-matrix.json",
    [string]$Out = "tools/compat-matrix-result.json",
    [string]$Prev = "tools/compat-matrix-result.prev.json"
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$matrixPath = if ([System.IO.Path]::IsPathRooted($Matrix)) { $Matrix } else { Join-Path $root $Matrix }
$outPath    = if ([System.IO.Path]::IsPathRooted($Out))    { $Out }    else { Join-Path $root $Out }
$prevPath   = if ([System.IO.Path]::IsPathRooted($Prev))   { $Prev }   else { Join-Path $root $Prev }
$hapcheck   = Join-Path $root 'tools/hapcheck.ps1'

if (-not (Test-Path -LiteralPath $matrixPath)) { throw "矩阵清单不存在: $matrixPath" }
if (-not (Test-Path -LiteralPath $hapcheck))   { throw "离线预言机不存在: $hapcheck" }

$cfg = Get-Content -LiteralPath $matrixPath -Raw -Encoding UTF8 | ConvertFrom-Json
$samples = @($cfg.samples)
$results = New-Object System.Collections.Generic.List[object]

foreach ($s in $samples) {
    $abs = if ([System.IO.Path]::IsPathRooted($s.path)) { $s.path } else { Join-Path $root ($s.path -replace '/', '\') }
    $entry = [ordered]@{
        path        = $s.path
        label       = $s.label
        expectedCode= $s.expectedCode
        missing     = $false
        verdictCode = $null
        level       = $null
        bundle      = $null
        versionName = $null
        abis        = $null
        bytecode    = $null
        sizeKB      = $null
        reasons     = @()
    }
    if (-not (Test-Path -LiteralPath $abs)) {
        $entry.missing = $true
        $entry.verdictCode = 'MISSING'
        $entry.reasons = @('样本文件不存在')
        $results.Add([pscustomobject]$entry)
        continue
    }
    try {
        $json = & pwsh -NoProfile -File $hapcheck $abs -Json 2>$null
        $r = ($json -join "`n") | ConvertFrom-Json
        $entry.verdictCode = $r.verdictCode
        $entry.level       = $r.supportLevel
        $entry.bundle      = $r.bundle
        $entry.versionName  = $r.versionName
        $entry.abis        = $r.abis
        $entry.bytecode    = $r.bytecode
        $entry.sizeKB      = $r.sizeKB
        if ($r.reasons) { $entry.reasons = @($r.reasons) }
    } catch {
        $entry.verdictCode = 'AUDIT_ERROR'
        $entry.reasons = @($_.Exception.Message)
    }
    $results.Add([pscustomobject]$entry)
}

$result = [ordered]@{
    runAt    = (Get-Date -Format 'yyyy-MM-dd HH:mm:ss')
    hostOs   = [System.Environment]::OSVersion.VersionString
    sampleCount = $results.Count
    samples  = $results.ToArray()
}

# ---- 与上一次结果 diff（用 .NET JsonDocument 枚举数组，避免 PS 适配器数组形状歧义）----
$diff = [ordered]@{ changed = @(); missing = @(); removed = @(); added = @() }
if (Test-Path -LiteralPath $prevPath) {
    $prevRaw = Get-Content -LiteralPath $prevPath -Raw -Encoding UTF8
    $prevDoc = [System.Text.Json.JsonDocument]::Parse($prevRaw)
    $prevMap = @{}
    foreach ($el in $prevDoc.RootElement.GetProperty('samples').EnumerateArray()) {
        $pPath = [string]$el.GetProperty('path').GetString()
        $pCode = [string]$el.GetProperty('verdictCode').GetString()
        $prevMap[$pPath] = $pCode
    }
    $curMap = @{}
    foreach ($c in $results) { $curMap[[string]$c.path] = $c.verdictCode }
    foreach ($c in $results) {
        if ($prevMap.ContainsKey($c.path)) {
            if ($prevMap[$c.path] -ne $c.verdictCode) {
                $diff.changed += [pscustomobject]@{ path = $c.path; from = $prevMap[$c.path]; to = $c.verdictCode }
            }
        } else {
            $diff.added += $c.path
        }
    }
    foreach ($p in $prevMap.Keys) {
        if (-not $curMap.ContainsKey($p)) { $diff.removed += $p }
    }
    foreach ($c in $results) { if ($c.missing) { $diff.missing += $c.path } }
}

$result.diff = $diff

# 备份上次结果，再写本次
if (Test-Path -LiteralPath $outPath) {
    Copy-Item -LiteralPath $outPath -Destination $prevPath -Force
}
$outDir = Split-Path $outPath -Parent
if (-not (Test-Path -LiteralPath $outDir)) { New-Item -ItemType Directory -Path $outDir -Force | Out-Null }
($result | ConvertTo-Json -Depth 6) | Out-File -LiteralPath $outPath -Encoding UTF8

# ---- 控制台摘要 ----
"样本数: $($results.Count)  结果: $outPath"
$byCode = $results | Group-Object verdictCode | ForEach-Object { "  $($_.Name): $($_.Count)" }
$byCode | ForEach-Object { $_ }
if ($diff.changed.Count -gt 0) {
    ""
    "判定码变化:"
    $diff.changed | ForEach-Object { "  $($_.path): $($_.from) -> $($_.to)" }
}
if ($diff.added.Count -gt 0)  { ""; "新增样本: $($diff.added -join ', ')" }
if ($diff.removed.Count -gt 0){ ""; "移除样本: $($diff.removed -join ', ')" }
if ($diff.missing.Count -gt 0){ ""; "缺失样本: $($diff.missing -join ', ')" }
exit 0
