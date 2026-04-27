# Sets JAVA_HOME + ANDROID_HOME for the current PowerShell session.
# Source this at the top of any build/install script:
#   . .\scripts\env-setup.ps1

$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-17.0.18.8-hotspot"
$env:ANDROID_HOME = "C:\android-sdk"
$env:ANDROID_SDK_ROOT = "C:\android-sdk"
$env:Path = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\cmdline-tools\latest\bin;$env:ANDROID_HOME\platform-tools;$env:ANDROID_HOME\emulator;$env:Path"

Write-Output "JDK:   $env:JAVA_HOME"
Write-Output "SDK:   $env:ANDROID_HOME"
