# Build the release APK (arm64-v8a). Needs Android Studio (its JDK), the Android SDK 36, NDK 27.2.12479018 and CMake 3.31.6.
# Usage: ./build-apk.ps1 -Build 27                       -> dist/UT2004-27.apk (the build number is the version)
#        ./build-apk.ps1 -Build 27 -Signing C:\keys\signing.properties   (storeFile, storePassword, keyAlias, keyPassword)
#        ./build-apk.ps1 -Abis arm64-v8a,armeabi-v7a,x86_64
# Without -Signing the APK is signed with the debug key.
param([int]$Build = 1, [string]$Abis = 'arm64-v8a', [string]$Signing = '')
$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$gradleArgs = @(':app:assembleRelease', "-Pabis=$Abis", "-PbuildNumber=$Build")
if ($Signing -ne '') { $gradleArgs += "-PueAndroidSigning=$((Resolve-Path $Signing).Path.Replace([string][char]92,'/'))" }
Push-Location (Join-Path $PSScriptRoot 'Android')
try { & ./gradlew.bat --no-daemon @gradleArgs } finally { Pop-Location }
New-Item -ItemType Directory -Force (Join-Path $PSScriptRoot 'dist') | Out-Null
Copy-Item (Join-Path $PSScriptRoot 'Android/app/build/outputs/apk/release/app-release.apk') (Join-Path $PSScriptRoot "dist/UT2004-$Build.apk") -Force
