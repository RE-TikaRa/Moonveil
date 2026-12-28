param(
    [string]$SourceRoot = "C:\Tmp\moonveil-core-sources",
    [string]$BuildRoot = "C:\Tmp\moonveil-core-build",
    [Parameter(Mandatory)][hashtable[]]$Targets,
    [switch]$HostChecks
)

$ErrorActionPreference = "Stop"
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$versions = Get-Content -Raw (Join-Path $projectRoot "gradle\core-versions.properties") | ConvertFrom-StringData
$version = $versions.mihomo
$sourceDirectory = Join-Path $SourceRoot "mihomo-$version"
$buildDirectory = Join-Path $BuildRoot "mihomo-$version"
$ldflags = "-s -w -X github.com/metacubex/mihomo/constant.Version=$version"

if (-not (Test-Path (Join-Path $sourceDirectory "go.mod"))) {
    git clone --depth 1 --branch $version https://github.com/MetaCubeX/mihomo.git $sourceDirectory
}
if ((git -C $sourceDirectory rev-parse HEAD) -ne $versions.mihomoCommit) {
    throw "Mihomo requires $version in $sourceDirectory"
}

New-Item -ItemType Directory -Force $buildDirectory | Out-Null
Copy-Item (Join-Path $projectRoot "native\bridge\*.go") $buildDirectory -Force
Set-Content (Join-Path $buildDirectory "go.mod") @"
module moonveil/corebridge

go 1.27

require (
    filippo.io/age $($versions.age)
    github.com/metacubex/mihomo v0.0.0-00010101000000-000000000000
)

replace github.com/metacubex/mihomo => $($sourceDirectory.Replace('\', '/'))
"@ -Encoding ascii

if ($HostChecks) {
    go -C $sourceDirectory build -trimpath -tags with_gvisor -ldflags $ldflags -o (Join-Path $BuildRoot "mihomo.exe") ./main.go
    if ($LASTEXITCODE -ne 0) { throw "Host Mihomo build failed" }
}

go -C $buildDirectory mod tidy
if ($LASTEXITCODE -ne 0) { throw "Mihomo module resolution failed" }

# Localize controller timestamps without changing the clock used for elapsed time.
$overlay = Join-Path $buildDirectory "clock.json"
$files = @{
    (Join-Path $sourceDirectory "common/utils/clock.go") = Join-Path $projectRoot "native/bridge/utils/clock.go"
}
foreach ($path in "adapter/adapter.go", "hub/route/server.go", "tunnel/statistic/tracker.go") {
    $source = Join-Path $sourceDirectory $path
    $target = Join-Path $buildDirectory (Split-Path $path -Leaf).Replace(".go", ".overlay")
    $content = Get-Content -Raw $source
    $patched = $content -creplace '((?:Time|Start):\s*)time\.Now\(\)', '$1utils.LocalTime()'
    if ($content -ceq $patched) { throw "Missing timestamp in $path" }
    Set-Content $target $patched -NoNewline
    $files[$source] = $target
}
@{ Replace = $files } | ConvertTo-Json | Set-Content $overlay

$env:GOOS = "android"
$env:CGO_ENABLED = "1"
foreach ($target in $Targets) {
    $env:GOARCH = $target.Arch
    $env:CC = $target.Clang
    $env:CXX = $target.ClangXX
    $output = $target.Output
    $work = Join-Path $buildDirectory $target.Abi
    New-Item -ItemType Directory -Force $work | Out-Null

    go -C $sourceDirectory build -tags with_gvisor -trimpath -ldflags $ldflags -o (Join-Path $output "libmihomo.so") ./main.go
    if ($LASTEXITCODE -ne 0) { throw "Mihomo build failed for $($target.Abi)" }
    go -C $buildDirectory build -overlay $overlay -tags with_gvisor,cmfa -buildmode=c-shared -trimpath -ldflags "$ldflags -extldflags=-Wl,-z,max-page-size=16384" -o (Join-Path $work "libmoonveil_core.so") .
    if ($LASTEXITCODE -ne 0) { throw "Mihomo bridge build failed for $($target.Abi)" }
    & $target.Clang -shared -fPIC -I $work -L $work "-Wl,-soname,libmoonveil_jni.so" "-Wl,-z,max-page-size=16384" -o (Join-Path $output "libmoonveil_jni.so") (Join-Path $projectRoot "native\bridge\jni_bridge.c") -lmoonveil_core -llog
    if ($LASTEXITCODE -ne 0) { throw "Mihomo JNI build failed for $($target.Abi)" }
    Copy-Item (Join-Path $work "libmoonveil_core.so") $output -Force
}
