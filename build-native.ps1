param(
    [string]$Ndk = $env:ANDROID_NDK_HOME,
    [string]$Sdk = $(if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }),
    [string]$Keystore = (Join-Path ([Environment]::GetFolderPath('UserProfile')) '.android\debug.keystore')
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$work = Join-Path $root '.build\native-module'
$classDir = Join-Path $work 'java'
$dexDir = Join-Path $work 'dex'
$moduleDir = Join-Path $root 'native'
$buildTools = Join-Path $Sdk 'build-tools\35.0.0'
$androidJar = Join-Path $Sdk 'platforms\android-37\android.jar'
if (!$Ndk) {
    throw 'Provide the Android NDK location with -Ndk or ANDROID_NDK_HOME.'
}
$llvm = Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin'
if (!(Test-Path -LiteralPath (Join-Path $llvm 'clang++.exe') -PathType Leaf)) {
    throw 'The Android NDK Windows toolchain was not found.'
}
if (!(Test-Path -LiteralPath $androidJar -PathType Leaf)) {
    throw 'The native HyperOS module requires Android SDK Platform 37.'
}
New-Item -ItemType Directory -Force -Path $classDir, $dexDir | Out-Null

function Invoke-Tool {
    param([string]$Program, [string[]]$Arguments)
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Build command failed ($LASTEXITCODE) $Program" }
}

& (Join-Path $root 'build.ps1') -Sdk $Sdk -Keystore $Keystore -ApkOnly
$protocol = Join-Path $root 'app\src\local\earbuds\ksu\HuaweiProtocol.java'
$javaSources = @(Get-ChildItem -LiteralPath (Join-Path $moduleDir 'src') -Recurse -Filter '*.java' |
    Select-Object -ExpandProperty FullName)
Invoke-Tool 'javac.exe' (@('-encoding', 'UTF-8', '--release', '17', '-cp', $androidJar, '-d', $classDir, $protocol) + $javaSources)
$classFiles = @(Get-ChildItem -LiteralPath $classDir -Recurse -Filter '*.class' | Select-Object -ExpandProperty FullName)
Invoke-Tool 'java.exe' (@('-cp', (Join-Path $buildTools 'lib\d8.jar'), 'com.android.tools.r8.D8',
    '--release', '--min-api', '34', '--lib', $androidJar, '--output', $dexDir) + $classFiles)

$dex = [IO.File]::ReadAllBytes((Join-Path $dexDir 'classes.dex'))
$payload = [Text.StringBuilder]::new('alignas(4) static const unsigned char panel_dex[] = {')
for ($i = 0; $i -lt $dex.Length; $i += 24) {
    $last = [Math]::Min($i + 23, $dex.Length - 1)
    [void]$payload.AppendLine().Append(($dex[$i..$last] -join ',')).Append(',')
}
[void]$payload.AppendLine().AppendLine('};')
[IO.File]::WriteAllText((Join-Path $work 'payload.hpp'), $payload.ToString())

$so = Join-Path $work 'arm64-v8a.so'
$object = Join-Path $work 'entry.o'
Invoke-Tool (Join-Path $llvm 'clang++.exe') @('--target=aarch64-linux-android34', '-std=c++17',
    '-fPIC', '-fvisibility=hidden', '-fno-exceptions', '-fno-rtti', '-fno-threadsafe-statics',
    '-Wall', '-Wextra', '-Werror', '-O2', '-I', $work, '-c', (Join-Path $moduleDir 'entry.cpp'),
    '-o', $object)
Invoke-Tool (Join-Path $llvm 'clang++.exe') @('--target=aarch64-linux-android34', '-shared',
    '-nostdlib++', '-Wl,--no-undefined', '-Wl,-z,max-page-size=16384', '-s', $object, '-llog', '-o', $so)

$check = Get-Content -Raw -LiteralPath (Join-Path $moduleDir 'check-target.sh')
$install = Get-Content -Raw -LiteralPath (Join-Path $root 'module\customize.sh')
$customize = Join-Path $work 'customize.sh'
$installBody = $install -replace '^#![^\r\n]+\r?\n', ''
[IO.File]::WriteAllText($customize, (($check.TrimEnd() + "`n`n" + $installBody) -replace '\r\n', "`n"))

$moduleProp = Join-Path $moduleDir 'module.prop'
$version = (Get-Content -LiteralPath $moduleProp | Where-Object { $_ -like 'version=*' }) -replace '^version=', ''
$zip = Join-Path $root "dist\Huawei-Earbuds-HyperOS4-$version.zip"
$files = [ordered]@{
    'module.prop' = $moduleProp
    'customize.sh' = $customize
    'zygisk/arm64-v8a.so' = $so
    'Huawei-Earbuds.apk' = (Join-Path $root 'dist\Huawei-Earbuds.apk')
    'apk.sha256' = (Join-Path $root '.build\apk.sha256')
    'README.md' = (Join-Path $moduleDir 'README.md')
    'LICENSE' = (Join-Path $root 'LICENSE')
    'zygisk.hpp' = (Join-Path $moduleDir 'zygisk.hpp')
}
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$temporaryZip = Join-Path $work 'module.zip'
if (Test-Path -LiteralPath $temporaryZip) { Remove-Item -LiteralPath $temporaryZip }
$archive = [IO.Compression.ZipFile]::Open($temporaryZip, [IO.Compression.ZipArchiveMode]::Create)
try {
    foreach ($entry in $files.GetEnumerator()) {
        [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $entry.Value, $entry.Key)
    }
} finally { $archive.Dispose() }
Move-Item -Force -LiteralPath $temporaryZip -Destination $zip
Get-FileHash -Algorithm SHA256 -LiteralPath $zip
