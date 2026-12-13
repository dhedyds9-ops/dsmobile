<#
.SYNOPSIS
    Menyinkronkan versi rilis dari version.properties (SSOT) ke config/mobile.php backend.

.DESCRIPTION
    Sumber tunggal versi ada di version.properties (root repo Android). Skrip ini
    memperbarui entri 'staff' pada config/mobile.php: latest_version_code,
    latest_version_name, dan prefix release_notes. Entri 'customer' tidak tersentuh.
    Idempoten: bila nilai sudah sama, file tidak diubah.

.PARAMETER ConfigPath
    Lokasi config/mobile.php pada repo dsBilling.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File tools/sync-version.ps1
#>
[CmdletBinding()]
param(
    [string]$ConfigPath = "D:\dsBilling\config\mobile.php"
)

$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$propFile = Join-Path $repoRoot "version.properties"

if (-not (Test-Path -LiteralPath $propFile)) {
    throw "version.properties tidak ditemukan di: $propFile"
}

$props = @{}
Get-Content -LiteralPath $propFile | ForEach-Object {
    if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.+?)\s*$') {
        $props[$Matches[1]] = $Matches[2]
    }
}

$code = $props['VERSION_CODE']
$name = $props['VERSION_NAME']

if ([string]::IsNullOrWhiteSpace($code) -or [string]::IsNullOrWhiteSpace($name)) {
    throw "VERSION_CODE atau VERSION_NAME tidak ditemukan di $propFile"
}
if ($code -notmatch '^\d+$') {
    throw "VERSION_CODE harus berupa angka bulat. Nilai saat ini: $code"
}

if (-not (Test-Path -LiteralPath $ConfigPath)) {
    throw "config/mobile.php tidak ditemukan di: $ConfigPath"
}

$content = [System.IO.File]::ReadAllText($ConfigPath)
$original = $content

# Hanya blok 'staff' (kemunculan pertama) yang diubah; blok 'customer' tidak tersentuh.
$content = ([regex]"'latest_version_code'\s*=>\s*\d+,").Replace($content, "'latest_version_code' => $code,", 1)
$content = ([regex]"'latest_version_name'\s*=>\s*'[^']*',").Replace($content, "'latest_version_name' => '$name',", 1)
$content = ([regex]"dsBilling Staff & Reseller v[\d\.]+:").Replace($content, "dsBilling Staff & Reseller v${name}:", 1)

if ($content -eq $original) {
    Write-Host "[OK] config/mobile.php sudah sinkron dengan version.properties (v$name / $code)." -ForegroundColor Green
    exit 0
}

# Pertahankan BOM asli (jika ada) agar diff tetap bersih.
$bytes = [System.IO.File]::ReadAllBytes($ConfigPath)
$hasBom = ($bytes.Length -ge 3 -and $bytes[0] -eq 0xEF -and $bytes[1] -eq 0xBB -and $bytes[2] -eq 0xBF)
$encoding = New-Object System.Text.UTF8Encoding($hasBom)
[System.IO.File]::WriteAllText($ConfigPath, $content, $encoding)

Write-Host "[OK] config/mobile.php diperbarui ke v$name ($code)." -ForegroundColor Green
