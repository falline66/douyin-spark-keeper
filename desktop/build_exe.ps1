$ErrorActionPreference = 'Stop'
$ProjDir = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $ProjDir

$Py = Join-Path $ProjDir ".venv\Scripts\python.exe"
$PyInstaller = Join-Path $ProjDir ".venv\Scripts\pyinstaller.exe"

Write-Host "[1/3] Closing any running instance & generating flame app icon..."
Get-Process -Name "抖音自动续火花助手" -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
Start-Sleep -Milliseconds 500
& $Py make_icon.py
if ($LASTEXITCODE -ne 0) { throw "Icon generation failed" }

Write-Host "[2/3] Building standalone Windows EXE..."
& $PyInstaller `
    --noconfirm `
    --clean `
    --windowed `
    --onefile `
    --name "抖音自动续火花助手" `
    --icon "assets\spark.ico" `
    --add-data "assets\spark.ico;assets" `
    --add-data "ui;ui" `
    --hidden-import PIL._tkinter_finder `
    --collect-all webview `
    --collect-all pythonnet `
    --collect-all clr_loader `
    --collect-all playwright `
    main.py
if ($LASTEXITCODE -ne 0) { throw "PyInstaller build failed with exit code $LASTEXITCODE" }

$ExePath = Join-Path $ProjDir "dist\抖音自动续火花助手.exe"
if (-not (Test-Path $ExePath)) {
    throw "Build finished but EXE not found at $ExePath"
}

Write-Host "[3/4] Creating clean shareable ZIP package..."
$ShareStage = Join-Path $ProjDir "build\share_stage"
if (Test-Path $ShareStage) { Remove-Item $ShareStage -Recurse -Force }
New-Item -ItemType Directory -Force -Path $ShareStage | Out-Null
Copy-Item $ExePath (Join-Path $ShareStage "抖音自动续火花助手.exe")
Copy-Item (Join-Path $ProjDir "share_readme.txt") (Join-Path $ShareStage "使用说明.txt")

$ZipPath = Join-Path $ProjDir "dist\抖音自动续火花助手_分享版.zip"
if (Test-Path $ZipPath) { Remove-Item $ZipPath -Force }
Compress-Archive -Path (Join-Path $ShareStage "*") -DestinationPath $ZipPath -CompressionLevel Optimal

Write-Host "[4/4] Updating daily 00:01 Windows Scheduled Task to point to the EXE..."
& $Py main.py --install-task 00:01
& $Py main.py --task-status

Write-Host "DONE! EXE ready at: $ExePath"
Write-Host "SHARE ZIP ready at: $ZipPath"
