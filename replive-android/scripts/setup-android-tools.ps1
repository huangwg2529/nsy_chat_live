param([string]$ToolsRoot = (Join-Path $PSScriptRoot '..\tools'))
$ErrorActionPreference = 'Stop'
$ToolsRoot = [IO.Path]::GetFullPath($ToolsRoot)
New-Item -ItemType Directory -Path $ToolsRoot -Force | Out-Null
[xml]$catalog = (Invoke-WebRequest 'https://dl.google.com/android/repository/repository2-3.xml' -TimeoutSec 60).Content
$packages = @(
    @{ Id = 'platforms;android-35'; File = 'platform-35_r02.zip'; Directory = 'platform'; Check = 'platform\android-35\android.jar' },
    @{ Id = 'build-tools;35.0.0'; File = 'build-tools_r35_windows.zip'; Directory = 'build-tools'; Check = 'build-tools\android-15\aapt2.exe' }
)
foreach ($package in $packages) {
    if (Test-Path -LiteralPath (Join-Path $ToolsRoot $package.Check)) { continue }
    $node = $catalog.SelectSingleNode("//*[local-name()='remotePackage' and @path='$($package.Id)']")
    $complete = @($node.archives.archive | Where-Object { $_.complete.url -eq $package.File })[0].complete
    if (!$complete) { throw "Pinned SDK archive is missing from Google's repository: $($package.File)" }
    $archive = Join-Path $ToolsRoot $package.File
    if (!(Test-Path -LiteralPath $archive)) {
        Invoke-WebRequest -Uri ('https://dl.google.com/android/repository/' + $package.File) -OutFile $archive -TimeoutSec 300
    }
    $digest = (Get-FileHash -LiteralPath $archive -Algorithm SHA1).Hash.ToLowerInvariant()
    if ($digest -ne [string]$complete.checksum.'#text' -or (Get-Item -LiteralPath $archive).Length -ne [long]$complete.size) {
        throw "SDK archive does not match Google's declared checksum and size: $archive"
    }
    $destination = Join-Path $ToolsRoot $package.Directory
    if (Test-Path -LiteralPath $destination) { throw "Incomplete SDK directory exists; choose a fresh ToolsRoot: $destination" }
    Expand-Archive -LiteralPath $archive -DestinationPath $destination
}
Write-Output "Android SDK platform 35 and build tools 35.0.0 are ready in $ToolsRoot"
