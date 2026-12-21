$ErrorActionPreference = "Stop"

$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\")).Path
$sourceDirectory = "C:\Tmp\mihomo"
$buildDirectory = "C:\Tmp\moonveil-mihomo-bridge"
$ndkDirectory = "C:\Android\SDK\ndk\27.3.13750724"
$clang = Join-Path $ndkDirectory "toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android35-clang.cmd"
$jniInclude = Join-Path $ndkDirectory "toolchains\llvm\prebuilt\windows-x86_64\sysroot\usr\include"

if (-not (Test-Path (Join-Path $sourceDirectory "go.mod"))) {
    git clone --depth 1 --branch Alpha https://github.com/MetaCubeX/mihomo.git $sourceDirectory
}

New-Item -ItemType Directory -Force $buildDirectory | Out-Null
Copy-Item (Join-Path $projectRoot "native\bridge\bridge.go") (Join-Path $buildDirectory "bridge.go") -Force
Set-Content (Join-Path $buildDirectory "go.mod") @"
module moonveil/corebridge

go 1.27

require github.com/metacubex/mihomo v0.0.0-00010101000000-000000000000

replace github.com/metacubex/mihomo => $($sourceDirectory.Replace('\', '/'))
"@

Push-Location $buildDirectory
try {
    go mod tidy
    $env:GOOS = "android"
    $env:GOARCH = "arm64"
    $env:CGO_ENABLED = "1"
    $env:CC = Join-Path $ndkDirectory "toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android35-clang.cmd"
    go build -tags with_gvisor,cmfa -buildmode=c-shared -trimpath -ldflags "-s -w" -o (Join-Path $buildDirectory "libmoonveil_core.so") .
} finally {
    Pop-Location
}

Copy-Item (Join-Path $projectRoot "native\bridge\jni_bridge.c") (Join-Path $buildDirectory "jni_bridge.c") -Force
& $clang -shared -fPIC -I $jniInclude -I $buildDirectory -L $buildDirectory "-Wl,-soname,libmoonveil_jni.so" -o (Join-Path $buildDirectory "libmoonveil_jni.so") (Join-Path $buildDirectory "jni_bridge.c") -lmoonveil_core -llog

$destination = Join-Path $projectRoot "app\src\main\jniLibs\arm64-v8a"
New-Item -ItemType Directory -Force $destination | Out-Null
Copy-Item (Join-Path $buildDirectory "libmoonveil_core.so") (Join-Path $destination "libmoonveil_core.so") -Force
Copy-Item (Join-Path $buildDirectory "libmoonveil_jni.so") (Join-Path $destination "libmoonveil_jni.so") -Force
