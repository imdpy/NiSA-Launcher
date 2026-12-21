# NiSA launcher - Gradle-free APK build chain (self-contained).
#
# Builds in a pure-ASCII temp dir (aapt2 breaks on non-ASCII paths), then
# copies the signed APK back into the project build/out folder.
#
# Prerequisites (adjust via parameters or edit the defaults below):
#   - Android SDK with build-tools 30.0.3 and platforms/android-28 (compileSdk)
#   - JDK 8+ (JDK 17 works; javac prints an obsolete-warning that is safe)
#
# Usage:
#   .\tools\build_apk.ps1 -Project <project-dir> -OutName NisaLauncher
#
# Signing:
#   - By default a debug keystore is auto-generated at <project>\keystore\debug.keystore
#     on first build (kept locally, NOT committed to git) and reused afterwards.
#   - Pass -KeyDir pointing to a directory with platform.pk8 + platform.x509.pem
#     to sign with a platform key (system-app permissions on the target head unit).

param(
    [Parameter(Mandatory = $true)][string]$Project,
    [Parameter(Mandatory = $true)][string]$OutName,
    [string]$SDKPath = '',   # e.g. D:\AndroidSDK; or set ANDROID_SDK env
    [string]$JDKPath = '',   # e.g. D:\jdk-17; or set JAVA_HOME env
    [string]$BuildToolsVer = '30.0.3',
    [string]$PlatformVer = 'android-28',
    [string]$DeliveryDir = '',
    [string]$KeyDir = ""
)

$ErrorActionPreference = 'Stop'

if (-not $SDKPath) { $SDKPath = $env:ANDROID_SDK }   # fall back to env
if (-not $JDKPath) { $JDKPath = $env:JAVA_HOME }
$SDK   = $SDKPath
$BT    = Join-Path $SDK ('build-tools\' + $BuildToolsVer)
$PLATFORM = Join-Path $SDK ('platforms\' + $PlatformVer + '\android.jar')
$JDK   = $JDKPath
$TEMP  = Join-Path $env:TEMP 'nisa-build'
$WORK  = Join-Path $TEMP $OutName

$AAPT2     = Join-Path $BT 'aapt2.exe'
$ZIPALIGN  = Join-Path $BT 'zipalign.exe'
$APKSIGNER = Join-Path $BT 'lib\apksigner.jar'
$D8        = Join-Path $BT 'lib\d8.jar'
$JAVAC     = Join-Path $JDK 'bin\javac.exe'
$JAR       = Join-Path $JDK 'bin\jar.exe'
$JAVA      = Join-Path $JDK 'bin\java.exe'
$KEYTOOL   = Join-Path $JDK 'bin\keytool.exe'

foreach ($t in @($AAPT2, $ZIPALIGN, $APKSIGNER, $D8, $JAVAC, $JAR, $KEYTOOL, $PLATFORM)) {
    if (-not (Test-Path $t)) { throw "missing tool: $t  (override -SDKPath / -JDKPath if yours differ)" }
}
if (-not (Test-Path (Join-Path $Project 'app\src\main\AndroidManifest.xml'))) {
    throw "not a project dir: $Project"
}

Write-Host "==> [$OutName] preparing ASCII workdir"
if (Test-Path $WORK) { Remove-Item -Recurse -Force $WORK }
New-Item -ItemType Directory -Force -Path $WORK | Out-Null
Copy-Item -Recurse (Join-Path $Project 'app') (Join-Path $WORK 'app')

# keystore: reuse the project-local one if present, otherwise generate a fresh
# debug keystore on the fly (stored under the project, excluded from git).
$projKey = Join-Path $Project 'keystore\debug.keystore'
if (-not (Test-Path $projKey)) {
    Write-Host "==> [$OutName] generating local debug keystore (one-time)"
    New-Item -ItemType Directory -Force -Path (Join-Path $Project 'keystore') | Out-Null
    & $KEYTOOL -genkeypair -v -keystore $projKey -alias androiddebugkey `
        -storepass android -keypass android -keyalg RSA -validity 10000 `
        -dname "CN=Android Debug,O=Android,C=US" | Out-Null
    if (-not (Test-Path $projKey)) { throw 'debug keystore generation FAILED' }
}
Copy-Item -Recurse (Join-Path $Project 'keystore') (Join-Path $WORK 'keystore')

$GEN = Join-Path $WORK 'build\gen'
$OBJ = Join-Path $WORK 'build\obj'
$OUT = Join-Path $WORK 'build\out'
New-Item -ItemType Directory -Force -Path $GEN, $OBJ, $OUT | Out-Null

$RES = Join-Path $WORK 'app\src\main\res'
$MANIFEST = Join-Path $WORK 'app\src\main\AndroidManifest.xml'
$KEYSTORE = Join-Path $WORK 'keystore\debug.keystore'

# 1. compile resources
Write-Host "==> [$OutName] aapt2 compile"
& $AAPT2 compile --dir $RES -o (Join-Path $GEN 'resources.zip')
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile FAILED' }

# 2. link resources (assets are NOT passed to aapt2 - it cannot open
#    non-ASCII filenames; they are injected later via jar)
Write-Host "==> [$OutName] aapt2 link"
$linkArgs = @('link', '-I', $PLATFORM, '--manifest', $MANIFEST,
    '-o', (Join-Path $OUT 'base.apk'), '--java', $GEN, '--auto-add-overlay',
    (Join-Path $GEN 'resources.zip'))
& $AAPT2 @linkArgs
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link FAILED' }

# 3. javac
Write-Host "==> [$OutName] javac"
$javaFiles = @(Get-ChildItem (Join-Path $WORK 'app\src\main\java') -Recurse -Filter *.java |
    ForEach-Object { $_.FullName })
$rJava = @(Get-ChildItem $GEN -Recurse -Filter R.java | ForEach-Object { $_.FullName })
if ($rJava.Count -eq 0) { throw 'R.java not generated' }
& $JAVAC -encoding UTF-8 -source 8 -target 8 -bootclasspath $PLATFORM -d $OBJ @javaFiles @rJava
if ($LASTEXITCODE -ne 0) { throw 'javac FAILED' }
$classCount = (Get-ChildItem $OBJ -Recurse -Filter *.class).Count
Write-Host "==> [$OutName] compiled $classCount classes"

# 4. dex
# Pass the class list through a d8 response file (@argfile), NOT as command-line
# arguments. Windows caps a command line at ~32K chars; projects with 250+ classes
# overflow it and java.exe fails with "The filename or extension is too long".
Write-Host "==> [$OutName] d8"
$classFiles = @(Get-ChildItem $OBJ -Recurse -Filter *.class | ForEach-Object { $_.FullName -replace '\\','/' })
$d8Args = Join-Path $GEN 'd8_args.txt'
[System.IO.File]::WriteAllLines($d8Args, $classFiles, (New-Object System.Text.UTF8Encoding($false)))
& $JAVA -cp $D8 com.android.tools.r8.D8 --min-api 18 --classpath $PLATFORM --output $OUT "@$d8Args"
if (-not (Test-Path (Join-Path $OUT 'classes.dex'))) { throw 'd8 FAILED' }

# 5. inject dex
Write-Host "==> [$OutName] inject dex"
Copy-Item (Join-Path $OUT 'base.apk') (Join-Path $OUT "$OutName-unsigned.apk")
Push-Location $OUT
try {
    & $JAR uf "$OutName-unsigned.apk" classes.dex
    if ($LASTEXITCODE -ne 0) { throw 'dex injection FAILED' }
} finally { Pop-Location }

# 5b. inject assets via jar (aapt2 cannot handle non-ASCII asset names)
$assets = Join-Path $WORK 'app\src\main\assets'
if (Test-Path $assets) {
    Write-Host "==> [$OutName] inject assets"
    $stage = Join-Path $WORK 'build\stage'
    New-Item -ItemType Directory -Force -Path $stage | Out-Null
    Copy-Item -Recurse $assets (Join-Path $stage 'assets')
    $apkRel = Join-Path $OUT "$OutName-unsigned.apk"
    Push-Location $stage
    try {
        & $JAR uf $apkRel assets
        if ($LASTEXITCODE -ne 0) { throw 'asset injection FAILED' }
    } finally { Pop-Location }
}

# 6. zipalign
Write-Host "==> [$OutName] zipalign"
& $ZIPALIGN -f 4 (Join-Path $OUT "$OutName-unsigned.apk") (Join-Path $OUT "$OutName-aligned.apk")
if ($LASTEXITCODE -ne 0) { throw 'zipalign FAILED' }

# 7. sign
if ($KeyDir) {
    $pk8 = Join-Path $KeyDir 'platform.pk8'
    $pem = Join-Path $KeyDir 'platform.x509.pem'
    if (-not (Test-Path $pk8)) { throw "missing private key: $pk8" }
    if (-not (Test-Path $pem)) { throw "missing certificate: $pem" }
    Write-Host "==> [$OutName] sign (platform key $KeyDir)"
    & $JAVA -cp $APKSIGNER com.android.apksigner.ApkSignerTool sign `
        --key $pk8 --cert $pem `
        --out (Join-Path $OUT "$OutName.apk") (Join-Path $OUT "$OutName-aligned.apk")
} else {
    Write-Host "==> [$OutName] sign (debug keystore)"
    & $JAVA -cp $APKSIGNER com.android.apksigner.ApkSignerTool sign `
        --ks $KEYSTORE --ks-key-alias androiddebugkey `
        --ks-pass pass:android --key-pass pass:android `
        --out (Join-Path $OUT "$OutName.apk") (Join-Path $OUT "$OutName-aligned.apk")
}
if ($LASTEXITCODE -ne 0) { throw 'apksigner FAILED' }

& $JAVA -cp $APKSIGNER com.android.apksigner.ApkSignerTool verify --print-certs (Join-Path $OUT "$OutName.apk")
if ($LASTEXITCODE -ne 0) { throw 'verify FAILED' }

# 8. collect
$finalApk = Join-Path $OUT "$OutName.apk"
$sizeKb = [math]::Round((Get-Item $finalApk).Length / 1KB, 1)
$projOut = Join-Path $Project 'build\out'
if (-not (Test-Path -LiteralPath $projOut)) {
    New-Item -ItemType Directory -Force -Path $projOut | Out-Null
}
Copy-Item $finalApk $projOut -Force
if ($DeliveryDir) {
    if (-not (Test-Path -LiteralPath $DeliveryDir)) {
        New-Item -ItemType Directory -Force -Path $DeliveryDir | Out-Null
    }
    Copy-Item $finalApk (Join-Path $DeliveryDir "$OutName.apk") -Force
}

Write-Host ""
Write-Host "BUILD OK -> $OutName.apk ($sizeKb KB)"
Write-Host "  project: $projOut\$OutName.apk"
if ($DeliveryDir) { Write-Host "  delivery: $DeliveryDir\$OutName.apk" }
