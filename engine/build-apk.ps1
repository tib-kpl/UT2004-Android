# Build the signed release APK (arm64-v8a). Needs Android Studio (its JDK), the Android SDK and NDK 27.2.12479018.
# Usage: ./build-apk.ps1            -> dist/UT2004-Engine-<version>-arm64.apk
#        ./build-apk.ps1 -Abis arm64-v8a,armeabi-v7a,x86_64
param([string]$Abis = 'arm64-v8a')
$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$signing = Join-Path $PSScriptRoot '..\ut2004-engine-signing\signing.properties'
$args = @(':app:assembleRelease', "-Pabis=$Abis")
if (Test-Path $signing) { $args += "-PueAndroidSigning=$((Resolve-Path $signing).Path.Replace([string][char]92,'/'))" }
Push-Location (Join-Path $PSScriptRoot 'Android')
try { & ./gradlew.bat --no-daemon @args } finally { Pop-Location }
New-Item -ItemType Directory -Force (Join-Path $PSScriptRoot 'dist') | Out-Null
Copy-Item (Join-Path $PSScriptRoot 'Android/app/build/outputs/apk/release/app-release.apk') (Join-Path $PSScriptRoot 'dist/UT2004-Engine-1.4.1-arm64.apk') -Force
