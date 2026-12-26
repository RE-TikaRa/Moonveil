param(
    [string]$SourceRoot = "C:\Tmp\moonveil-core-sources",
    [string]$BuildRoot = "C:\Tmp\moonveil-core-build",
    [string]$OutputDirectory = "",
    [switch]$HostChecks
)

$ErrorActionPreference = "Stop"
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
if (-not $OutputDirectory) {
    $OutputDirectory = Join-Path $projectRoot "app\native\arm64-v8a"
}
$versions = Get-Content -Raw (Join-Path $projectRoot "gradle\core-versions.properties") | ConvertFrom-StringData
$version = $versions.mihomo
$sourceDirectory = Join-Path $SourceRoot "mihomo-$version"
$buildDirectory = Join-Path $BuildRoot "mihomo-$version"
$ldflags = "-s -w -X github.com/metacubex/mihomo/constant.Version=$version"
$androidSdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
$ndk = Get-ChildItem (Join-Path $androidSdk "ndk") -Directory | Sort-Object Name -Descending | Select-Object -First 1
$clang = Join-Path $ndk.FullName "toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android31-clang.cmd"

if (-not (Test-Path (Join-Path $sourceDirectory "go.mod"))) {
    git clone --depth 1 --branch $version https://github.com/MetaCubeX/mihomo.git $sourceDirectory
}
if ((git -C $sourceDirectory rev-parse HEAD) -ne $versions.mihomoCommit) {
    throw "Mihomo requires $version in $sourceDirectory"
}

New-Item -ItemType Directory -Force $buildDirectory, $OutputDirectory | Out-Null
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

Push-Location $sourceDirectory
try {
    if ($HostChecks) {
        go build -trimpath -tags with_gvisor -ldflags $ldflags -o (Join-Path $BuildRoot "mihomo.exe") ./main.go
        if ($LASTEXITCODE -ne 0) { throw "Host Mihomo build failed" }
    }
    $env:GOOS = "android"
    $env:GOARCH = "arm64"
    $env:CGO_ENABLED = "0"
    go build -tags with_gvisor -trimpath -ldflags $ldflags -o (Join-Path $buildDirectory "libmihomo.so") ./main.go
    if ($LASTEXITCODE -ne 0) { throw "Mihomo build failed" }
} finally {
    Pop-Location
}

Push-Location $buildDirectory
try {
    $env:CGO_ENABLED = "1"
    $env:CC = $clang
    go mod tidy
    if ($LASTEXITCODE -ne 0) { throw "Mihomo module resolution failed" }
    go build -tags with_gvisor,cmfa -buildmode=c-shared -trimpath -ldflags "$ldflags -extldflags=-Wl,-z,max-page-size=16384" -o libmoonveil_core.so .
    if ($LASTEXITCODE -ne 0) { throw "Mihomo bridge build failed" }
    & $clang -shared -fPIC -I $buildDirectory -L $buildDirectory "-Wl,-soname,libmoonveil_jni.so" "-Wl,-z,max-page-size=16384" -o libmoonveil_jni.so (Join-Path $projectRoot "native\bridge\jni_bridge.c") -lmoonveil_core -llog
    if ($LASTEXITCODE -ne 0) { throw "Mihomo JNI build failed" }
    Copy-Item libmihomo.so, libmoonveil_core.so, libmoonveil_jni.so $OutputDirectory -Force
} finally {
    Pop-Location
}
