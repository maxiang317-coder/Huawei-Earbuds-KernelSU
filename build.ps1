param(
    [string]$Sdk = $(if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }),
    [string]$Keystore = (Join-Path ([Environment]::GetFolderPath('UserProfile')) '.android\debug.keystore'),
    [switch]$ApkOnly
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$buildTools = Join-Path $Sdk 'build-tools\35.0.0'
$androidJar = Join-Path $Sdk 'platforms\android-35\android.jar'
$work = Join-Path $root '.build'
$output = Join-Path $root 'dist'
$classes = Join-Path $work 'classes'
$generated = Join-Path $work 'generated'
$dex = Join-Path $work 'dex'
foreach ($folder in @($work, $output, $classes, $generated, $dex)) {
    New-Item -ItemType Directory -Force -Path $folder | Out-Null
}

function Invoke-BuildTool {
    param([string]$Program, [string[]]$Arguments)
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Build command failed ($LASTEXITCODE) $Program" }
}

$aapt = Join-Path $buildTools 'aapt2.exe'
$unsigned = Join-Path $work 'unsigned.apk'
$aligned = Join-Path $work 'aligned.apk'
$apk = Join-Path $output 'Huawei-Earbuds.apk'
$version = ([xml](Get-Content -Raw -LiteralPath (Join-Path $root 'app\AndroidManifest.xml'))).DocumentElement.GetAttribute(
    'versionName', 'http://schemas.android.com/apk/res/android')
$moduleZip = Join-Path $output "Huawei-Earbuds-KernelSU-$version.zip"
Push-Location -LiteralPath $root
try {
    Invoke-BuildTool $aapt @('compile', '--dir', 'app/res', '-o', '.build/resources.zip')
    Invoke-BuildTool $aapt @('link', '-I', $androidJar, '--manifest', 'app/AndroidManifest.xml',
        '--java', '.build/generated', '-o', '.build/unsigned.apk', '.build/resources.zip')
} finally { Pop-Location }

$javaSources = @(Get-ChildItem -LiteralPath (Join-Path $root 'app\src'), $generated -Recurse -Filter '*.java' |
    Select-Object -ExpandProperty FullName)
Invoke-BuildTool 'javac.exe' (@('-encoding', 'UTF-8', '--release', '17', '-cp', $androidJar, '-d', $classes) + $javaSources)
$classFiles = @(Get-ChildItem -LiteralPath $classes -Recurse -Filter '*.class' | Select-Object -ExpandProperty FullName)
$d8Jar = Join-Path $buildTools 'lib\d8.jar'
Invoke-BuildTool 'java.exe' (@('-cp', $d8Jar, 'com.android.tools.r8.D8', '--release', '--min-api', '34',
        '--lib', $androidJar, '--output', $dex) + $classFiles)

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$apkZip = [IO.Compression.ZipFile]::Open($unsigned, [IO.Compression.ZipArchiveMode]::Update)
try {
    foreach ($file in (Get-ChildItem -LiteralPath $dex -Filter 'classes*.dex')) {
        [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apkZip, $file.FullName, $file.Name)
    }
} finally { $apkZip.Dispose() }

Push-Location -LiteralPath $root
try {
    Invoke-BuildTool (Join-Path $buildTools 'zipalign.exe') @('-f', '4', '.build/unsigned.apk', '.build/aligned.apk')
} finally { Pop-Location }
if (!(Test-Path -LiteralPath $Keystore -PathType Leaf)) {
    throw 'Provide an Android debug keystore with -Keystore.'
}
$signerJar = Join-Path $buildTools 'lib\apksigner.jar'
Invoke-BuildTool 'java.exe' @('-jar', $signerJar, 'sign', '--ks', $Keystore,
    '--ks-key-alias', 'androiddebugkey', '--ks-pass', 'pass:android', '--key-pass', 'pass:android',
    '--v4-signing-enabled', 'false', '--out', $apk, $aligned)
Invoke-BuildTool 'java.exe' @('-jar', $signerJar, 'verify', '--verbose', $apk)

$checksum = Join-Path $work 'apk.sha256'
$hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $apk).Hash.ToLowerInvariant()
[IO.File]::WriteAllText($checksum, "$hash`n", [Text.UTF8Encoding]::new($false))
if ($ApkOnly) { return }
if (Test-Path -LiteralPath $moduleZip) { Remove-Item -LiteralPath $moduleZip }
$archive = [IO.Compression.ZipFile]::Open($moduleZip, [IO.Compression.ZipArchiveMode]::Create)
try {
    foreach ($source in @((Join-Path $root 'module\module.prop'), (Join-Path $root 'module\customize.sh'),
            $checksum, $apk, (Join-Path $root 'README.md'), (Join-Path $root 'LICENSE'))) {
        [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $source, (Split-Path -Leaf $source))
    }
} finally { $archive.Dispose() }
Get-FileHash -Algorithm SHA256 -LiteralPath $moduleZip
