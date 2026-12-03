# Builds an APK version, and every APK is a new version.
#
# Usage: pwsh scripts/bump-version.ps1
#
# The patch field is two digits. At 99 the patch returns to 00 and minor gains one, and the same carry
# applies from minor to major, so 0.9.99 becomes 0.10.00 and 0.99.99 becomes 1.0.00.
$ErrorActionPreference = 'Stop'
$file = Join-Path (Split-Path -Parent $PSScriptRoot) 'version.properties'
$values = @{}
foreach ($line in Get-Content $file) {
    if ($line -match '^\s*#') { continue }
    if ($line -match '^\s*(major|minor|patch)\s*=\s*(\d+)\s*$') { $values[$Matches[1]] = [int]$Matches[2] }
}
if ($values.Count -ne 3) { throw "version.properties must define major, minor, and patch" }

$patch = $values['patch'] + 1
$minor = $values['minor']
$major = $values['major']
if ($patch -gt 99) { $patch = 0; $minor++ }
if ($minor -gt 99) { $minor = 0; $major++ }

$content = @'
# Release identity for the APK. The version name is major.minor.patch with a two-digit patch, and the
# patch carries into minor at 99 so a build never reuses a name: 0.9.98, 0.9.99, 0.10.00.
# Bump it with scripts/bump-version.ps1 before every APK build; the build fails if it is not bumped.
major={0}
minor={1}
patch={2}
'@ -f $major, $minor, $patch
Set-Content -Path $file -Value $content -Encoding utf8
Write-Output ("{0}.{1}.{2:D2}" -f $major, $minor, $patch)
