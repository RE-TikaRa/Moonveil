param(
    [string]$OutputDirectory = ""
)

$ErrorActionPreference = "Stop"
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\")).Path
if ([string]::IsNullOrWhiteSpace($OutputDirectory)) {
    $OutputDirectory = Join-Path $projectRoot "app\libs"
}

$versions = Get-Content -Raw (Join-Path $projectRoot "gradle\core-versions.properties") | ConvertFrom-StringData
$version = $versions.singBox.TrimStart('v')
$assetUrl = "https://github.com/singbox-libbox/libbox-android/releases/download/$version/libbox.aar"
$expectedSha256 = $versions.libboxSha256
$destination = Join-Path $OutputDirectory "libbox-$version.aar"

New-Item -ItemType Directory -Force $OutputDirectory | Out-Null
if (-not (Test-Path -LiteralPath $destination)) {
    $temporary = New-TemporaryFile
    try {
        Invoke-WebRequest -Uri $assetUrl -OutFile $temporary.FullName
        if ((Get-FileHash -Algorithm SHA256 -LiteralPath $temporary.FullName).Hash -ne $expectedSha256) {
            throw "libbox $version checksum mismatch"
        }
        Move-Item -LiteralPath $temporary.FullName -Destination $destination
    } finally {
        if (Test-Path -LiteralPath $temporary.FullName) { Remove-Item -LiteralPath $temporary.FullName }
    }
}
$actualSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath $destination).Hash.ToLowerInvariant()
if ($actualSha256 -ne $expectedSha256) {
    throw "libbox $version checksum mismatch"
}
Write-Output "libbox $version written to $destination"
