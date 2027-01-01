# Сборка libtinyasr.a для Android (блок 18, пункт 2).
# Запуск на сервере сборки: pwsh -NoProfile -File scripts\build-tinyasr.ps1
# Нужны Rust (rustup) и NDK; исходники клонируются в R:\Temp\tinyasr.
param(
    [string]$RustBin = 'R:\toolchains\rust\cargo\bin',
    [string]$Ndk = 'R:\Android\sdk\ndk\30.0.16248370',
    [string]$Source = 'R:\Temp\tinyasr',
    [string]$Commit = '82df8aa'
)
$ErrorActionPreference = 'Stop'
$env:PATH = $RustBin + ';' + $env:PATH
$llvm = Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin'
$repo = Split-Path -Parent $PSScriptRoot

if (-not (Test-Path (Join-Path $Source '.git'))) {
    & git clone https://github.com/dkaraush/tinyasr.git $Source
    if ($LASTEXITCODE -ne 0) { throw 'не удалось клонировать tinyasr' }
}
Push-Location $Source
try {
    & git checkout -q $Commit
    & rustup target add x86_64-linux-android aarch64-linux-android
    $targets = @{ 'x86_64-linux-android' = 'x86_64'; 'aarch64-linux-android' = 'arm64-v8a' }
    foreach ($target in $targets.Keys) {
        $short = ($target -split '-')[0]
        $upper = $target.ToUpper().Replace('-', '_')
        $lower = $target.Replace('-', '_')
        Set-Item -Path ("env:CARGO_TARGET_" + $upper + "_LINKER") -Value (Join-Path $llvm ($short + '-linux-android30-clang.cmd'))
        Set-Item -Path ("env:CC_" + $lower) -Value (Join-Path $llvm ($short + '-linux-android30-clang.cmd'))
        Set-Item -Path ("env:AR_" + $lower) -Value (Join-Path $llvm 'llvm-ar.exe')
        & cargo build --release --features c-api --target $target
        if ($LASTEXITCODE -ne 0) { throw "сборка $target не удалась" }
        $built = Join-Path $Source ("target\" + $target + "\release\libtinyasr.a")
        $dir = Join-Path $repo ("voice\src\main\cpp\prebuilt\" + $targets[$target])
        New-Item -ItemType Directory -Force -Path $dir | Out-Null
        & (Join-Path $llvm 'llvm-strip.exe') --strip-unneeded $built -o (Join-Path $dir 'libtinyasr.a')
        if ($LASTEXITCODE -ne 0) { throw "strip $target не удался" }
        Write-Output ("готово: " + $targets[$target] + " " + (Get-Item (Join-Path $dir 'libtinyasr.a')).Length + " байт")
    }
} finally {
    Pop-Location
}
