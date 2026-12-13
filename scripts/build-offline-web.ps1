param(
  [string]$Output = "dist/replive-offline-web.exe"
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$FrontendRoot = Join-Path $RepoRoot "replive-web"
$PackageManager = Get-Command bun.exe, npm.cmd -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $PackageManager) {
  throw "Install Bun or npm before building the offline Web executable."
}

$PreviousEnv = @{
  VITE_API_BASE_URL = $env:VITE_API_BASE_URL
  CGO_ENABLED = $env:CGO_ENABLED
  GOOS = $env:GOOS
  GOARCH = $env:GOARCH
}
Push-Location $RepoRoot
try {
  $Output = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Output)
  Push-Location $FrontendRoot
  try {
    if (-not (Test-Path package.json)) {
      throw "The replive-web checkout is required to build the embedded frontend."
    }
    if (-not (Test-Path node_modules)) {
      if ($PackageManager.Name -eq "bun.exe") {
        & $PackageManager.Source install --frozen-lockfile
      } else {
        & $PackageManager.Source install --package-lock=false
      }
      if ($LASTEXITCODE -ne 0) { throw "Installing frontend dependencies failed." }
    }
    # A process environment variable takes precedence over Vite dotenv files.
    $env:VITE_API_BASE_URL = "/"
    & $PackageManager.Source run build
    if ($LASTEXITCODE -ne 0) { throw "Building frontend assets failed." }
  } finally {
    Pop-Location
  }

  $env:CGO_ENABLED = "0"
  $env:GOOS = "windows"
  $env:GOARCH = "amd64"
  go build -tags offlineweb -o $Output .
  if ($LASTEXITCODE -ne 0) { throw "Building the offline Web executable failed." }
  Write-Host $Output
} finally {
  foreach ($Name in $PreviousEnv.Keys) {
    [Environment]::SetEnvironmentVariable($Name, $PreviousEnv[$Name], "Process")
  }
  Pop-Location
}
