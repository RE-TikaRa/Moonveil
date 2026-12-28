param([string]$OutputDirectory)

$ErrorActionPreference = "Stop"
$versions = Get-Content -Raw (Join-Path $PSScriptRoot "../gradle/geo.properties") | ConvertFrom-StringData
$url = "https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/$($versions.commit)"
$versions.Remove("commit")
$directory = Join-Path $OutputDirectory "geo"
New-Item -ItemType Directory -Force $directory | Out-Null
foreach ($name in $versions.Keys) {
    $destination = Join-Path $directory $name
    $expected = $versions[$name]
    if ((Test-Path -LiteralPath $destination) -and (Get-FileHash -LiteralPath $destination).Hash -eq $expected) {
        continue
    }
    $temporary = New-TemporaryFile
    try {
        Invoke-WebRequest -Uri "$url/$name" -OutFile $temporary.FullName
        if ((Get-FileHash -LiteralPath $temporary.FullName).Hash -ne $expected) {
            throw "$name checksum mismatch"
        }
        Move-Item -LiteralPath $temporary.FullName -Destination $destination -Force
    } finally {
        if (Test-Path -LiteralPath $temporary.FullName) { Remove-Item -LiteralPath $temporary.FullName }
    }
}
