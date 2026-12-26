param(
    [string]$SourceRoot = "C:\Tmp\moonveil-core-sources",
    [string]$BuildRoot = "C:\Tmp\moonveil-core-build",
    [string]$OutputDirectory = "",
    [switch]$HostChecks,
    [switch]$CheckLatest
)

$ErrorActionPreference = "Stop"

$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\")).Path
if ([string]::IsNullOrWhiteSpace($OutputDirectory)) {
    $OutputDirectory = Join-Path $projectRoot "app\native"
}

$versions = Get-Content -Raw (Join-Path $projectRoot "gradle\core-versions.properties") | ConvertFrom-StringData
$xrayVersion = $versions.xray
$singBoxVersion = $versions.singBox
if ($CheckLatest) {
    $projects = @{
        "MetaCubeX/mihomo" = $versions.mihomo
        "XTLS/Xray-core" = $xrayVersion
        "SagerNet/sing-box" = $singBoxVersion
        "singbox-libbox/libbox-android" = $singBoxVersion.TrimStart('v')
    }
    foreach ($project in $projects.Keys) {
        $release = Invoke-RestMethod "https://api.github.com/repos/$project/releases/latest"
        if ($release.prerelease -or $release.draft -or $release.tag_name -ne $projects[$project]) {
            throw "Latest stable release for $project is $($release.tag_name). Review gradle/core-versions.properties."
        }
        Write-Output "$project $($release.tag_name)"
    }
}
$quickJsVersion = "v0.19.0"
$quickJsSource = Join-Path $SourceRoot "quickjs-ng-$quickJsVersion"
$xraySource = Join-Path $SourceRoot "xray-core-$xrayVersion"
$singBoxSource = Join-Path $SourceRoot "sing-box-$singBoxVersion"

$androidSdk = $env:ANDROID_HOME
if ([string]::IsNullOrWhiteSpace($androidSdk)) {
    $androidSdk = $env:ANDROID_SDK_ROOT
}
if ([string]::IsNullOrWhiteSpace($androidSdk)) {
    throw "ANDROID_HOME or ANDROID_SDK_ROOT is required"
}

$ndkDirectory = Get-ChildItem (Join-Path $androidSdk "ndk") -Directory |
    Sort-Object Name -Descending |
    Select-Object -First 1
if ($null -eq $ndkDirectory) {
    throw "Android NDK was not found under $androidSdk"
}

$toolchain = Join-Path $ndkDirectory.FullName "toolchains\llvm\prebuilt\windows-x86_64\bin"
$targets = @(
    @{ Abi = "arm64-v8a"; Arch = "arm64"; Triple = "aarch64" }
    @{ Abi = "x86_64"; Arch = "amd64"; Triple = "x86_64" }
)
foreach ($target in $targets) {
    $target.Clang = Join-Path $toolchain "$($target.Triple)-linux-android31-clang.cmd"
    $target.ClangXX = Join-Path $toolchain "$($target.Triple)-linux-android31-clang++.cmd"
    $target.Output = Join-Path $OutputDirectory $target.Abi
    if (-not (Test-Path $target.Clang) -or -not (Test-Path $target.ClangXX)) {
        throw "Android $($target.Abi) clang tools were not found in $toolchain"
    }
    New-Item -ItemType Directory -Force $target.Output | Out-Null
}

New-Item -ItemType Directory -Force $SourceRoot | Out-Null
New-Item -ItemType Directory -Force $BuildRoot | Out-Null

if (-not (Test-Path (Join-Path $xraySource "go.mod"))) {
    git clone --depth 1 --branch $xrayVersion https://github.com/XTLS/Xray-core.git $xraySource
}
if ($HostChecks -and -not (Test-Path (Join-Path $singBoxSource "go.mod"))) {
    git clone --depth 1 --branch $singBoxVersion https://github.com/SagerNet/sing-box.git $singBoxSource
}
if (-not (Test-Path (Join-Path $quickJsSource "quickjs.h"))) {
    git clone --depth 1 --branch $quickJsVersion https://github.com/quickjs-ng/quickjs.git $quickJsSource
}

$commits = @{
    $xraySource = $versions.xrayCommit
    $quickJsSource = "1be9d97be830a174ac53ff64fa3d819d264c62df"
}
if ($HostChecks) { $commits[$singBoxSource] = $versions.singBoxCommit }
foreach ($source in $commits.Keys) {
    if ((git -C $source rev-parse HEAD) -ne $commits[$source]) {
        throw "Unexpected source version in $source"
    }
}

$overlay = Join-Path $BuildRoot "xray-overlay.json"
$files = @{
    (Join-Path $xraySource "main\moonveil_android.go") = Join-Path $projectRoot "native\xray\tun_android.go"
    (Join-Path $xraySource "main\moonveil_controller.go") = Join-Path $projectRoot "native\xray\controller.go"
}
@{ Replace = $files } | ConvertTo-Json | Set-Content -LiteralPath $overlay -Encoding ascii

if ($HostChecks) {
    Push-Location $xraySource
    try {
        go build -overlay $overlay -trimpath -o (Join-Path $BuildRoot "xray.exe") ./main
        if ($LASTEXITCODE -ne 0) { throw "Host Xray build failed" }
    } finally {
        Pop-Location
    }
    Push-Location $singBoxSource
    try {
        go build -trimpath -ldflags "-X github.com/sagernet/sing-box/constant.Version=$($singBoxVersion.TrimStart('v'))" -tags with_clash_api,with_quic,with_utls,with_gvisor,with_wireguard -o (Join-Path $BuildRoot "sing-box.exe") ./cmd/sing-box
        if ($LASTEXITCODE -ne 0) { throw "Host sing-box build failed" }
    } finally {
        Pop-Location
    }
}

$quickJsFiles = "dtoa.c", "libregexp.c", "libunicode.c", "quickjs.c" | ForEach-Object { Join-Path $quickJsSource $_ }
& (Join-Path $PSScriptRoot "build-mihomo-bridge.ps1") -SourceRoot $SourceRoot -BuildRoot $BuildRoot -Targets $targets -HostChecks:$HostChecks

$env:GOOS = "android"
$env:CGO_ENABLED = "1"
$xrayLdflags = "-X github.com/xtls/xray-core/core.build=$xrayVersion -s -w -buildid= -checklinkname=0 -extldflags=-Wl,--pack-dyn-relocs=android"
Push-Location $xraySource
try {
    foreach ($target in $targets) {
        $env:GOARCH = $target.Arch
        $env:CC = $target.Clang
        $env:CXX = $target.ClangXX
        $runtime = Join-Path $target.Output "libmoonveil_runtime.so"
        & $target.Clang -O2 -fPIC -shared -D_GNU_SOURCE -DQUICKJS_NG_BUILD -I $quickJsSource @quickJsFiles (Join-Path $projectRoot "native\quickjs\script.c") -lm -ldl "-Wl,-z,max-page-size=16384" "-Wl,-soname,libmoonveil_runtime.so" -o $runtime
        if ($LASTEXITCODE -ne 0) { throw "QuickJS build failed for $($target.Abi)" }

        & go build -overlay $overlay -o (Join-Path $target.Output "libxray.so") -trimpath -buildvcs=false -ldflags $xrayLdflags ./main
        if ($LASTEXITCODE -ne 0) { throw "Xray build failed for $($target.Abi)" }
    }
} finally {
    Pop-Location
}
