param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$ToolsRoot = (Join-Path $PSScriptRoot '..\tools'),
    [switch]$DebugBuild
)
$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (!$JavaHome) { $JavaHome = Join-Path $env:LOCALAPPDATA 'Programs\REA-Tools\jdk-21.0.12.1+1' }
$java = Join-Path $JavaHome 'bin\java.exe'
$javac = Join-Path $JavaHome 'bin\javac.exe'
$keytool = Join-Path $JavaHome 'bin\keytool.exe'
$platform = Join-Path $ToolsRoot 'platform\android-35\android.jar'
$buildTools = Join-Path $ToolsRoot 'build-tools\android-15'
foreach ($file in @($java, $javac, $keytool, $platform, (Join-Path $buildTools 'lib\d8.jar'))) {
    if (!(Test-Path -LiteralPath $file)) { throw "Required input is missing: $file" }
}
function Invoke-Checked([string]$Executable, [string[]]$Arguments) {
    & $Executable @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Executable failed with exit code $LASTEXITCODE" }
}
$work = Join-Path $root ('build\apk-' + [Guid]::NewGuid().ToString('N'))
$classes = Join-Path $work 'classes'
$dex = Join-Path $work 'dex'
$output = Join-Path $root 'output'
New-Item -ItemType Directory -Path $classes, $dex, $output -Force | Out-Null
$sources = @(Get-ChildItem -LiteralPath (Join-Path $root 'replay\src') -Recurse -Filter '*.java' | ForEach-Object FullName)
if ($DebugBuild) { $sources += @(Get-ChildItem -LiteralPath (Join-Path $root 'replay\test') -Recurse -Filter '*.java' | ForEach-Object FullName) }
if ($sources.Count -eq 0) { throw 'No Android replay sources found' }
Invoke-Checked $javac (@('-J-Duser.language=en', '-encoding', 'UTF-8', '--release', '8', '-Xlint:-options', '-classpath', $platform, '-d', $classes) + $sources)
$testClasses = Join-Path $work 'test-classes'
New-Item -ItemType Directory -Path $testClasses -Force | Out-Null
$hostTests = @('ReplayClockTest.java', 'SourceSnapshotTest.java', 'ReplayDatesTest.java') | ForEach-Object { Join-Path $root ('replay\test\local\replive\replay\' + $_) }
Invoke-Checked $javac (@('-J-Duser.language=en', '-encoding', 'UTF-8', '--release', '8', '-Xlint:-options', '-classpath', "$classes;$platform", '-d', $testClasses) + $hostTests)
foreach ($test in @('ReplayClockTest', 'SourceSnapshotTest', 'ReplayDatesTest')) {
    Invoke-Checked $java @('-cp', "$testClasses;$classes;$platform", ('local.replive.replay.' + $test))
}
$classFiles = @(Get-ChildItem -LiteralPath $classes -Recurse -Filter '*.class' | ForEach-Object FullName)
Invoke-Checked $java (@('-cp', (Join-Path $buildTools 'lib\d8.jar'), 'com.android.tools.r8.D8', '--min-api', '26', '--lib', $platform, '--output', $dex) + $classFiles)
$manifestPath = Join-Path $root 'replay\AndroidManifest.xml'
if ($DebugBuild) {
    [xml]$manifest = Get-Content -LiteralPath $manifestPath -Raw -Encoding UTF8
    $manifest.manifest.SetAttribute('package', 'local.replive.replay.debug') | Out-Null
    $manifest.manifest.application.SetAttribute('debuggable', 'http://schemas.android.com/apk/res/android', 'true') | Out-Null
    $instrumentation = $manifest.CreateElement('instrumentation')
    $instrumentation.SetAttribute('name', 'http://schemas.android.com/apk/res/android', 'local.replive.replay.ReplayInstrumentTests') | Out-Null
    $instrumentation.SetAttribute('targetPackage', 'http://schemas.android.com/apk/res/android', 'local.replive.replay.debug') | Out-Null
    $manifest.manifest.AppendChild($instrumentation) | Out-Null
    $textTest = $manifest.CreateElement('activity')
    $textTest.SetAttribute('name', 'http://schemas.android.com/apk/res/android', 'local.replive.replay.ReplayTextTestActivity') | Out-Null
    $textTest.SetAttribute('exported', 'http://schemas.android.com/apk/res/android', 'false') | Out-Null
    $manifest.manifest.application.AppendChild($textTest) | Out-Null
    $referenceTest = $manifest.CreateElement('activity')
    $referenceTest.SetAttribute('name', 'http://schemas.android.com/apk/res/android', 'local.replive.replay.ReplayOriginalReferenceActivity') | Out-Null
    $referenceTest.SetAttribute('exported', 'http://schemas.android.com/apk/res/android', 'false') | Out-Null
    $manifest.manifest.application.AppendChild($referenceTest) | Out-Null
    $sourceProvider = $manifest.CreateElement('provider')
    $sourceProvider.SetAttribute('name', 'http://schemas.android.com/apk/res/android', 'local.replive.replay.ReplaySourceTestProvider') | Out-Null
    $sourceProvider.SetAttribute('authorities', 'http://schemas.android.com/apk/res/android', 'local.replive.replay.debug.test_archive') | Out-Null
    $sourceProvider.SetAttribute('exported', 'http://schemas.android.com/apk/res/android', 'true') | Out-Null
    $sourceProvider.SetAttribute('grantUriPermissions', 'http://schemas.android.com/apk/res/android', 'true') | Out-Null
    $sourceProvider.SetAttribute('permission', 'http://schemas.android.com/apk/res/android', 'android.permission.MANAGE_DOCUMENTS') | Out-Null
    $manifest.manifest.application.AppendChild($sourceProvider) | Out-Null
    $queries = $manifest.CreateElement('queries')
    $originalPackage = $manifest.CreateElement('package')
    $originalPackage.SetAttribute('name', 'http://schemas.android.com/apk/res/android', 'com.replive.replive.kmm.android') | Out-Null
    $queries.AppendChild($originalPackage) | Out-Null
    $manifest.manifest.AppendChild($queries) | Out-Null
    $manifestPath = Join-Path $work 'AndroidManifest.xml'
    $manifest.Save($manifestPath)
}
$compiledResources = Join-Path $work 'resources.zip'
Invoke-Checked (Join-Path $buildTools 'aapt2.exe') @('compile', '--dir', (Join-Path $root 'replay\res'), '-o', $compiledResources)
$unsigned = Join-Path $work 'unsigned.apk'
Invoke-Checked (Join-Path $buildTools 'aapt2.exe') @('link', '-I', $platform, '--manifest', $manifestPath, '--version-code', '6314', '--version-name', '4.8.1-offline', '-o', $unsigned, $compiledResources)
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [IO.Compression.ZipFile]::Open($unsigned, [IO.Compression.ZipArchiveMode]::Update)
try {
    foreach ($file in @(Get-ChildItem -LiteralPath $dex -Filter '*.dex')) {
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $file.FullName, $file.Name, [IO.Compression.CompressionLevel]::Optimal) | Out-Null
    }
} finally { $archive.Dispose() }
$aligned = Join-Path $work 'aligned.apk'
Invoke-Checked (Join-Path $buildTools 'zipalign.exe') @('-f', '4', $unsigned, $aligned)
$keystore = Join-Path $root 'build\offline-signing.p12'
$passwordFile = Join-Path $root 'build\offline-signing.password'
if (!(Test-Path -LiteralPath $keystore)) {
    if (Test-Path -LiteralPath $passwordFile) { throw 'Signing password exists without its keystore' }
    $env:REPLAY_SIGN_PASS = [Guid]::NewGuid().ToString('N') + [Guid]::NewGuid().ToString('N')
    [IO.File]::WriteAllText($passwordFile, $env:REPLAY_SIGN_PASS, [Text.UTF8Encoding]::new($false))
    Invoke-Checked $keytool @('-genkeypair', '-keystore', $keystore, '-storetype', 'PKCS12', '-storepass:env', 'REPLAY_SIGN_PASS', '-keypass:env', 'REPLAY_SIGN_PASS', '-alias', 'offline', '-keyalg', 'RSA', '-keysize', '3072', '-validity', '10000', '-dname', 'CN=Replive Offline, O=Local Replay')
} else {
    if (!(Test-Path -LiteralPath $passwordFile)) { throw 'Signing password is missing; preserve the existing key before choosing a new key' }
    $env:REPLAY_SIGN_PASS = [IO.File]::ReadAllText($passwordFile)
}
$name = if ($DebugBuild) { 'Replive-offline-debug.apk' } else { 'Replive-offline.apk' }
$apk = Join-Path $output $name
try {
    Invoke-Checked $java @('-jar', (Join-Path $buildTools 'lib\apksigner.jar'), 'sign', '--ks', $keystore, '--ks-key-alias', 'offline', '--ks-pass', 'env:REPLAY_SIGN_PASS', '--key-pass', 'env:REPLAY_SIGN_PASS', '--out', $apk, $aligned)
} finally { Remove-Item Env:REPLAY_SIGN_PASS -ErrorAction SilentlyContinue }
Invoke-Checked $java @('-jar', (Join-Path $buildTools 'lib\apksigner.jar'), 'verify', '--verbose', $apk)
Invoke-Checked (Join-Path $buildTools 'zipalign.exe') @('-c', '4', $apk)
Invoke-Checked (Join-Path $buildTools 'aapt2.exe') @('dump', 'badging', $apk)
$inspection = [IO.Compression.ZipFile]::OpenRead($apk)
try {
    $unexpected = @($inspection.Entries | Where-Object { $_.FullName -notmatch '^(AndroidManifest\.xml|resources\.arsc|classes[0-9]*\.dex|res/.*|META-INF/.*)$' })
    if ($unexpected.Count -ne 0) { throw "Unexpected APK entries: $($unexpected.FullName -join ', ')" }
    if (@($inspection.Entries | Where-Object { $_.FullName -match '\.(db|sqlite|jks|keystore|password|p12)$' }).Count -ne 0) { throw 'Private data found in APK' }
} finally { $inspection.Dispose() }
[PSCustomObject]@{ Path = $apk; Bytes = (Get-Item -LiteralPath $apk).Length; SHA256 = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash } | ConvertTo-Json
