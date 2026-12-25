$ErrorActionPreference = 'Stop'
$ProjDir = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $ProjDir

# Resolve JDK (JAVA_HOME) & Android SDK (ANDROID_HOME / ANDROID_SDK_ROOT)
$JdkHome = $env:JAVA_HOME
if (-not $JdkHome -or -not (Test-Path "$JdkHome\bin\javac.exe")) {
    throw "Please set JAVA_HOME to a valid JDK 17+ directory before running build_apk.ps1."
}

$SdkHome = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { "$env:LOCALAPPDATA\Android\Sdk" }
if (-not (Test-Path $SdkHome)) {
    throw "Android SDK not found. Please set ANDROID_HOME to your Android SDK path."
}

$BuildToolsDir = Get-ChildItem "$SdkHome\build-tools" -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
if (-not $BuildToolsDir) {
    throw "Android SDK build-tools not found under $SdkHome\build-tools"
}
$BuildTools = $BuildToolsDir.FullName
$AndroidJar = "$SdkHome\platforms\android-34\android.jar"
if (-not (Test-Path $AndroidJar)) {
    throw "android-34 platform not found at $AndroidJar"
}

$env:PATH = "$JdkHome\bin;$BuildTools;$env:PATH"

$BuildDir = Join-Path $ProjDir "build"
$DistDir = Join-Path $ProjDir "dist"
if (Test-Path $BuildDir) { Remove-Item $BuildDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$BuildDir\res_flat", "$BuildDir\gen", "$BuildDir\classes", "$BuildDir\dex", $DistDir | Out-Null

Write-Host "[1/6] Generating Android launcher icons (optional if Pillow is installed)..."
$PyCmd = Get-Command python -ErrorAction SilentlyContinue
if ($PyCmd) {
    & python (Join-Path $ProjDir "make_android_icons.py")
}

Write-Host "[2/6] Compiling resources with aapt2..."
& "$BuildTools\aapt2.exe" compile --dir (Join-Path $ProjDir "res") -o "$BuildDir\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[3/6] Linking resources..."
& "$BuildTools\aapt2.exe" link `
    -o "$BuildDir\unaligned.apk" `
    -I $AndroidJar `
    --manifest (Join-Path $ProjDir "AndroidManifest.xml") `
    --java "$BuildDir\gen" `
    --min-sdk-version 26 `
    --target-sdk-version 34 `
    --version-code 2 `
    --version-name "2.0.0" `
    "$BuildDir\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[4/6] Compiling Java sources..."
$JavaFiles = @(Get-ChildItem (Join-Path $ProjDir "src") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName)
$JavaFiles += @(Get-ChildItem "$BuildDir\gen" -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName)
& "$JdkHome\bin\javac.exe" `
    -encoding UTF-8 `
    -source 11 -target 11 `
    -classpath $AndroidJar `
    -d "$BuildDir\classes" `
    @JavaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[5/6] Dexing with d8 and packaging APK..."
$ClassFiles = @(Get-ChildItem "$BuildDir\classes" -Recurse -Filter "*.class" | Select-Object -ExpandProperty FullName)
& "$BuildTools\d8.bat" --min-api 26 --lib $AndroidJar --output "$BuildDir\dex" @ClassFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Push-Location "$BuildDir\dex"
& "$JdkHome\bin\jar.exe" uf "$BuildDir\unaligned.apk" classes.dex
Pop-Location
if ($LASTEXITCODE -ne 0) { throw "Adding classes.dex failed" }

Write-Host "[6/6] Zipaligning and signing APK..."
& "$BuildTools\zipalign.exe" -f -p 4 "$BuildDir\unaligned.apk" "$BuildDir\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

$Keystore = Join-Path $ProjDir "spark_release.keystore"
if (-not (Test-Path $Keystore)) {
    & "$JdkHome\bin\keytool.exe" -genkeypair -v `
        -keystore $Keystore `
        -alias sparkkey `
        -keyalg RSA -keysize 2048 -validity 10000 `
        -storepass spark123456 -keypass spark123456 `
        -dname "CN=DouyinSparkKeeper, OU=App, O=SparkKeeper, L=CN, S=CN, C=CN" | Out-Null
}

$SignedTmp = Join-Path $BuildDir "signed.apk"
$OutApk = Join-Path $DistDir "抖音自动续火花助手.apk"
& "$BuildTools\apksigner.bat" sign `
    --ks $Keystore `
    --ks-key-alias sparkkey `
    --ks-pass pass:spark123456 `
    --key-pass pass:spark123456 `
    --out $SignedTmp `
    "$BuildDir\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

& "$BuildTools\apksigner.bat" verify --verbose $SignedTmp
if ($LASTEXITCODE -ne 0) { throw "APK signature verification failed" }

Copy-Item -Force $SignedTmp $OutApk
Write-Host "APK_READY: $OutApk"
